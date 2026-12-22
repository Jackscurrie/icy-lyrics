import importlib.util
from pathlib import Path
import struct
import tempfile
import unittest
import zipfile

SCRIPT = Path(__file__).parents[1] / "verify-native-release.py"
SPEC = importlib.util.spec_from_file_location("verify_native_release", SCRIPT)
VERIFY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VERIFY)


def elf64(ndk="r28c", alignment=16384):
    data = bytearray(512)
    data[:6] = b"\x7fELF\x02\x01"
    struct.pack_into("<Q", data, 32, 64)
    struct.pack_into("<HH", data, 54, 56, 2)
    struct.pack_into("<IIQQQQQQ", data, 64, 1, 5, 0, 0, 0, 512, 512, alignment)
    struct.pack_into("<IIQQQQQQ", data, 120, 4, 4, 256, 256, 0, 152, 152, 4)
    struct.pack_into("<III", data, 256, 8, 132, 1)
    data[268:276] = b"Android\0"
    struct.pack_into("<I", data, 276, 30)
    encoded = ndk.encode("ascii")
    data[280:280 + len(encoded)] = encoded
    data[344:352] = b"13676358"
    return bytes(data)


class NativeReleaseVerificationTest(unittest.TestCase):
    def test_reads_elf_notes_and_alignment(self):
        result = VERIFY.inspect_elf(elf64())
        self.assertEqual("r28c", result["android_notes"][0]["ndk_version"])
        self.assertEqual(16384, result["load_segments"][0]["alignment"])

    def test_rejects_truncated_elf(self):
        with self.assertRaises((ValueError, struct.error)):
            VERIFY.inspect_elf(elf64()[:100])

    def test_rejects_old_ndk_even_when_alignment_is_good(self):
        with tempfile.TemporaryDirectory() as folder:
            artifact = Path(folder) / "old.aab"
            with zipfile.ZipFile(artifact, "w") as archive:
                archive.writestr("base/lib/arm64-v8a/" + VERIFY.COUNTER, elf64("r20"))
            result = VERIFY.verify_artifact(artifact, expected_abis={"arm64-v8a"})
            self.assertFalse(result["passed"])
            self.assertTrue(any("r28+" in item for item in result["errors"]))

    def test_rejects_4kb_load_alignment(self):
        with tempfile.TemporaryDirectory() as folder:
            artifact = Path(folder) / "old.aab"
            with zipfile.ZipFile(artifact, "w") as archive:
                archive.writestr("base/lib/arm64-v8a/" + VERIFY.COUNTER, elf64(alignment=4096))
            result = VERIFY.verify_artifact(artifact, expected_abis={"arm64-v8a"})
            self.assertFalse(result["passed"])
            self.assertTrue(any("load alignment" in item for item in result["errors"]))

    def test_accepts_rebuilt_bundle_and_matching_reference(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            artifact = root / "new.aab"
            reference = root / "reference" / "arm64-v8a"
            reference.mkdir(parents=True)
            (reference / VERIFY.COUNTER).write_bytes(elf64())
            with zipfile.ZipFile(artifact, "w") as archive:
                archive.writestr("base/lib/arm64-v8a/" + VERIFY.COUNTER, elf64())
            result = VERIFY.verify_artifact(artifact, root / "reference", {"arm64-v8a"})
            self.assertTrue(result["passed"], result["errors"])

    def test_rejects_unaligned_uncompressed_apk_payload(self):
        with tempfile.TemporaryDirectory() as folder:
            artifact = Path(folder) / "unaligned.apk"
            with zipfile.ZipFile(artifact, "w", compression=zipfile.ZIP_STORED) as archive:
                archive.writestr("lib/arm64-v8a/" + VERIFY.COUNTER, elf64())
            result = VERIFY.verify_artifact(artifact, expected_abis={"arm64-v8a"})
            self.assertFalse(result["passed"])
            self.assertTrue(any("APK payload" in item for item in result["errors"]))

    def test_rejects_wrong_reference_bytes(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            artifact = root / "new.aab"
            reference = root / "reference" / "arm64-v8a"
            reference.mkdir(parents=True)
            (reference / VERIFY.COUNTER).write_bytes(elf64("r29"))
            with zipfile.ZipFile(artifact, "w") as archive:
                archive.writestr("base/lib/arm64-v8a/" + VERIFY.COUNTER, elf64())
            result = VERIFY.verify_artifact(artifact, root / "reference", {"arm64-v8a"})
            self.assertFalse(result["passed"])
            self.assertTrue(any("rebuilt module bytes" in item for item in result["errors"]))

    def test_rejects_missing_abi(self):
        with tempfile.TemporaryDirectory() as folder:
            artifact = Path(folder) / "missing.aab"
            with zipfile.ZipFile(artifact, "w") as archive:
                archive.writestr("base/lib/arm64-v8a/" + VERIFY.COUNTER, elf64())
            result = VERIFY.verify_artifact(artifact)
            self.assertFalse(result["passed"])
            self.assertTrue(any("Counter ABI set" in item for item in result["errors"]))


if __name__ == "__main__":
    unittest.main()
