import { afterEach, describe, expect, it, vi } from "vitest";
import { fetchWithManifestPrefetch, ICY_UPDATE_MANIFEST_URL, PREFETCH_KEY, startupScope } from "../src/utils/ManifestRequest.ts";
import BlobURLMaker from "../src/utils/BlobURLMaker.ts";

afterEach(() => {
  delete startupScope[PREFETCH_KEY];
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe("desktop startup and artwork cache", () => {
  it("uses the prefetch only for the first manifest read", async () => {
    const response = Response.json({ schemaVersion: 1 });
    const fetch = vi.fn(async () => response);
    vi.stubGlobal("fetch", fetch);
    await import("../src/utils/PrefetchManifest.ts");
    expect(fetch).toHaveBeenCalledExactlyOnceWith(ICY_UPDATE_MANIFEST_URL,
      expect.objectContaining({ credentials: "omit", cache: "no-store" }));
    expect(await fetchWithManifestPrefetch(ICY_UPDATE_MANIFEST_URL)).toBe(response);
    expect(await response.json()).toEqual({ schemaVersion: 1 });
    expect(fetch).toHaveBeenCalledTimes(1);
    await fetchWithManifestPrefetch(ICY_UPDATE_MANIFEST_URL);
    expect(fetch).toHaveBeenCalledTimes(2);
  });

  it("shares one in-flight artwork fetch, retries failures and replaces expired URLs", async () => {
    vi.useFakeTimers();
    const fetch = vi.fn(async () => new Response("cover"));
    fetch.mockResolvedValueOnce(new Response(null, {status: 503}));
    vi.stubGlobal("fetch", fetch);
    let id = 0;
    vi.spyOn(URL, "createObjectURL").mockImplementation(() => "blob:art" + ++id);
    const revoke = vi.spyOn(URL, "revokeObjectURL").mockImplementation(() => {});
    expect(await BlobURLMaker("cover")).toBeNull();
    expect(await Promise.all([BlobURLMaker("cover"), BlobURLMaker("cover")]))
      .toEqual(["blob:art1", "blob:art1"]);
    expect(await BlobURLMaker("cover")).toEqual("blob:art1");
    expect(fetch).toHaveBeenCalledTimes(2);
    vi.advanceTimersByTime(3_600_001);
    expect(await BlobURLMaker("cover")).toBe("blob:art2");
    expect(revoke).toHaveBeenCalledExactlyOnceWith("blob:art1");
    for (let n = 0; n < 24; n++) await BlobURLMaker("album-" + n);
    expect(revoke).toHaveBeenCalledWith("blob:art2");
  });
});
