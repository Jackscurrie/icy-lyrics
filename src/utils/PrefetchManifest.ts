import { ICY_UPDATE_MANIFEST_URL, MANIFEST_TIMEOUT_MS, PREFETCH_KEY, startupScope } from "./ManifestRequest.ts";

async function prefetch() {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), MANIFEST_TIMEOUT_MS);
  try {
    const response = await fetch(ICY_UPDATE_MANIFEST_URL, {
      cache: "no-store", credentials: "omit", signal: controller.signal,
    });
    if (response.ok) await response.clone().arrayBuffer();
    return response;
  } finally {
    clearTimeout(timeout);
  }
}

const phase = startupScope.__ICY_LYRICS_UPDATE_STATE__?.phase;
if (!startupScope[PREFETCH_KEY] && (!phase || phase === "idle")) {
  // Handle a failed request even when platform initialization takes longer.
  startupScope[PREFETCH_KEY] = prefetch().then(response => ({ response }), error => ({ error }));
}
