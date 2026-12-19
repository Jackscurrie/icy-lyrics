export const ICY_UPDATE_MANIFEST_URL = "https://jackscurrie.com/downloads/icy-lyrics-update.json";
export const MANIFEST_TIMEOUT_MS = 2000;
export const PREFETCH_KEY = Symbol.for("local.icylyrics.startup-manifest");

type Result = { response: Response } | { error: unknown };
type StartupScope = typeof globalThis & {
  [PREFETCH_KEY]?: Promise<Result>;
  __ICY_LYRICS_UPDATE_STATE__?: { phase: string };
};

export const startupScope = globalThis as StartupScope;

export const fetchWithManifestPrefetch: typeof fetch = async (url, init) => {
  const pending = startupScope[PREFETCH_KEY];
  if (!pending || url !== ICY_UPDATE_MANIFEST_URL) return globalThis.fetch(url, init);
  delete startupScope[PREFETCH_KEY];
  const result = await pending;
  if ("error" in result) throw result.error;
  return result.response;
};
