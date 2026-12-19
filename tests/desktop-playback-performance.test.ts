import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import Whentil from "../src/modules/Whentil.ts";

const player = vi.hoisted(() => ({
  uri: "spotify:track:a",
  mounted: false,
  visible: true,
  type: "Syllable",
  playing: true,
  offset: 0,
}));

vi.mock("../src/utils/stores.ts", () => ({
  $lyricsContainerExists: { get: () => player.mounted },
  $lyricsViewportVisible: { get: () => player.visible },
  $currentLyricsType: { get: () => player.type },
  $playbackOffset: { get: () => player.offset },
}));
vi.mock("../src/components/Global/SpotifyPlayer.ts", () => ({
  SpotifyPlayer: {
    GetUri: () => player.uri, GetContentType: () => "track",
    GetDuration: () => 300_000,
  },
}));
import GetProgress, { GetRawProgress, refreshPositionSync } from "../src/utils/Gets/GetProgress.ts";

describe("visible lyrics position synchronization", () => {
  const sample = vi.fn(async () => ({ position: 15_000 }));
  const resume = vi.fn();
  const api = { _isLocal: true };
  beforeEach(() => {
    vi.useFakeTimers();
    vi.clearAllMocks();
    Object.assign(player, { mounted: true, visible: true, type: "Syllable", playing: true, offset: 0 });
    api._isLocal = true;
    vi.stubGlobal("Spicetify", {
      Player: { isPlaying: () => player.playing, getProgress: () => 1000 },
      Platform: {
        PlaybackAPI: api,
        PlayerAPI: {
          _contextPlayer: { getPositionState: sample, resume },
          _state: { positionAsOfTimestamp: 1000, timestamp: Date.now() },
        },
      },
    });
  });
  afterEach(() => {
    player.mounted = false;
    refreshPositionSync();
    vi.unstubAllGlobals();
    vi.useRealTimers();
  });

  it("does no polling on a closed, off-screen, or static page", async () => {
    player.mounted = false;
    refreshPositionSync();
    player.mounted = true;
    player.visible = false;
    refreshPositionSync();
    player.visible = true;
    player.type = "Static";
    refreshPositionSync();
    await vi.advanceTimersByTimeAsync(2000);
    expect(sample).not.toHaveBeenCalled();
    expect(vi.getTimerCount()).toBe(0);
  });

  it("a late sample cannot reset the clock or restart a closed page", async () => {
    let finish!: (result: { position: number }) => void;
    sample.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    refreshPositionSync();
    player.visible = false;
    refreshPositionSync();
    finish({ position: 70_000 });
    await vi.advanceTimersByTimeAsync(800);
    expect(GetRawProgress()).toBe(1000);
    expect(sample).toHaveBeenCalledTimes(1);
    player.visible = true;
    refreshPositionSync();
    await vi.advanceTimersByTimeAsync(4);
    expect(GetRawProgress()).toBe(15_004);
  });

  it("keeps interpolating sparse local samples and freezes when paused", async () => {
    refreshPositionSync();
    await vi.advanceTimersByTimeAsync(720);
    expect(GetRawProgress()).toBe(15_720);
    sample.mockClear();
    player.playing = false;
    refreshPositionSync();
    await vi.advanceTimersByTimeAsync(950);
    expect(sample).toHaveBeenCalledTimes(5);
    expect(GetRawProgress()).toBe(15_000);
    player.offset = 35;
    expect(GetProgress()).toBe(15_065);
  });

  it("reads Spotify Connect without issuing playback commands", async () => {
    api._isLocal = false;
    refreshPositionSync();
    await vi.advanceTimersByTimeAsync(475);
    expect(GetRawProgress()).toBe(1475);
    player.playing = false;
    refreshPositionSync();
    expect(GetRawProgress()).toBe(1000);
    expect(resume).not.toHaveBeenCalled();
    expect(sample).not.toHaveBeenCalled();
  });

  it("backs off missing platform APIs and calls the predicate once on success", async () => {
    let ready = false;
    const predicate = vi.fn(() => ready);
    const callback = vi.fn();
    Whentil.When(predicate, callback);
    await vi.advanceTimersByTimeAsync(1000);
    const misses = predicate.mock.calls.length;
    expect(misses).toBeLessThan(10);
    ready = true;
    await vi.advanceTimersByTimeAsync(1000);
    expect(predicate).toHaveBeenCalledTimes(misses + 1);
    expect(callback).toHaveBeenCalledExactlyOnceWith(true);
    expect(vi.getTimerCount()).toBe(0);
  });
});
