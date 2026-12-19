// Creator wraps the app in a wait for Spotify's platform and webpack. Put a
// one-shot manifest request ahead of that wait in the distributable only.
import { readFile, writeFile } from "node:fs/promises";
import { build } from "esbuild";

const output = new URL("../dist/icy-lyrics.js", import.meta.url);
const bundle = await readFile(output, "utf8");
const marker = "/* Icy Lyrics startup prefetch */";
if (!bundle.startsWith(marker)) {
  const result = await build({
    entryPoints: ["src/utils/PrefetchManifest.ts"],
    target: "es2020",
    format: "iife",
    bundle: true,
    write: false,
    minify: true,
  });
  await writeFile(output, marker + "\n" + result.outputFiles[0].text + bundle);
}
