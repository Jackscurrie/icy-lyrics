import { expect, it, vi } from "vitest";
import {
  $currentLyricsType, $lyricsContainerExists, $lyricsViewportVisible, $simpleLyricsMode,
} from "../src/utils/stores";
import { acquireLyricsClockOverride } from "../src/utils/Lyrics/lyrics";

const renderer = vi.hoisted(() => ({ evoke: vi.fn(), TimeSetter: vi.fn(), Animate: vi.fn() }));
vi.mock("../src/components/Global/Global.ts", () => ({ default: { Event: renderer } }));
vi.mock("../src/components/Global/SpotifyPlayer.ts", () => ({ SpotifyPlayer: {} }));
vi.mock("../src/components/Pages/PageView.ts", () => ({ PageContainer: null }));
vi.mock("../src/utils/uiState.ts", () => ({ $romanization: { get: () => false } }));
vi.mock("../src/utils/Lyrics/Animator/Main.ts", () => ({ Lyrics: renderer }));

it("shares one clock sample across visible playback, paused seeks and remounts, and stops offscreen", () => {
  let handle = 0;
  const pending = new Map<number, FrameRequestCallback>();
  vi.stubGlobal("requestAnimationFrame", (draw: FrameRequestCallback) => {
    pending.set(++handle, draw);
    return handle;
  });
  vi.stubGlobal("cancelAnimationFrame", (id: number) => pending.delete(id));
  const draw = () => {
    expect(pending.size).toBe(1);
    const [id, next] = Array.from(pending.entries())[0];
    pending.delete(id);
    next(0);
  };
  let positionMs = 125;
  const sample = vi.fn(() => ({ positionMs, rawPositionMs: positionMs + 10, isPlaying: false }));
  const release = acquireLyricsClockOverride(sample);
  try {
    $simpleLyricsMode.set(true);
    $currentLyricsType.set("Line");
    expect(pending.size).toBe(0);
    $lyricsContainerExists.set(true);
    $currentLyricsType.set("Syllable");
    draw();
    expect(renderer.evoke).toHaveBeenCalledWith("lyrics:frame", 91.5, 135,
      { positionMs: 125, rawPositionMs: 135, isPlaying: false });
    expect(renderer.evoke.mock.invocationCallOrder[0]).toBeLessThan(renderer.TimeSetter.mock.invocationCallOrder[0]);
    expect(renderer.TimeSetter).toHaveBeenCalledWith(125);
    expect(renderer.Animate).toHaveBeenCalledWith(125);
    $lyricsViewportVisible.set(false);
    expect(pending.size).toBe(0);
    positionMs = 45000;
    $lyricsViewportVisible.set(true);
    draw();
    expect(renderer.Animate).toHaveBeenLastCalledWith(45000);
    positionMs = 0;
    draw();
    expect(renderer.Animate).toHaveBeenLastCalledWith(0);
    expect(sample).toHaveBeenCalledTimes(3);
    $currentLyricsType.set("Static");
    expect(pending.size).toBe(0);
    $currentLyricsType.set("Line");
    expect(pending.size).toBe(1);
    $lyricsContainerExists.set(false);
    expect(pending.size).toBe(0);
  } finally {
    $lyricsContainerExists.set(false);
    $lyricsViewportVisible.set(true);
    $currentLyricsType.set("None");
    $simpleLyricsMode.set(false);
    release();
    vi.unstubAllGlobals();
  }
});
