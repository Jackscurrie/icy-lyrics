const cache = new Map<string, { blobUrl: string; expiresAt: number }>();
const pending = new Map<string, Promise<string | null>>();
const MAX_COVERS = 24;
const TTL = 60 * 60 * 1000;

function evict(url: string) {
  const entry = cache.get(url);
  if (!entry) return;
  URL.revokeObjectURL(entry.blobUrl);
  cache.delete(url);
}

async function loadCover(url: string) {
  const response = await fetch(url);
  if (!response.ok) return null;
  const blobUrl = URL.createObjectURL(await response.blob());
  if (cache.size >= MAX_COVERS) evict(cache.keys().next().value!);
  cache.set(url, { blobUrl, expiresAt: Date.now() + TTL });
  return blobUrl;
}

export default async function BlobURLMaker(url: string): Promise<string | null> {
  if (!url) throw new Error("IcyLyrics: BlobURLMaker: url missing");
  const cached = cache.get(url);
  if (cached && cached.expiresAt > Date.now()) {
    cache.delete(url);
    cache.set(url, cached);
    return cached.blobUrl;
  }
  if (cached) evict(url);

  // Artwork, the sidebar and fullscreen may all open on the same track.
  let task = pending.get(url);
  if (!task) {
    task = loadCover(url).finally(() => pending.delete(url));
    pending.set(url, task);
  }
  return task;
}
