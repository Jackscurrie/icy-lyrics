import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { getDynamicAudioAnalysis } from "../src/utils/audioAnalysis.ts";

const mocks = vi.hoisted(() => ({ get: vi.fn(), read: vi.fn(), write: vi.fn() }));
vi.mock("../src/modules/Store.ts", () => ({
  GetExpireStore: () => ({ GetItem: mocks.read, SetItem: mocks.write }),
}));

const uri = "spotify:track:abc";
const analysis = { track: {}, sections: [], beats: [] };

beforeEach(() => {
  vi.resetAllMocks();
  mocks.read.mockResolvedValue(undefined);
  mocks.get.mockResolvedValue(analysis);
  vi.stubGlobal("Spicetify", { CosmosAsync: { get: mocks.get } });
});
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("audio analysis request sharing", () => {
  it("coalesces simultaneous listeners across NPV, Creator, and fullscreen", async () => {
    const a = new AbortController();
    const b = new AbortController();
    const first = getDynamicAudioAnalysis(uri, a.signal);
    const second = getDynamicAudioAnalysis(uri, b.signal);
    const third = getDynamicAudioAnalysis(uri);
    a.abort();
    expect(await Promise.all([first, second, third])).toEqual([null, analysis, analysis]);
    expect(mocks.read).toHaveBeenCalledExactlyOnceWith("abc");
    expect(mocks.get).toHaveBeenCalledOnce();
    expect(mocks.write).toHaveBeenCalledExactlyOnceWith("abc", { analysis });
  });

  it("drops stale Cosmos responses without overwriting a replacement for the same URI", async () => {
    const old = new AbortController();
    let finish!: (value: unknown) => void;
    mocks.get.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const first = getDynamicAudioAnalysis(uri, old.signal);
    await vi.waitFor(() => expect(mocks.get).toHaveBeenCalledOnce());
    old.abort();
    expect(await first).toBeNull();
    expect(await getDynamicAudioAnalysis(uri)).toBe(analysis);
    finish({ ...analysis, track: { stale: true } });
    await new Promise(resolve => setTimeout(resolve, 0));
    expect(mocks.write).toHaveBeenCalledExactlyOnceWith("abc", { analysis });
  });

  it("skips non-track URIs, cache hits, and abandoned lookups", async () => {
    for (const input of ["spotify:local:artist:album:song:1", "spotify:episode:abc", ""]) {
      await expect(getDynamicAudioAnalysis(input)).resolves.toBeNull();
    }
    expect(mocks.read).not.toHaveBeenCalled();
    const controller = new AbortController();
    const abandoned = getDynamicAudioAnalysis(uri, controller.signal);
    controller.abort();
    expect(await abandoned).toBeNull();
    mocks.read.mockResolvedValueOnce({ notFound: true }).mockResolvedValueOnce({ analysis });
    await expect(getDynamicAudioAnalysis(uri)).resolves.toBeNull();
    await expect(getDynamicAudioAnalysis(uri)).resolves.toBe(analysis);
    expect(mocks.get).not.toHaveBeenCalled();
  });

  it("recovers from broken storage and transient network errors, only storing 404 misses", async () => {
    vi.spyOn(console, "error").mockImplementation(() => {});
    mocks.read.mockRejectedValue(new Error("No disk"));
    mocks.get.mockRejectedValueOnce({ status: 429 }).mockRejectedValueOnce({ code: 404 });
    await expect(getDynamicAudioAnalysis(uri)).resolves.toBeNull();
    expect(mocks.write).not.toHaveBeenCalled();
    await expect(getDynamicAudioAnalysis(uri)).resolves.toBeNull();
    expect(mocks.write).toHaveBeenCalledExactlyOnceWith("abc", { notFound: true });
    await expect(getDynamicAudioAnalysis(uri)).resolves.toBe(analysis);
  });
});
