import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  GetFullscreenLyricsTransitionTargets,
  PrepareFullscreenLyricsPresentation,
  ResetFullscreenLyricsPresentation,
} from "../src/utils/Scrolling/ScrollToActiveLine.ts";

// Run the real frame listener and role resolver against a small virtual stage.
// Counting work makes this independent of the test machine's frame rate.
const scene = vi.hoisted(() => {
  vi.stubGlobal("ResizeObserver", class {});
  const element = () => {
    const classes = new Set<string>();
    const style = new Map<string, string>();
    return {
      isConnected: true,
      dataset: {},
      classList: {
        contains: (key: string) => classes.has(key),
        add: (...names: string[]) => names.forEach((name) => classes.add(name)),
        remove: (...names: string[]) => names.forEach((name) => classes.delete(name)),
        toggle: (name: string, on: boolean) => on ? classes.add(name) : classes.delete(name),
      },
      style: {
        setProperty: (key: string, value: string) => style.set(key, value),
        getPropertyValue: (key: string) => style.get(key) ?? "",
        removeProperty: (key: string) => style.delete(key),
      },
      querySelectorAll: () => [],
      closest: () => ({ clientHeight: 900 }),
      clientWidth: 800, scrollWidth: 800, scrollHeight: 100,
    };
  };
  const row = (StartTime: number, EndTime: number, options = {}) => ({
    StartTime, EndTime, HTMLElement: element(), ...options,
  });
  const page = element();
  page.classList.add("FullscreenView--lyrics");
  return {
    page, row, rows: [] as ReturnType<typeof row>[],
    listeners: {} as Record<string, (...args: number[]) => void>,
    mount: vi.fn(), reveal: false, outro: false, position: 0, staged: true,
  };
});

vi.mock("../src/components/Global/Global.ts", () => ({
  default: { Event: { listen: (name, fn) => { scene.listeners[name] = fn; } } },
}));
vi.mock("../src/components/Global/SpotifyPlayer.ts", () => ({
  SpotifyPlayer: {
    GetPosition: () => scene.position,
    GetRawPosition: () => scene.position,
    GetDuration: () => 10_000,
  },
}));
vi.mock("../src/components/Pages/PageView.ts", () => ({ PageContainer: scene.page }));
vi.mock("../src/components/Utils/CompactMode.ts", () => ({}));
vi.mock("../src/utils/ScrollIntoView/Center.ts", () => ({}));
vi.mock("../src/utils/ScrollIntoView/Top.ts", () => ({}));
vi.mock("../src/utils/stores.ts", () => ({
  $currentLyricsType: { get: () => "Syllable" },
  $fullscreenRevealMode: { get: () => scene.reveal },
  $fullscreenOutroAnimation: { get: () => scene.outro },
  $playbackOffset: { get: () => 100 },
  $simpleLyricsMode: { get: () => false },
}));
vi.mock("../src/utils/Lyrics/lyrics.ts", () => ({
  LyricsObject: { Types: { Syllable: { get Lines() { return scene.rows; } } } },
  getLyricsBetweenShow: () => 3,
}));
vi.mock("../src/utils/Lyrics/LyricsVirtualizer.ts", () => ({
  setLyricsPresentationMode: vi.fn(),
  setLyricsPresentationIndices: scene.mount,
  isLyricsPresentationMode: () => scene.staged,
}));
vi.mock("../src/utils/Lyrics/Animator/Shared.ts", () => ({
  getLyricsAnimationPosition: (ms: number) => ms,
}));
vi.mock("../src/utils/Lyrics/Animator/Lyrics/LyricsSetter.ts", () => ({
  syncPresentedRevealTiming: vi.fn(),
}));

function draw(position: number) {
  scene.position = position;
  scene.listeners["lyrics:frame"](position, position);
}

beforeEach(() => {
  ResetFullscreenLyricsPresentation();
  scene.listeners["lyrics:apply"]();
  scene.rows = [];
  scene.mount.mockClear();
  scene.reveal = scene.outro = false;
  scene.staged = true;
  scene.position = 0;
});

describe("fullscreen playback work", () => {
  it("stages once over 600 stable frames and only reconciles at each end of a transition", () => {
    scene.rows = Array.from({ length: 120 }, (_, i) => scene.row(i * 5000, (i + 1) * 5000));
    for (let i = 0; i < 600; i++) draw(5000 + 8 * i);
    expect(scene.mount.mock.calls).toEqual([[[0, 1, 2]]]);
    for (let i = 0; i <= 50; i++) draw(10_000 + 8 * i);
    expect(scene.mount).toHaveBeenCalledTimes(2);
    const { style, classList } = scene.rows[2].HTMLElement;
    expect(classList.contains("FocusTransitionIncoming")).toBe(true);
    expect(Number(style.getPropertyValue("--fullscreen-line-transition-progress"))).toBeCloseTo(400 / 450);
    draw(10_450);
    expect(scene.mount).toHaveBeenCalledTimes(3);
    expect(scene.mount).toHaveBeenLastCalledWith([1, 2, 3]);
    expect(classList.contains("FocusTransitionIncoming")).toBe(false);
    expect(style.getPropertyValue("--fullscreen-line-transition-progress")).toBe("");
  });

  it("uses the same held lead during a gap on FLIP entry, a seek and a reveal change", () => {
    scene.rows = [scene.row(100, 900), scene.row(1200, 1750), scene.row(2250, 3000)];
    scene.position = 1900;
    expect(GetFullscreenLyricsTransitionTargets()).toEqual(scene.rows.map(row => row.HTMLElement));
    PrepareFullscreenLyricsPresentation();
    expect(scene.rows[1].HTMLElement.classList.contains("FocusCurrentLine")).toBe(true);
    scene.reveal = true;
    draw(1910);
    expect(scene.mount).toHaveBeenLastCalledWith([1]);
    scene.listeners["song:seek"]();
    draw(1000);
    expect(scene.mount).toHaveBeenLastCalledWith([0]);
    scene.listeners["lyrics:not-apply"]();
    expect(scene.rows[0].HTMLElement.classList.contains("FocusCurrentLine")).toBe(false);
  });

  it("keeps the finished lead through dots, then promotes the upcoming line during the gap", () => {
    scene.rows = [
      scene.row(0, 1100), scene.row(1100, 5000, { DotLine: true }), scene.row(5300, 6000),
    ];
    draw(1000);
    draw(1100);
    for (let t = 1600; t < 5000; t += 10) draw(t);
    expect(scene.mount).toHaveBeenCalledTimes(3);
    expect(scene.rows[0].HTMLElement.classList.contains("FocusPreviousLine")).toBe(true);
    expect(scene.rows[1].HTMLElement.classList.contains("FocusCurrentLine")).toBe(true);
    draw(5000);
    expect(scene.mount).toHaveBeenLastCalledWith([0, 2]);
    scene.listeners["song:seek"]();
    draw(5200);
    expect(scene.rows[2].HTMLElement.classList.contains("FocusCurrentLine")).toBe(true);
  });

  it("resolves final vocal tokens once while continuing playback-driven outro transforms", () => {
    scene.outro = true;
    const end = vi.fn(() => 8100);
    scene.rows = [
      scene.row(0, 6000), scene.row(6000, 8000),
      scene.row(6500, 8500, { BGLine: true, Syllables: { Lead: [{ get EndTime() { return end(); } }] } }),
    ];
    for (let t = 7000; t < 8100; t += 10) draw(t);
    expect(scene.mount).toHaveBeenCalledTimes(1);
    expect(scene.rows[2].HTMLElement.classList.contains("FocusBackgroundLine")).toBe(true);
    draw(8100);
    expect(scene.mount).toHaveBeenLastCalledWith([1]);
    const { style } = scene.rows[1].HTMLElement;
    const initial = style.getPropertyValue("--fullscreen-outro-rotation");
    draw(8800);
    expect(style.getPropertyValue("--fullscreen-outro-rotation")).not.toBe(initial);
    expect(end).toHaveBeenCalledTimes(1);
    draw(7100);
    expect(style.getPropertyValue("--fullscreen-outro-rotation")).toBe("");
  });

  it("retries a missing stage and pins ownership while the view FLIP is active", () => {
    scene.rows = [scene.row(0, 700), scene.row(700, 1300)];
    scene.staged = false;
    draw(500);
    draw(501);
    expect(scene.mount).toHaveBeenCalledTimes(2);
    scene.staged = true;
    scene.page.classList.add("FullscreenViewTransitioning");
    draw(750);
    expect(scene.mount).toHaveBeenCalledTimes(2);
    scene.page.classList.remove("FullscreenViewTransitioning");
    PrepareFullscreenLyricsPresentation();
    expect(scene.rows[1].HTMLElement.classList.contains("FocusCurrentLine")).toBe(true);
  });
});
