import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import fetchLyrics, {
  forgetRemoteLyrics, invalidateLyricsRequests,
} from "../src/utils/Lyrics/fetchLyrics.ts";
import { LyricsQueueRetry } from "../src/utils/Lyrics/LyricsQueueRetry.ts";

const a = "spotify:track:a";
const b = "spotify:track:b";
const mocks = vi.hoisted(() => ({
  uri: "",
  memory: "",
  local: vi.fn(),
  read: vi.fn(),
  write: vi.fn(),
  icy: vi.fn(),
  remote: vi.fn(),
  apply: vi.fn(),
}));

vi.mock("../src/components/Global/Defaults.ts", () => ({ isDev: false }));
vi.mock("../src/components/Global/Global.ts", () => ({ default: { Event: { listen: vi.fn() } } }));
vi.mock("../src/components/Global/SpotifyPlayer.ts", () => ({
  SpotifyPlayer: {
    GetUri: () => mocks.uri,
    GetContentType: () => "track",
    GetMediaType: () => "audio",
    IsDJ: () => false,
  },
}));
vi.mock("../src/components/Pages/PageView.ts", () => ({
  PageContainer: null,
  default: { AppendViewControls: vi.fn() },
}));
vi.mock("../src/modules/Store.ts", () => ({
  GetExpireStore: () => ({ GetItem: mocks.read, SetItem: mocks.write }),
}));
vi.mock("../src/utils/Lyrics/Global/Applyer.ts", () => ({ default: mocks.apply }));
vi.mock("../src/utils/Lyrics/remoteLyrics.ts", () => ({
  automaticIcyLyrics: { run: mocks.icy },
  automaticRemoteLyrics: { run: mocks.remote },
}));
vi.mock("../src/utils/Lyrics/manager/index.ts", () => ({ LocalLyricsManager: { get: mocks.local } }));
vi.mock("../src/utils/Logger.ts", () => ({ default: class { debug() {} warn() {} error() {} } }));
vi.mock("../src/utils/stores.ts", () => ({
  $currentlyFetching: { set: vi.fn() },
  $currentLyricsType: { set: vi.fn() },
  $currentLyricsData: { get: () => mocks.memory, set: (value: string) => { mocks.memory = value; } },
  $useLocalTtmlLyrics: { get: () => true },
}));

function select(uri: string) {
  mocks.uri = uri;
  LyricsQueueRetry.OnSongChange(uri);
  invalidateLyricsRequests(uri);
  return fetchLyrics(uri);
}

beforeEach(() => {
  vi.stubGlobal("navigator", { onLine: true });
  mocks.memory = "";
  mocks.local.mockResolvedValue(null);
  mocks.read.mockResolvedValue(undefined);
  mocks.icy.mockResolvedValue({ lookup: { kind: "miss" }, lyrics: null });
  mocks.remote.mockImplementation(async uri => ({
    status: 200, lyrics: { Type: "Line", source: "spt", uri },
  }));
});
afterEach(() => {
  LyricsQueueRetry.Dispose();
  forgetRemoteLyrics();
  vi.resetAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe("playback lookup hot paths", () => {
  it("revisits a song without remote cache I/O and honors new local TTML before session hits", async () => {
    await select(a);
    await select(b);
    mocks.read.mockClear();
    const replay = await select(a);
    expect(replay).toEqual([expect.objectContaining({ source: "spt", uri: a, fromCache: true }), 200]);
    expect(mocks.read).not.toHaveBeenCalled();
    expect(mocks.icy).toHaveBeenCalledTimes(2);
    expect(mocks.remote).toHaveBeenCalledTimes(2);
    mocks.local.mockResolvedValueOnce({ Type: "Static" });
    expect(await fetchLyrics(a)).toEqual([expect.objectContaining({ source: "ldb", uri: a }), 200]);
    await select(b);
    expect(await select(a)).toEqual([expect.objectContaining({ source: "spt", uri: a }), 200]);
  });

  it("does not resurrect cleared Icy or remote session entries", async () => {
    mocks.icy.mockResolvedValueOnce({ lookup: { kind: "found" }, lyrics: { Type: "Line", uri: a, source: "icy" } });
    expect(await select(a)).toEqual([expect.objectContaining({ source: "icy" }), 200]);
    expect(mocks.remote).not.toHaveBeenCalled();
    await select(b);
    forgetRemoteLyrics(a);
    expect(await select(a)).toEqual([expect.objectContaining({ source: "spt" }), 200]);
    expect(mocks.icy).toHaveBeenCalledTimes(3);
  });

  it("stops old lookups after the first cache read, even if that read rejects", async () => {
    let fail!: (error: Error) => void;
    mocks.read.mockImplementationOnce(() => new Promise((_, reject) => { fail = reject; }));
    const first = select(a);
    await vi.waitFor(() => expect(mocks.read).toHaveBeenCalledWith(a));
    await select(b);
    fail(new Error("Cache unavailable"));
    await expect(first).resolves.toBeNull();
    expect(mocks.icy).toHaveBeenCalledOnce();
    expect(mocks.remote).toHaveBeenCalledOnce();
    expect(JSON.parse(mocks.memory).uri).toBe(b);
  });

  it("resumes a queued lookup on returning to its track and applies the successful retry", async () => {
    vi.useFakeTimers();
    mocks.remote.mockResolvedValueOnce({ status: 503, lyrics: null });
    expect(await select(a)).toEqual(["lyrics-queued", 503]);
    await select(b);
    await vi.advanceTimersByTimeAsync(5_000);
    expect(mocks.apply).not.toHaveBeenCalled();
    expect(await select(a)).toEqual(["lyrics-queued", 503]);
    await vi.advanceTimersByTimeAsync(2_000);
    expect(mocks.apply).toHaveBeenCalledExactlyOnceWith([expect.objectContaining({ uri: a }), 200]);
    expect(LyricsQueueRetry.IsRetryingFor(a)).toBe(false);
  });
});
