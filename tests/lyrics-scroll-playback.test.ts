import { expect, it, vi } from "vitest";
import { $currentLyricsType, $lyricsContainerExists, $simpleLyricsMode } from "../src/utils/stores";

const playback = vi.hoisted(() => ({
  jump: vi.fn(),
  transitioning: false,
  rows: Array.from({ length: 120 }, (_, i) => ({
    StartTime: i * 2000,
    EndTime: i * 2000 + 1500,
    HTMLElement: {
      isConnected: false,
      getBoundingClientRect() { throw new Error("Virtual scrolling must not read row geometry"); },
    },
  })),
}));

vi.mock("../src/components/Global/Global.ts", () => ({ default: { Event: { listen: vi.fn() } } }));
vi.mock("../src/components/Global/SpotifyPlayer.ts", () => ({ SpotifyPlayer: {} }));
vi.mock("../src/components/Pages/PageView.ts", () => ({
  PageContainer: {
    querySelector: () => ({ classList: { add: vi.fn(), remove: vi.fn() } }),
    classList: {
      contains: (name: string) => playback.transitioning && name === "FullscreenViewTransitioning",
    },
  },
}));
vi.mock("../src/components/Utils/CompactMode.ts", () => ({ IsCompactMode: () => false }));
vi.mock("../src/utils/Lyrics/lyrics.ts", () => ({
  LyricsObject: { Types: { Line: { Lines: playback.rows } } },
}));
vi.mock("../src/utils/Lyrics/LyricsVirtualizer.ts", () => ({
  getLyricsVirtualizer: () => true, scrollLyricsToIndex: playback.jump,
}));

it("lands a seek from zero, holds steady through gaps, and defers an explicit smooth landing until after FLIP", async () => {
  vi.stubGlobal("ResizeObserver", class { disconnect() {} });
  const { ScrollToActiveLine, CleanupScrollEvents, QueueSmoothForceScroll } =
    await import("../src/utils/Scrolling/ScrollToActiveLine");
  const bar = { getScrollElement: vi.fn(() => ({})), isDragging: false };
  const draw = (positionMs: number, isPlaying = true) =>
    ScrollToActiveLine(bar, { positionMs, rawPositionMs: positionMs, isPlaying });
  try {
    $simpleLyricsMode.set(false);
    $currentLyricsType.set("Line");
    $lyricsContainerExists.set(true);
    draw(0);
    draw(144000);
    expect(playback.jump).toHaveBeenNthCalledWith(1, 0, "center", true, 30);
    expect(playback.jump).toHaveBeenNthCalledWith(2, 72, "center", true, 30);
    for (let i = 1; i < 125; i++) draw(144000 + i * 16);
    expect(playback.jump).toHaveBeenCalledTimes(2);
    expect(bar.getScrollElement).toHaveBeenCalledTimes(2);
    draw(146000);
    expect(playback.jump).toHaveBeenLastCalledWith(73, "center", false, 30);
    draw(1775, false);
    expect(playback.jump).toHaveBeenLastCalledWith(0, "center", true, 30);
    playback.transitioning = true;
    QueueSmoothForceScroll();
    draw(83000);
    expect(playback.jump).toHaveBeenCalledTimes(4);
    playback.transitioning = false;
    draw(83000);
    expect(playback.jump).toHaveBeenLastCalledWith(41, "center", false, 30);
    bar.isDragging = true;
    draw(84000);
    expect(playback.jump).toHaveBeenCalledTimes(5);
    bar.isDragging = false;
    draw(84100);
    expect(playback.jump).toHaveBeenCalledTimes(5);
  } finally {
    CleanupScrollEvents();
    $lyricsContainerExists.set(false);
    $currentLyricsType.set("None");
    vi.unstubAllGlobals();
  }
});
