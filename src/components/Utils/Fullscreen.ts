import { GetCurrentLyricsContainerInstance } from "../../utils/Lyrics/Applyer/CreateLyricsContainer.ts";
import {
  deferLyricsPresentationRemeasure,
  flushDeferredLyricsPresentationRemeasure,
  getLyricsLineCarrier,
} from "../../utils/Lyrics/LyricsVirtualizer.ts";
import {
  GetFullscreenLyricsTransitionTargets,
  PrepareFullscreenLyricsPresentation,
  PrepareFullscreenLyricsPresentationExit,
  QueueForceScroll,
  QueueSmoothForceScroll,
  ResetFullscreenLyricsPresentation,
  ResetLastLine,
} from "../../utils/Scrolling/ScrollToActiveLine.ts";
import { $currentLyricsData, $fullscreenRevealMode } from "../../utils/stores.ts";
import { $forceCompactMode, $isNowBarOpen } from "../../utils/uiState.ts";
import Global from "../Global/Global.ts";
import PageView, { Compactify, GetPageRoot, PageContainer } from "../Pages/PageView.ts";
import { EnableCompactMode, IsCompactMode } from "./CompactMode.ts";
import { CloseNowBar, OpenNowBar } from "./NowBar.ts";
import TransferElement from "./TransferElement.ts";
import { Maid } from "../../modules/Maid.ts";
import Scheduler from "../../modules/Scheduler.ts";
import {
  FULLSCREEN_VIEW_ORDER,
  FullscreenTransitionGate,
  computeFullscreenFlipGeometry,
  getFullscreenLyricsContextTransition,
  getFullscreenViewScrollHandoff,
  mergeFullscreenTransitionTargets,
  stepFullscreenView,
  type FullscreenHost,
  type FullscreenView,
} from "../../utils/FullscreenPresentation.ts";
import {
  bindFullscreenViewNavigation,
  ensureFullscreenViewToolbar,
  syncFullscreenViewNavigation,
  type FullscreenViewNavigationHandle,
} from "../../utils/FullscreenViewNavigation.ts";
import "../../css/fullscreen-views.css";

export type { FullscreenHost, FullscreenView } from "../../utils/FullscreenPresentation.ts";

let cinemaViewOpen = false;
let hostGeneration = 0;
let pendingFullscreenExit: Promise<void> | null = null;

const Fullscreen = {
  Open,
  Close,
  Toggle,
  SetHost,
  SetView,
  StepView,
  ResetView,
  EnsureViewControls,
  IsOpen: false,
  get IsClosing() {
    return pendingFullscreenExit !== null;
  },
  CurrentHost: "closed" as FullscreenHost,
  CurrentView: "mixed" as FullscreenView,
  get CinemaViewOpen() {
    return cinemaViewOpen;
  },
  set CinemaViewOpen(value: boolean) {
    SetHost(Fullscreen.IsOpen ? (value ? "cinema" : "document") : "closed");
  },
};

const ControlsMaid = new Maid();

const toolbarIdleMs = 1000;
let controlsPage: HTMLElement | null = null;

let lastPageMouseMove: number | undefined;
let activeMediaBox: HTMLElement | null = null;

const Page_MouseMove = () => {
  if (!controlsPage) return;
  lastPageMouseMove = performance.now();
  if (ControlsMaid.Has("MouseMoveChecker")) return;
  controlsPage.classList.add("FullscreenPointerActive");
  scheduleControlsFade(toolbarIdleMs);
};

// Idle detection doesn't need a frame loop. Keep a single deadline and extend
// it only when it fires early, even for high-polling-rate pointing devices.
const scheduleControlsFade = (delay: number) => {
  ControlsMaid.Give(Scheduler.Timeout(() => {
    ControlsMaid.Clean("MouseMoveChecker");
    if (lastPageMouseMove === undefined) return;
    const remaining = toolbarIdleMs - (performance.now() - lastPageMouseMove);
    if (remaining > 0) scheduleControlsFade(Math.ceil(remaining));
    else controlsPage?.classList.remove("FullscreenPointerActive");
  }, delay), "MouseMoveChecker");
};

// Keep controls visible during drags that started on the cover, even if
// the pointer leaves it. The separate timeline below the cover stays independent.
export const SetControlsDragLock = (locked: boolean) => {
  if (!activeMediaBox) return;
  if (!locked) activeMediaBox.classList.remove("ControlsDragging");
  else if (activeMediaBox.matches(":hover")) activeMediaBox.classList.add("ControlsDragging");
};

let MediaBoxEventAbortController: AbortController | undefined;
let ViewControlsAbortController: AbortController | undefined;
let ViewControlsHandle: FullscreenViewNavigationHandle | undefined;
let ViewControlsPage: HTMLElement | undefined;
const viewTransitionGate = new FullscreenTransitionGate();
const activeViewAnimations = new Set<Animation>();
const activeLyricsFlipElements = new Set<HTMLElement>();
const activeViewTransitionElements = new Set<HTMLElement>();
let lyricsPresentationPendingExit = false;
let fullscreenEntryAnimationGeneration = 0;

function waitForPageSlide(page: HTMLElement): Promise<void> {
  return new Promise((resolve) => {
    const finish = () => {
      clearTimeout(fallback);
      page.removeEventListener("transitionend", onEnd);
      resolve();
    };
    const onEnd = (event: TransitionEvent) => {
      if (event.target === page && event.propertyName === "transform") finish();
    };
    // Covers detached pages and clients where a transition does not start.
    const fallback = setTimeout(finish, window.matchMedia("(prefers-reduced-motion: reduce)").matches ? 130 : 650);
    page.addEventListener("transitionend", onEnd);
  });
}

const nextAnimationFrame = () =>
  new Promise<void>((resolve) => requestAnimationFrame(() => resolve()));

const runFullscreenEntryAnimation = async (page: HTMLElement) => {
  const generation = ++fullscreenEntryAnimationGeneration;
  page.classList.add("frame_F_Entering");

  // Two frames guarantee the translated starting surface is painted after its
  // document/body handoff before we ask Chromium to transition it to rest.
  await nextAnimationFrame();
  await nextAnimationFrame();
  if (
    generation !== fullscreenEntryAnimationGeneration ||
    !Fullscreen.IsOpen ||
    PageContainer !== page
  ) {
    return;
  }

  page.classList.remove("frame_F_Enter");
  await waitForPageSlide(page);
  if (generation === fullscreenEntryAnimationGeneration) {
    page.classList.remove("frame_F_Entering");
  }
};

const cancelFullscreenEntryAnimation = (page?: HTMLElement | null) => {
  fullscreenEntryAnimationGeneration += 1;
  page?.classList.remove("frame_F_Enter", "frame_F_Entering");
};

const Page_MouseOut = () => {
  controlsPage?.classList.remove("FullscreenPointerActive");
  ControlsMaid.Clean("MouseMoveChecker");
  lastPageMouseMove = undefined;
};

export const ExitFullscreenElement = async () => {
  if (document.fullscreenElement) {
    await document.exitFullscreen();
  }
  Compactify();
};

export const EnterIcyLyricsFullscreen = async () => {
  const generation = hostGeneration;
  try {
    if (!document.fullscreenElement) {
      await document.documentElement.requestFullscreen();
    }
  } catch (err: unknown) {
    if (generation !== hostGeneration || !Fullscreen.IsOpen) return;
    // Browser user activation can expire during route setup. Keep the
    // working cinema surface, its Escape handler and the retry button.
    console.warn("Icy Lyrics: document fullscreen unavailable, using cinema", err);
    SetHost("cinema");
    Compactify();
    PageView.AppendViewControls(true);
    return;
  }

  if (generation === hostGeneration && Fullscreen.IsOpen && !Fullscreen.CinemaViewOpen) {
    document.documentElement.focus();
    const wasCompact = IsCompactMode();
    Compactify();
    if (wasCompact !== IsCompactMode()) PageView.AppendViewControls(true);
  }
};

function CleanupMediaBox() {
  MediaBoxEventAbortController?.abort();
  MediaBoxEventAbortController = undefined;

  ControlsMaid.CleanUp();

  lastPageMouseMove = undefined;
  controlsPage?.classList.remove("FullscreenPointerActive");
  controlsPage = null;
  activeMediaBox?.classList.remove("ControlsDragging");
  activeMediaBox = null;

  cancelViewAnimations(PageContainer);
  if (lyricsPresentationPendingExit && Fullscreen.CurrentView !== "lyrics") {
    PrepareFullscreenLyricsPresentationExit();
    ResetFullscreenLyricsPresentation();
    PageContainer?.classList.remove("FullscreenViewTransitionFromLyrics");
  }
  lyricsPresentationPendingExit = false;
}

function CleanupFullscreenViewControls() {
  ViewControlsAbortController?.abort();
  ViewControlsAbortController = undefined;
  ViewControlsHandle = undefined;
  ViewControlsPage = undefined;
}

function SetHost(host: FullscreenHost) {
  hostGeneration++;
  Fullscreen.CurrentHost = host;
  cinemaViewOpen = host === "cinema";
}

const applyViewClass = (page: HTMLElement, view: FullscreenView) => {
  page.classList.remove(...FULLSCREEN_VIEW_ORDER.map((item) => `FullscreenView--${item}`));
  page.classList.add(`FullscreenView--${view}`);
  page.dataset.fullscreenView = view;
  page.classList.toggle("FullscreenRevealMode", $fullscreenRevealMode.get());
};

const updateViewControls = (page: HTMLElement) => {
  const toolbar = ensureFullscreenViewToolbar(page);
  syncFullscreenViewNavigation(toolbar, Fullscreen.CurrentView);
};

/**
 * Keep one pair-independent set of non-overlapping compositor leaves for every
 * view switch. This is what lets a rapid second click capture the exact visual
 * midpoint of the first FLIP instead of changing from child to parent geometry
 * and snapping when the in-flight animations are cancelled.
 */
type ViewTransitionTarget = {
  element: HTMLElement;
  animationElement: HTMLElement;
  kind: "surface" | "lyrics-leaf" | "lyrics-context";
};

const readRenderedOpacity = (element: HTMLElement) => {
  const opacity = Number.parseFloat(getComputedStyle(element).opacity);
  return Number.isFinite(opacity) ? opacity : 1;
};

const readTargetOpacity = ({ element, animationElement, kind }: ViewTransitionTarget) =>
  kind === "lyrics-leaf"
    ? readRenderedOpacity(animationElement) * readRenderedOpacity(element)
    : readRenderedOpacity(animationElement);

const trackViewTransitionTargets = (targets: readonly ViewTransitionTarget[]) => {
  targets.forEach(({ element, animationElement }) => {
    activeViewTransitionElements.add(element);
    activeViewTransitionElements.add(animationElement);
  });
};

const getLyricsContextCarriers = (
  page: HTMLElement,
  lyricsLeaves: readonly HTMLElement[]
): HTMLElement[] => {
  const excluded = new Set(
    lyricsLeaves
      .map((element) => getLyricsLineCarrier(element))
      .filter((element): element is HTMLElement => element !== null)
  );
  return [...page.querySelectorAll<HTMLElement>(".VirtualLyricsContainer .IcyLyricsLineCarrier")]
    .filter((carrier) => carrier.isConnected && carrier.firstElementChild && !excluded.has(carrier));
};

const appendFreshLyricsContextTargets = (
  page: HTMLElement,
  targets: ViewTransitionTarget[]
): ViewTransitionTarget[] => {
  const existing = new Set(targets.map(({ element }) => element));
  const lyricsLeaves = targets
    .filter(({ kind }) => kind === "lyrics-leaf")
    .map(({ element }) => element);
  const fresh = getLyricsContextCarriers(page, lyricsLeaves)
    .filter((element) => !existing.has(element))
    .map((element): ViewTransitionTarget => ({
      element,
      animationElement: element,
      kind: "lyrics-context",
    }));
  return [...targets, ...fresh];
};

const getViewTransitionTargets = (
  page: HTMLElement,
  previous: FullscreenView,
  next: FullscreenView
): ViewTransitionTarget[] => {
  const crossesLyricsBoundary = previous === "lyrics" || next === "lyrics";
  const lyricsLeaves = crossesLyricsBoundary
    ? mergeFullscreenTransitionTargets(GetFullscreenLyricsTransitionTargets(), [
        ...activeLyricsFlipElements,
      ]).filter((element) => element.isConnected)
    : [];
  const contextCarriers = crossesLyricsBoundary
    ? getLyricsContextCarriers(page, lyricsLeaves)
    : [];
  const surfaces = [
    page.querySelector<HTMLElement>(".ContentBox .NowBar .Header .MediaBox"),
    page.querySelector<HTMLElement>(".ContentBox .NowBar .Header .Metadata"),
    ...page.querySelectorAll<HTMLElement>(".ContentBox .NowBar .Header > .Timeline"),
    ...(lyricsLeaves.length > 0
      ? []
      : [page.querySelector<HTMLElement>(".ContentBox .LyricsContainer")]),
  ].filter((element): element is HTMLElement => element !== null);

  return [
    ...surfaces.map(
      (element): ViewTransitionTarget => ({
        element,
        animationElement: element,
        kind: "surface",
      })
    ),
    ...lyricsLeaves.map((element) => ({
      element,
      animationElement: getLyricsLineCarrier(element) ?? element,
      kind: "lyrics-leaf" as const,
    })),
    ...contextCarriers.map(
      (element): ViewTransitionTarget => ({
        element,
        animationElement: element,
        kind: "lyrics-context",
      })
    ),
  ];
};

const cleanupLyricsFlipTargets = () => {
  // The set includes every context carrier added during recentering, including
  // detached rows. Avoid walking the whole lyric/word DOM after each switch.
  activeViewTransitionElements.forEach((element) => {
    element.classList.remove(
      "FullscreenViewFlipLine",
      "FullscreenViewFlipVisual",
      "FullscreenViewFlipCarrier",
      "FullscreenViewContextCarrier"
    );
  });
  activeViewTransitionElements.clear();
};

function cancelViewAnimations(page: HTMLElement | null | undefined) {
  viewTransitionGate.cancel();
  activeViewAnimations.forEach((animation) => animation.cancel());
  activeViewAnimations.clear();
  activeLyricsFlipElements.clear();
  page?.classList.remove("FullscreenViewTransitioning");
  cleanupLyricsFlipTargets();
  // A cancelled lyrics->mixed FLIP has no completion callback to perform its
  // deferred virtual-list layout pass, so consume it synchronously here.
  flushDeferredLyricsPresentationRemeasure();
}

function SetView(view: FullscreenView, animate = true) {
  const page = PageContainer;
  if (!page || !Fullscreen.IsOpen || !FULLSCREEN_VIEW_ORDER.includes(view)) return;
  if (view === Fullscreen.CurrentView && page.dataset.fullscreenView === view) {
    updateViewControls(page);
    return;
  }

  const previous = Fullscreen.CurrentView;
  Fullscreen.CurrentView = view;
  const restoresVirtualLyricsList =
    getFullscreenViewScrollHandoff(previous, view) === "pin-then-smooth";

  const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  let targets = getViewTransitionTargets(page, previous, view);
  const lyricsContextTransition = getFullscreenLyricsContextTransition(previous, view);

  // Capture the currently rendered frame before cancelling an in-flight FLIP,
  // so rapid edge clicks rebase smoothly from the visual midpoint.
  const first = new Map(
    targets.map((target) => [
      target.element,
      {
        rect: target.element.getBoundingClientRect(),
        opacity: readTargetOpacity(target),
      },
    ])
  );
  // A rapid second view change cancels the previous FLIP. Capture its rendered
  // midpoint first, then consume any deferred list measurement before the new
  // Last layout is committed. No paint occurs between these synchronous steps,
  // so the new inversion continues from the exact visible frame.
  flushDeferredLyricsPresentationRemeasure();
  activeViewAnimations.forEach((animation) => animation.cancel());
  activeViewAnimations.clear();
  cleanupLyricsFlipTargets();
  targets.forEach(({ element, animationElement, kind }) => {
    if (kind === "lyrics-leaf") {
      element.classList.add("FullscreenViewFlipLine");
      animationElement.classList.add("FullscreenViewFlipCarrier");
    } else if (kind === "lyrics-context") {
      animationElement.classList.add("FullscreenViewContextCarrier");
    }
  });
  trackViewTransitionTargets(targets);
  activeLyricsFlipElements.clear();
  targets.forEach(({ element, kind }) => {
    if (kind === "lyrics-leaf") activeLyricsFlipElements.add(element);
  });
  const token = viewTransitionGate.begin();

  if (view === "lyrics") {
    lyricsPresentationPendingExit = false;
    page.classList.remove("FullscreenViewTransitionFromLyrics");
  } else if (previous === "lyrics" || lyricsPresentationPendingExit) {
    lyricsPresentationPendingExit = true;
    page.classList.add("FullscreenViewTransitionFromLyrics");
  }

  page.classList.toggle("FullscreenViewTransitioning", animate && previous !== view);
  applyViewClass(page, view);
  // Stage synchronously before the browser paints, using the final view bounds
  // so Reveal fits once and both FLIP endpoints use the same animator nodes.
  if (view === "lyrics") {
    PrepareFullscreenLyricsPresentation();
    if (animate && previous !== view) deferLyricsPresentationRemeasure();
  }
  updateViewControls(page);
  // The focus-stage exit below explicitly centers the mixed virtual list before
  // its Last boxes are read. ResetLastLine would make the ordinary auto-scroller
  // write scrollTop again on the next lyrics frame, moving every carrier's base
  // coordinate underneath the compositor FLIP. Preserve the tracked line for
  // this one boundary; any playback drift is reconciled smoothly after landing.
  if (!restoresVirtualLyricsList) ResetLastLine();

  // Restore animator-owned lyric nodes before measuring the mixed-view Last
  // boxes. Their temporary class suppresses renderer transitions while WAAPI
  // moves the same stable leaves from focus back into the virtual list.
  if (lyricsPresentationPendingExit && Fullscreen.CurrentView !== "lyrics") {
    const exitAnchorIndex = PrepareFullscreenLyricsPresentationExit();
    ResetFullscreenLyricsPresentation(true);
    // Resetting presentation mode restores the real lines into their virtual
    // wrappers and measures their mixed-view sizes. Consume that measurement
    // before reading the FLIP Last boxes, then recenter once against the fresh
    // cache and re-arm the deferred gate. Previously this work ran only in the
    // finish callback: the carriers landed on stale, tightly packed wrapper
    // coordinates and visibly jumped when TanStack committed the true starts.
    flushDeferredLyricsPresentationRemeasure();
    if (exitAnchorIndex !== null) {
      PrepareFullscreenLyricsPresentationExit(exitAnchorIndex);
    } else {
      // Static/notice layouts have no focus anchor, but their settled mixed
      // geometry must still remain pinned until the container FLIP completes.
      deferLyricsPresentationRemeasure();
    }
    // The recenter can replace the mounted virtual window. Add its freshly
    // connected context carriers so the whole visible list participates in the
    // handoff rather than popping in after the three focus rows land.
    targets = appendFreshLyricsContextTargets(page, targets);
    targets
      .filter(({ kind }) => kind === "lyrics-context")
      .forEach(({ animationElement }) =>
        animationElement.classList.add("FullscreenViewContextCarrier")
      );
    trackViewTransitionTargets(targets);
  }

  // Read every Last box before starting any animation. Mixing reads with
  // `animate()` writes forces extra style/layout work during setup.
  const last = new Map(
    targets.map((target) => [
      target.element,
      {
        rect: target.element.getBoundingClientRect(),
        opacity: readTargetOpacity(target),
        carrier: target.kind === "lyrics-leaf" && !reducedMotion
          ? target.animationElement.getBoundingClientRect()
          : undefined,
      },
    ])
  );

  // Target opacity must be measured before normalising the renderer-owned line
  // to opacity 1. The carrier then owns the complete crossfade without losing
  // focus-role values such as Previous=.3 or background=.58.
  targets.forEach(({ element, kind }) => {
    if (kind === "lyrics-leaf") element.classList.add("FullscreenViewFlipVisual");
  });

  const finish = () => {
    if (!viewTransitionGate.isCurrent(token)) return;
    // Consume the deferred TanStack pass while the transition marker still
    // suppresses renderer transitions and non-target rows. Removing these
    // classes first exposed one frame of post-measure geometry at the endpoint.
    if (restoresVirtualLyricsList) flushDeferredLyricsPresentationRemeasure();
    // `fill: both` holds the exact endpoint until this microtask has settled the
    // base layout. Release those effects deliberately; otherwise completed
    // Animation objects would continue overriding future carrier transforms.
    activeViewAnimations.forEach((animation) => animation.cancel());
    activeViewAnimations.clear();
    page.classList.remove("FullscreenViewTransitioning");
    cleanupLyricsFlipTargets();
    activeLyricsFlipElements.clear();
    if (lyricsPresentationPendingExit && Fullscreen.CurrentView !== "lyrics") {
      // The focus stage was already restored with a deferred remeasure before
      // the FLIP. Do not reset it a second time here: that would cancel the
      // deferred gate and move the list on the frame after the carriers land.
      lyricsPresentationPendingExit = false;
      page.classList.remove("FullscreenViewTransitionFromLyrics");
    }
    // Role updates were pinned while the stable lyric leaves crossed between
    // the virtual list and focus stage. Reconcile once, after the compositor
    // animation, so a line change during the FLIP cannot leave stale context.
    if (Fullscreen.CurrentView === "lyrics") PrepareFullscreenLyricsPresentation();
    if (!restoresVirtualLyricsList) flushDeferredLyricsPresentationRemeasure();
    if (restoresVirtualLyricsList) {
      // The list was centered synchronously for the FLIP. If playback crossed a
      // line while it was running, let the ordinary renderer converge from that
      // exact landing position instead of teleporting to a newly-active row.
      QueueSmoothForceScroll();
    } else {
      QueueForceScroll();
    }
    GetCurrentLyricsContainerInstance()?.Resize();
  };

  if (!animate || previous === view || typeof targets[0]?.element.animate !== "function") {
    finish();
    return;
  }

  // The class switch above establishes the Last layout. Artwork uses the
  // independent translate/scale longhands. Lyric leaves already use those
  // longhands for focus choreography, so their view FLIP is composed through
  // `transform` instead. Both paths stay on the compositor.
  const duration = reducedMotion ? 90 : 440;
  const started: Animation[] = [];
  for (const { element, animationElement, kind } of targets) {
    const before = first.get(element);
    const after = last.get(element);
    if (!after || (kind !== "lyrics-context" && !before)) continue;
    let keyframes: Keyframe[];
    if (kind === "lyrics-context" && lyricsContextTransition) {
      const show = lyricsContextTransition === "show";
      const startOpacity = show ? 0 : (before?.opacity ?? 1);
      const endOpacity = show ? after.opacity : 0;
      if (reducedMotion) {
        keyframes = [{ opacity: startOpacity }, { opacity: endOpacity }];
      } else if (before) {
        const { deltaX, deltaY, scaleX, scaleY } = computeFullscreenFlipGeometry(
          before.rect,
          after.rect
        );
        keyframes = [
          {
            opacity: startOpacity,
            transformOrigin: "top left",
            transform: `translate3d(${deltaX}px, ${deltaY}px, 0) scale(${scaleX}, ${scaleY})`,
          },
          {
            opacity: endOpacity,
            transformOrigin: "top left",
            transform: "translate3d(0, 0, 0) scale(1, 1)",
          },
        ];
      } else {
        // The exit recenter can mount a row that did not exist in the hidden
        // lyrics layout. It has no First box, so bring only that new row in with
        // a short compositor drift while every connected row uses exact FLIP.
        keyframes = [
          {
            opacity: startOpacity,
            transform: show
              ? "translate3d(0, 22px, 0) scale(0.985)"
              : "translate3d(0, 0, 0) scale(1)",
          },
          {
            opacity: endOpacity,
            transform: show
              ? "translate3d(0, 0, 0) scale(1)"
              : "translate3d(0, -22px, 0) scale(0.985)",
          },
        ];
      }
    } else if (reducedMotion) {
      keyframes = [
        { opacity: Math.min(before!.opacity, 0.7) },
        { opacity: after.opacity },
      ];
    } else if (kind === "lyrics-leaf") {
      const { deltaX, deltaY, scaleX, scaleY } = computeFullscreenFlipGeometry(
        before!.rect,
        after.rect
      );
      // The line itself owns renderer-driven translate/scale longhands, many of
      // which are !important. Animate its stable carrier instead. Setting the
      // carrier origin to the final line's top-left makes the ordinary FLIP
      // deltas exact even when the carrier fills the whole focus stage.
      const carrierRect = after.carrier!;
      const originX = after.rect.left - carrierRect.left;
      const originY = after.rect.top - carrierRect.top;
      const transformOrigin = `${originX}px ${originY}px`;
      keyframes = [
        {
          opacity: before.opacity,
          transform: `translate3d(${deltaX}px, ${deltaY}px, 0) scale(${scaleX}, ${scaleY})`,
          transformOrigin,
        },
        {
          opacity: after.opacity,
          transform: "translate3d(0, 0, 0) scale(1, 1)",
          transformOrigin,
        },
      ];
    } else {
      const { deltaX, deltaY, scaleX, scaleY } = computeFullscreenFlipGeometry(
        before!.rect,
        after.rect
      );
      keyframes = [
        {
          opacity: before!.opacity,
          transformOrigin: "top left",
          translate: `${deltaX}px ${deltaY}px`,
          scale: `${scaleX} ${scaleY}`,
        },
        {
          opacity: after.opacity,
          transformOrigin: "top left",
          translate: "0 0",
          scale: "1 1",
        },
      ];
    }
    const animation = animationElement.animate(keyframes, {
      duration,
      easing: reducedMotion ? "ease-out" : "cubic-bezier(0.16, 1, 0.3, 1)",
      fill: "both",
    });
    activeViewAnimations.add(animation);
    started.push(animation);
  }

  if (started.length === 0) finish();
  else void Promise.allSettled(started.map((animation) => animation.finished)).then(finish);
}

function StepView(direction: -1 | 1) {
  SetView(stepFullscreenView(Fullscreen.CurrentView, direction));
}

function ResetView(animate = false) {
  Fullscreen.CurrentView = "mixed";
  const page = PageContainer;
  if (!page || !Fullscreen.IsOpen) return;
  applyViewClass(page, "mixed");
  updateViewControls(page);
  if (animate) page.classList.add("FullscreenViewTransitioning");
}

function EnsureViewControls(page: HTMLElement | null = PageContainer) {
  if (!page || !Fullscreen.IsOpen) return;

  const toolbar = ensureFullscreenViewToolbar(page);
  if (
    ViewControlsAbortController &&
    !ViewControlsAbortController.signal.aborted &&
    ViewControlsPage === page &&
    ViewControlsHandle?.toolbar === toolbar
  ) {
    ViewControlsHandle.update();
    return;
  }

  CleanupFullscreenViewControls();
  const controller = new AbortController();
  ViewControlsAbortController = controller;
  ViewControlsPage = page;
  ViewControlsHandle = bindFullscreenViewNavigation(page, document, controller.signal, {
    getCurrentView: () => Fullscreen.CurrentView,
    isActive: () => Fullscreen.IsOpen && PageContainer === page,
    onStep: StepView,
  });
}

$fullscreenRevealMode.listen((enabled) => {
  PageContainer?.classList.toggle("FullscreenRevealMode", enabled);
});

Global.Event.listen("page:destroy", CleanupFullscreenViewControls);

function Open(skipDocumentFullscreen: boolean = false) {
  const page = PageContainer;
  if (!page || Fullscreen.IsOpen || pendingFullscreenExit) return;

  Fullscreen.IsOpen = true;
  SetHost(skipDocumentFullscreen ? "cinema" : "document");
  TransferElement(page, document.body);
  const main = document.querySelector<HTMLElement>("#main");
  if (main) main.style.display = "none";
  page.classList.remove("frame_F_Exit");
  page.classList.add("Fullscreen", "frame_F_Enter");
  ResetView(false);
  ResetLastLine();

  // Kick off the page slide immediately. requestFullscreen can resolve late,
  // including after a fast close, and must never rearm an old entry animation.
  if (!skipDocumentFullscreen) void EnterIcyLyricsFullscreen();
  void runFullscreenEntryAnimation(page);

  Compactify(page);
  if ($forceCompactMode.get()) {
    page.classList.add("ForcedCompactMode");
    if (!IsCompactMode()) EnableCompactMode();
  }
  // OpenNowBar renders the page-level view controls synchronously. The same
  // buttons used to be destroyed and rebuilt again 50 and 75 ms later.
  OpenNowBar(true);

  if ($currentLyricsData.get().startsWith("NO_LYRICS:") && !IsCompactMode()) {
    page.querySelector(".ContentBox .LyricsContainer")?.classList.add("Hidden");
    page.querySelector(".ContentBox")?.classList.add("LyricsHidden");
  }

  activeMediaBox = page.querySelector<HTMLElement>(".ContentBox .NowBar .Header .MediaBox");
  controlsPage = page;
  MediaBoxEventAbortController = new AbortController();
  const { signal } = MediaBoxEventAbortController;
  page.addEventListener("mousemove", Page_MouseMove, { signal, passive: true });
  page.addEventListener("mouseleave", Page_MouseOut, { signal });


  Global.Event.evoke("fullscreen:open", null);
  GetCurrentLyricsContainerInstance()?.Resize();
}

function Close({ preserveDocumentFullscreen = false } = {}): Promise<void> {
  if (pendingFullscreenExit) return pendingFullscreenExit;
  if (!PageContainer || !Fullscreen.IsOpen) return Promise.resolve();
  pendingFullscreenExit = closePage(PageContainer, preserveDocumentFullscreen)
    .finally(() => { pendingFullscreenExit = null; });
  return pendingFullscreenExit;
}

async function closePage(page: HTMLElement, preserveDocumentFullscreen: boolean) {
  Fullscreen.IsOpen = false;
  SetHost("closed");
  cancelFullscreenEntryAnimation(page);
  cancelViewAnimations(page);
  CleanupFullscreenViewControls();
  // Only the sliding surface is unavailable. Blocking pointer events on the
  // entire document could leave Spotify inert if exitFullscreen rejected.
  document.querySelector<HTMLElement>("#main")?.style.removeProperty("display");
  page.inert = true;
  page.classList.add("frame_F_Exit");
  await waitForPageSlide(page);
  try {
    if (PageContainer !== page) return;
    if (Fullscreen.CurrentView === "lyrics" || page.classList.contains("FullscreenLyricsPresenting")) {
      ResetFullscreenLyricsPresentation();
    }
    lyricsPresentationPendingExit = false;
    page.classList.remove("FullscreenViewTransitionFromLyrics", "Fullscreen");
    page.classList.remove(...FULLSCREEN_VIEW_ORDER.map((item) => `FullscreenView--${item}`));
    delete page.dataset.fullscreenView;
    Fullscreen.CurrentView = "mixed";

    const host = GetPageRoot();
    if (host) TransferElement(page, host);
    if (!preserveDocumentFullscreen) {
      try {
        await ExitFullscreenElement();
      } catch (err) {
        console.warn("Icy Lyrics: could not exit document fullscreen", err);
      }
    }
    page.querySelector(".ContentBox .LyricsContainer")?.classList.remove("Hidden");
    page.querySelector(".ContentBox")?.classList.remove("LyricsHidden");

    ResetLastLine();
    if (!$isNowBarOpen.get()) CloseNowBar();
    else PageView.AppendViewControls(true);
    // NowBar owns media cleanup on this synchronous event.
    Global.Event.evoke("fullscreen:exit", null);
    GetCurrentLyricsContainerInstance()?.Resize();
  } finally {
    page.inert = false;
    page.classList.remove("frame_F_Exit");
  }
}

function Toggle(skipDocumentFullscreen: boolean = false) {
  const IcyPage = PageContainer;

  if (IcyPage) {
    if (Fullscreen.IsOpen) {
      Close();
    } else {
      Open(skipDocumentFullscreen);
    }
  }
}

export { CleanupMediaBox };
export default Fullscreen;
