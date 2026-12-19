import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import Fullscreen, { CleanupMediaBox, SetControlsDragLock } from "../src/components/Utils/Fullscreen.ts";
import Scheduler from "../src/modules/Scheduler.ts";

const browser = vi.hoisted(() => {
  class Node extends EventTarget {
    classes = new Set<string>();
    properties = new Map<string, string>();
    classList = {
      add: (...names: string[]) => names.forEach((key) => this.classes.add(key)),
      remove: (...names: string[]) => names.forEach((key) => this.classes.delete(key)),
      contains: (key: string) => this.classes.has(key),
      toggle: (key: string, on: boolean) => on ? this.classes.add(key) : this.classes.delete(key),
    };
    style = {
      display: "",
      setProperty: (key: string, value: string) => this.properties.set(key, value),
      removeProperty: (key: string) => {
        if (key === "display") this.style.display = "";
        this.properties.delete(key);
      },
    };
    matches = vi.fn(() => false);
    inert = false;
    dataset: { fullscreenView?: string } = {};
    querySelector = (selector: string) => selector.endsWith(".MediaBox") ? media : null;
    querySelectorAll = () => [];
    getBoundingClientRect = () => ({ width: 50, height: 50, left: 20, top: 20 });
    animate = vi.fn(() => ({ cancel: vi.fn(), finished: Promise.resolve() }));
  }
  const media = new Node();
  const main = new Node();
  return {
    Node, media, main, page: new Node(),
    doc: {
      body: {},
      querySelector: (selector: string) => selector === "#main" ? main : null,
      fullscreenElement: null as object | null,
      documentElement: { requestFullscreen: vi.fn(), focus: vi.fn() },
      exitFullscreen: vi.fn(),
    },
    onEvent: vi.fn(), open: vi.fn(), append: vi.fn(), prepare: vi.fn(), release: vi.fn(),
  };
});
vi.mock("../src/components/Global/Global.ts", () => ({
  default: { Event: { listen: vi.fn(), evoke: browser.onEvent } },
}));
vi.mock("../src/components/Pages/PageView.ts", () => ({
  default: { AppendViewControls: browser.append },
  GetPageRoot: () => browser.main,
  PageContainer: browser.page,
  Compactify: vi.fn(),
}));
vi.mock("../src/components/Utils/NowBar.ts", () => ({ OpenNowBar: browser.open, CloseNowBar: vi.fn() }));
vi.mock("../src/components/Utils/TransferElement.ts", () => ({ default: vi.fn() }));
vi.mock("../src/components/Utils/CompactMode.ts", () => ({ IsCompactMode: () => false }));
vi.mock("../src/utils/FullscreenViewNavigation.ts", () => ({
  syncFullscreenViewNavigation: vi.fn(), ensureFullscreenViewToolbar: vi.fn(),
}));
vi.mock("../src/utils/Lyrics/LyricsVirtualizer.ts", () => ({
  deferLyricsPresentationRemeasure: vi.fn(), flushDeferredLyricsPresentationRemeasure: vi.fn(),
}));
vi.mock("../src/utils/Scrolling/ScrollToActiveLine.ts", () => ({
  ResetLastLine: vi.fn(), QueueForceScroll: vi.fn(), QueueSmoothForceScroll: vi.fn(),
  GetFullscreenLyricsTransitionTargets: () => [],
  PrepareFullscreenLyricsPresentation: browser.prepare,
  PrepareFullscreenLyricsPresentationExit: () => null,
  ResetFullscreenLyricsPresentation: browser.release,
}));
vi.mock("../src/utils/Lyrics/Applyer/CreateLyricsContainer.ts", () => ({
  GetCurrentLyricsContainerInstance: vi.fn(),
}));
vi.mock("../src/utils/stores.ts", () => ({
  $currentLyricsData: { get: () => "" },
  $fullscreenRevealMode: { get: () => false, listen: vi.fn() },
}));
vi.mock("../src/utils/uiState.ts", () => ({
  $forceCompactMode: { get: () => false },
  $isNowBarOpen: { get: () => true },
}));

function finishTransition(propertyName: string) {
  browser.page.dispatchEvent(Object.assign(new Event("transitionend"), { propertyName }));
}

beforeEach(() => {
  vi.useFakeTimers();
  vi.stubGlobal("document", browser.doc);
  vi.stubGlobal("window", {
    matchMedia: () => ({ matches: false }),
    setTimeout: (fn, delay) => Number(setTimeout(fn, delay)),
    clearTimeout,
  });
  vi.stubGlobal("getComputedStyle", () => ({ opacity: "1" }));
  vi.stubGlobal("requestAnimationFrame", (fn) => Number(setTimeout(fn, 16)));
  vi.stubGlobal("cancelAnimationFrame", clearTimeout);
  vi.stubGlobal("Element", browser.Node);
  vi.stubGlobal("MutationObserver", class {});
  vi.stubGlobal("ResizeObserver", class {});
  browser.doc.fullscreenElement = null;
  browser.onEvent.mockImplementation((name) => {
    if (name === "fullscreen:exit") CleanupMediaBox();
  });
});

afterEach(async () => {
  if (Fullscreen.IsOpen || Fullscreen.IsClosing) {
    const close = Fullscreen.Close();
    await vi.advanceTimersByTimeAsync(700);
    await close;
  }
  vi.clearAllMocks();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe("fullscreen ownership and startup", () => {
  it("waits only for the page slide and performs one close for concurrent callers", async () => {
    Fullscreen.Open(true);
    Fullscreen.Open(true);
    expect(browser.open).toHaveBeenCalledTimes(1);
    expect(browser.main.style.display).toBe("none");
    await vi.advanceTimersByTimeAsync(40);
    expect(browser.page.classes.has("frame_F_Entering")).toBe(true);
    finishTransition("transform");
    await vi.advanceTimersByTimeAsync(0);
    expect(browser.page.classes.has("frame_F_Entering")).toBe(false);
    const close = Fullscreen.Close();
    expect(Fullscreen.Close()).toBe(close);
    expect(browser.main.style.display).toBe("");
    expect(browser.page.inert).toBe(true);
    finishTransition("opacity");
    await vi.advanceTimersByTimeAsync(100);
    expect(Fullscreen.IsClosing).toBe(true);
    finishTransition("transform");
    await close;
    expect(browser.page.inert).toBe(false);
    expect(browser.append).toHaveBeenCalledTimes(1);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("releases page input on fast close even if the native fullscreen exit rejects", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    browser.doc.fullscreenElement = browser.doc.documentElement;
    browser.doc.exitFullscreen.mockRejectedValueOnce(new Error("fullscreen lost"));
    Fullscreen.Open();
    const close = Fullscreen.Close();
    await vi.advanceTimersByTimeAsync(660);
    await close;
    expect(warn).toHaveBeenCalledOnce();
    expect(browser.page.inert).toBe(false);
    expect(browser.page.classes.has("frame_F_Entering")).toBe(false);
    expect(browser.page.dataset.fullscreenView).toBeUndefined();
    expect(browser.main.style.display).toBe("");
    expect(Fullscreen.IsClosing).toBe(false);
  });

  it("honors reduced motion and preserves document fullscreen on creator handoff", async () => {
    window.matchMedia = () => ({ matches: true }) as MediaQueryList;
    browser.doc.fullscreenElement = browser.doc.documentElement;
    Fullscreen.Open();
    const close = Fullscreen.Close({ preserveDocumentFullscreen: true });
    await vi.advanceTimersByTimeAsync(131);
    await close;
    expect(browser.doc.exitFullscreen).not.toHaveBeenCalled();
    expect(browser.page.inert).toBe(false);
  });

  it("falls back to a usable cinema host when a document request is denied", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    browser.doc.documentElement.requestFullscreen.mockRejectedValueOnce(new Error("activation expired"));
    Fullscreen.Open();
    await vi.advanceTimersByTimeAsync(1);
    expect(warn).toHaveBeenCalledOnce();
    expect(Fullscreen.CurrentHost).toBe("cinema");
    expect(Fullscreen.CinemaViewOpen).toBe(true);
    expect(browser.append).toHaveBeenCalledOnce();
  });

  it("ignores a late fullscreen denial after a newer page session begins", async () => {
    let rejectRequest: (err: Error) => void;
    browser.doc.documentElement.requestFullscreen.mockReturnValueOnce(new Promise((_resolve, reject) => {
      rejectRequest = reject;
    }));
    Fullscreen.Open();
    const close = Fullscreen.Close();
    finishTransition("transform");
    await close;
    Fullscreen.Open();
    rejectRequest(new Error("previous session denied"));
    await vi.advanceTimersByTimeAsync(1);
    expect(Fullscreen.CurrentHost).toBe("document");
    expect(browser.append).toHaveBeenCalledOnce();
  });

  it("keeps cover controls hidden until hover and fades the upper toolbar independently", async () => {
    Fullscreen.Open(true);
    const toolbar = () => browser.page.classList.contains("FullscreenPointerActive");
    const locked = () => browser.media.classList.contains("ControlsDragging");
    expect(toolbar()).toBe(false);
    browser.page.dispatchEvent(new Event("mousemove"));
    await vi.advanceTimersByTimeAsync(600);
    expect(toolbar()).toBe(true);
    SetControlsDragLock(true);
    expect(locked()).toBe(false);
    browser.media.matches.mockReturnValueOnce(true);
    SetControlsDragLock(true);
    browser.page.dispatchEvent(new Event("mousemove"));
    await vi.advanceTimersByTimeAsync(600);
    expect(toolbar()).toBe(true);
    await vi.advanceTimersByTimeAsync(600);
    expect(toolbar()).toBe(false);
    expect(locked()).toBe(true);
    SetControlsDragLock(false);
    expect(locked()).toBe(false);
    browser.page.dispatchEvent(new Event("mousemove"));
    browser.page.dispatchEvent(new Event("mouseleave"));
    expect(toolbar()).toBe(false);
  });

  it("uses one idle timer for 1,000 mouse moves and removes listeners on exit", async () => {
    Fullscreen.Open(true);
    const timer = vi.spyOn(Scheduler, "Timeout");
    const raf = vi.spyOn(Scheduler, "OnPreRender");
    for (let i = 0; i < 1000; i++) browser.page.dispatchEvent(new Event("mousemove"));
    expect(timer).toHaveBeenCalledTimes(1);
    expect(raf).not.toHaveBeenCalled();
    const close = Fullscreen.Close();
    finishTransition("transform");
    await close;
    browser.page.dispatchEvent(new Event("mousemove"));
    expect(timer).toHaveBeenCalledTimes(1);
    expect(raf).not.toHaveBeenCalled();
    expect(browser.media.properties.size).toBe(0);
  });

  it("does not reconcile a superseded focus FLIP or leave stale markers", async () => {
    Fullscreen.Open(true);
    Fullscreen.SetView("lyrics");
    expect(browser.prepare).toHaveBeenCalledTimes(1);
    Fullscreen.SetView("mixed");
    await vi.advanceTimersByTimeAsync(1);
    expect(browser.release).toHaveBeenCalledTimes(1);
    expect(browser.prepare).toHaveBeenCalledTimes(1);
    expect(browser.page.classes.has("FullscreenViewTransitioning")).toBe(false);
    expect(browser.page.classes.has("FullscreenViewTransitionFromLyrics")).toBe(false);
    expect(browser.page.dataset.fullscreenView).toBe("mixed");
  });
});
