#!/usr/bin/env python3
"""Inspect packaged ELF bytes, not just AGP/zipalign's package alignment.

Usage: python scripts/verify-native-release.py app.apk app.aab --report report.json
Optional --counter-reference-dir points at .../out/lib from the native module.
No external ELF tools are required; artifacts are opened read-only.
"""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import sys
import zipfile

PAGE_SIZE = 16_384
ABIS = {"armeabi-v7a", "arm64-v8a", "x86", "x86_64"}
COUNTER = "libdatastore_shared_counter.so"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def inspect_elf(data: bytes) -> dict:
    if data[:4] != b"\x7fELF" or len(data) < 52:
        raise ValueError("Not an ELF binary")
    elf_class, byte_order = data[4:6]
    if elf_class not in (1, 2) or byte_order not in (1, 2):
        raise ValueError("Unsupported ELF class/byte order")
    endian = "<" if byte_order == 1 else ">"
    is_64 = elf_class == 2
    offset = struct.unpack_from(endian + ("Q" if is_64 else "I"), data, 32 if is_64 else 28)[0]
    entry_size, entry_count = struct.unpack_from(endian + "HH", data, 54 if is_64 else 42)
    if entry_size < (56 if is_64 else 32) or offset + entry_size * entry_count > len(data):
        raise ValueError("Invalid ELF program header table")
    loads = []
    android_notes = []
    for index in range(entry_count):
        header = offset + index * entry_size
        if is_64:
            kind, flags, file_offset, address, _, file_size, memory_size, alignment = struct.unpack_from(
                endian + "IIQQQQQQ", data, header
            )
        else:
            kind, file_offset, address, _, file_size, memory_size, flags, alignment = struct.unpack_from(
                endian + "IIIIIIII", data, header
            )
        if file_offset + file_size > len(data):
            raise ValueError("ELF segment extends beyond the binary")
        if kind == 1:  # PT_LOAD
            loads.append({
                "offset": file_offset, "virtual_address": address, "alignment": alignment,
                "file_size": file_size, "memory_size": memory_size, "flags": flags,
            })
        if kind == 4:  # PT_NOTE
            cursor = file_offset
            end = cursor + file_size
            while cursor + 12 <= end:
                name_size, descriptor_size, note_type = struct.unpack_from(endian + "III", data, cursor)
                cursor += 12
                descriptor_offset = cursor + ((name_size + 3) & ~3)
                next_note = descriptor_offset + ((descriptor_size + 3) & ~3)
                if next_note > end:
                    raise ValueError("Invalid ELF note size")
                name = data[cursor:cursor + name_size].rstrip(b"\0")
                descriptor = data[descriptor_offset:descriptor_offset + descriptor_size]
                if name == b"Android" and note_type == 1 and len(descriptor) >= 132:
                    android_notes.append({
                        "api_level": struct.unpack_from(endian + "I", descriptor)[0],
                        "ndk_version": descriptor[4:68].split(b"\0", 1)[0].decode("ascii"),
                        "ndk_build": descriptor[68:132].split(b"\0", 1)[0].decode("ascii"),
                    })
                cursor = next_note
    if not loads:
        raise ValueError("ELF has no loadable segments")
    return {"bits": 64 if is_64 else 32, "load_segments": loads, "android_notes": android_notes}


def zip_payload_offset(stream, entry: zipfile.ZipInfo) -> int:
    stream.seek(entry.header_offset)
    header = stream.read(30)
    if len(header) != 30 or header[:4] != b"PK\x03\x04":
        raise ValueError("Invalid ZIP local file header")
    filename_size, extra_size = struct.unpack_from("<HH", header, 26)
    return entry.header_offset + 30 + filename_size + extra_size


def verify_artifact(path: Path, reference: Path | None = None, expected_abis=ABIS) -> dict:
    report = {"artifact": str(path.resolve()), "sha256": sha256_file(path), "libraries": [], "errors": []}
    found_counter_abis = set()
    is_apk = path.suffix.lower() == ".apk"
    with zipfile.ZipFile(path) as archive, path.open("rb") as stream:
        seen = set()
        for entry in archive.infolist():
            if not entry.filename.endswith(".so"):
                continue
            if entry.filename in seen:
                report["errors"].append(f"Duplicate native ZIP entry: {entry.filename}")
            seen.add(entry.filename)
            parts = entry.filename.split("/")
            abi = parts[-2]
            data = archive.read(entry)
            library = {"entry": entry.filename, "abi": abi, "sha256": hashlib.sha256(data).hexdigest()}
            report["libraries"].append(library)
            try:
                elf = inspect_elf(data)
                library.update(elf)
                # Both 64-bit ABIs are required by the Play policy. Our counter
                # deliberately builds all four ABIs with the same page alignment.
                if elf["bits"] == 64 or parts[-1] == COUNTER:
                    for segment in elf["load_segments"]:
                        if segment["alignment"] < PAGE_SIZE or segment["alignment"] % PAGE_SIZE:
                            report["errors"].append(f"{entry.filename}: load alignment is not 16 KB compatible")
                        if (segment["offset"] - segment["virtual_address"]) % PAGE_SIZE:
                            report["errors"].append(f"{entry.filename}: file/virtual offsets disagree at 16 KB")
                if is_apk and entry.compress_type == zipfile.ZIP_STORED:
                    payload_offset = zip_payload_offset(stream, entry)
                    library["zip_payload_offset"] = payload_offset
                    if payload_offset % PAGE_SIZE:
                        report["errors"].append(f"{entry.filename}: uncompressed APK payload is not 16 KB aligned")
                if parts[-1] == COUNTER:
                    found_counter_abis.add(abi)
                    versions = [note["ndk_version"] for note in elf["android_notes"]]
                    if not versions or any(not re.fullmatch(r"r(\d+)[a-z]?", version)
                                           or int(re.fullmatch(r"r(\d+)[a-z]?", version)[1]) < 28
                                           for version in versions):
                        report["errors"].append(f"{entry.filename}: expected rebuilt NDK r28+, found {versions}")
                    if reference is not None:
                        source = reference / abi / COUNTER
                        if not source.is_file():
                            report["errors"].append(f"Missing rebuilt reference: {source}")
                        else:
                            library["rebuilt_reference_sha256"] = sha256_file(source)
                            if library["rebuilt_reference_sha256"] != library["sha256"]:
                                report["errors"].append(f"{entry.filename}: does not match rebuilt module bytes")
            except (ValueError, UnicodeDecodeError, struct.error) as exception:
                report["errors"].append(f"{entry.filename}: {exception}")
    if found_counter_abis != set(expected_abis):
        report["errors"].append(f"Counter ABI set {sorted(found_counter_abis)} != {sorted(expected_abis)}")
    report["passed"] = not report["errors"]
    return report


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artifacts", nargs="+", type=Path)
    parser.add_argument("--counter-reference-dir", type=Path)
    parser.add_argument("--expected-abis", default=",".join(sorted(ABIS)))
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    reports = [verify_artifact(path, args.counter_reference_dir, args.expected_abis.split(","))
               for path in args.artifacts]
    rendered = json.dumps(reports, indent=2) + "\n"
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(rendered, encoding="utf-8")
    for report in reports:
        print(f"{'PASS' if report['passed'] else 'FAIL'} {report['artifact']} ({len(report['libraries'])} native libraries)")
        for error in report["errors"]:
            print(f"  {error}")
    return 0 if all(report["passed"] for report in reports) else 1


if __name__ == "__main__":
    sys.exit(main())
