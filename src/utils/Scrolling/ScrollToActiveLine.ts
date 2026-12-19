import {
  $currentLyricsType,
  $fullscreenOutroAnimation,
  $fullscreenRevealMode,
  $lyricsContainerExists,
  $playbackOffset,
  $simpleLyricsMode,
} from "../../utils/stores.ts";
import Global from "../../components/Global/Global.ts";
import { SpotifyPlayer } from "../../components/Global/SpotifyPlayer.ts";
import { PageContainer } from "../../components/Pages/PageView.ts";
import { IsCompactMode } from "../../components/Utils/CompactMode.ts";
import {
  type LyricsLine,
  LyricsObject,
  type LyricsSyllable,
  type LyricsType,
  getLyricsBetweenShow,
  readLyricsClock,
} from "../Lyrics/lyrics.ts";
import { ScrollIntoCenterViewCSS } from "../ScrollIntoView/Center.ts";
import { ScrollIntoTopViewCSS } from "../ScrollIntoView/Top.ts";
import {
  getLyricsVirtualizer,
  isLyricsPresentationMode,
  prepareLyricsPresentationExit,
  scrollLyricsToIndex,
  setLyricsPresentationIndices,
  setLyricsPresentationMode,
} from "../Lyrics/LyricsVirtualizer.ts";
import { getLyricsAnimationPosition } from "../Lyrics/Animator/Shared.ts";
import { setFrameClass, setFrameStyle } from "../DOM/FrameWrites.ts";
import { DeferredLyricsScroll, resolveLyricsScrollRequest } from "./ScrollRequest.ts";
import { ScrollEventBindings } from "./ScrollEventBindings.ts";
import { getScrollAnchor } from "./ScrollAnchor.ts";
import { syncPresentedRevealTiming } from "../Lyrics/Animator/Lyrics/LyricsSetter.ts";
import {
  FULLSCREEN_OUTRO_POP_DURATION_MS,
  FullscreenLineTransitionTracker,
  computeFullscreenOutroState,
  computeFullscreenRevealFit,
  getFullscreenLineTransitionKind,
  getFullscreenLineTransitionPlan,
  getFullscreenAudibleLineEnd,
  getGuaranteedFullscreenOutroStart,
  getRawPlaybackTimeForLyricsAnimation,
  isFullscreenInterludeFullySilent,
  resolveFullscreenLineTransitionRoles,
  shouldAdvanceCompletedFullscreenInterlude,
  type FullscreenLineTransitionKind,
  type FullscreenLineTransitionState,
  type FullscreenTimingInterval,
} from "../FullscreenPresentation.ts";

// Define proper types for variables
let lastLine: HTMLElement | null = null;
let isUserScrolling = false;
let lastUserScrollTime = 0;
let lastPosition: number | null = null;
const USER_SCROLL_COOLDOWN = 750; // 0.75 second cooldown

// Force scroll queue mechanism
let forceScrollQueued = false;
let smoothForceScrollQueued = false;

const scrollEventBindings = new ScrollEventBindings();
const deferredLyricsScroll = new DeferredLyricsScroll();

const wasDrasticPositionChange = (lastPosition: number, newPosition: number) => {
  const positionChange = Math.abs(newPosition - lastPosition);
  return positionChange > 1000;
};

const handleWindowFocus = () => ResetLastLine();
const handleWindowResize = () => {
  ResetLastLine();
  invalidateFullscreenRevealFits();
};

// Create ResizeObserver to monitor LyricsContent container dimensions
const lyricsContentObserver = new ResizeObserver(() => {
  ResetLastLine();
});

// Function to setup the observer
function setupLyricsContentObserver() {
  const lyricsContent = PageContainer?.querySelector(".LyricsContainer .LyricsContent");
  if (lyricsContent) {
    // Ensure we don't observe multiple times if called again
    lyricsContentObserver.disconnect();
    lyricsContentObserver.observe(lyricsContent);
  }
}

function handleUserScroll(ScrollSimplebar: any | null) {
  // Allow null
  if (!ScrollSimplebar) return; // Add null check
  deferredLyricsScroll.cancel();
  if (!isUserScrolling) {
    isUserScrolling = true;
    // Add HideLineBlur class when user starts scrolling
    const lyricsContent = PageContainer?.querySelector(".LyricsContainer .LyricsContent");
    if (lyricsContent) {
      lyricsContent.classList.add("HideLineBlur");
    } else {
      // --- NEW: Add warning if element not found ---
      console.warn(
        "IcyLyrics: Could not find .LyricsContent in handleUserScroll to add HideLineBlur."
      );
      // --- END NEW ---
    }
  }
  lastUserScrollTime = performance.now();
}

// Initialization function for scroll events and observers
export function InitializeScrollEvents(ScrollSimplebar: any) {
  if (!$lyricsContainerExists.get()) return;
  setupLyricsContentObserver();
  scrollEventBindings.bind(
    window,
    ScrollSimplebar?.getScrollElement() ?? null,
    handleWindowFocus,
    handleWindowResize,
    () => handleUserScroll(ScrollSimplebar)
  );
}

const ScrollTo = (
  container: HTMLElement,
  element: HTMLElement,
  instantScroll: boolean = false,
  type: "Center" | "Top" = "Center",
  lineIndex?: number
) => {
  if (
    PageContainer?.classList.contains("FullscreenView--lyrics") ||
    PageContainer?.classList.contains("FullscreenViewTransitioning")
  ) return;
  if (lineIndex !== undefined && getLyricsVirtualizer()) {
    scrollLyricsToIndex(
      lineIndex,
      type === "Top" ? "start" : "center",
      instantScroll,
      type === "Top" ? -85 : 30
    );
    return;
  }
  if (type === "Center") {
    ScrollIntoCenterViewCSS(container, element, -30, instantScroll);
  } else if (type === "Top") {
    ScrollIntoTopViewCSS(container, element, 85, instantScroll);
  }
};

type FocusLineRole = "FocusPreviousLine" | "FocusCurrentLine" | "FocusNextLine";

type FocusLineEntry = {
  line: LyricsLine | LyricsSyllable;
  index: number;
  element: HTMLElement;
};

type FocusLineState = {
  index: number;
  role: FocusLineRole;
  isBackground?: boolean;
  backgroundIndex?: number;
  isRevealCurrent?: boolean;
  transition?: "departing" | "outgoing" | "incoming" | "entering";
  transitionProgress?: number;
  transitionDirection?: -1 | 1;
};

const focusRoleClasses: FocusLineRole[] = [
  "FocusPreviousLine",
  "FocusCurrentLine",
  "FocusNextLine",
];

const fullscreenLineTransitionKindClasses = [
  "FullscreenLineTransition--line",
  "FullscreenLineTransition--enter-interlude",
  "FullscreenLineTransition--exit-interlude",
] as const;

const fullscreenLineTransitionTracker = new FullscreenLineTransitionTracker();
const presentedFocusLines = new Set<HTMLElement>();
let outroLine: HTMLElement | null = null;
const movingFocusLines: HTMLElement[] = [];
let focusLayout: {
  lines: LyricsLine[] | LyricsSyllable[];
  anchorIndex: number | null;
  fromIndex: number | null;
  reveal: boolean;
  outro: boolean;
} | null = null;
let finalGroup: {
  lines: LyricsLine[] | LyricsSyllable[];
  useTokenTiming: boolean;
  lead: FocusLineEntry | null;
  end: number;
} | null = null;

const IsLyricsFocusMode = () =>
  PageContainer?.classList.contains("FullscreenView--lyrics") === true;

const IsBackgroundFocusLine = (line: LyricsLine | LyricsSyllable | undefined) =>
  !!line &&
  ((line as LyricsSyllable).BGLine === true || line.HTMLElement?.classList.contains("bg-line"));

const IsDisplayableLeadLine = (line: LyricsLine | LyricsSyllable | undefined) =>
  !!line && !line.DotLine && !IsBackgroundFocusLine(line) && !!line.HTMLElement;

let fullscreenVocalTimingCache:
  | {
      lines: LyricsLine[] | LyricsSyllable[];
      intervals: FullscreenTimingInterval[];
    }
  | undefined;
let fullscreenInterludeSilenceCache = new WeakMap<
  LyricsLine | LyricsSyllable,
  { minimumDurationMs: number; eligible: boolean }
>();

const GetFullscreenVocalTimingIntervals = (lines: LyricsLine[] | LyricsSyllable[]) => {
  if (fullscreenVocalTimingCache?.lines === lines) return fullscreenVocalTimingCache.intervals;
  const intervals = lines
    .filter((line) => !line.DotLine)
    .map((line) => ({ startTime: line.StartTime, endTime: line.EndTime }));
  fullscreenVocalTimingCache = { lines, intervals };
  return intervals;
};

const IsEligibleFullscreenInterlude = (
  lines: LyricsLine[] | LyricsSyllable[],
  line: LyricsLine | LyricsSyllable,
  position: number
) => {
  if (line.DotLine !== true || !Number.isFinite(position)) return false;
  const minimumDurationMs = getLyricsBetweenShow() * 1000;
  let cached = fullscreenInterludeSilenceCache.get(line);
  if (!cached || cached.minimumDurationMs !== minimumDurationMs) {
    cached = {
      minimumDurationMs,
      eligible: isFullscreenInterludeFullySilent(
        { startTime: line.StartTime, endTime: line.EndTime },
        GetFullscreenVocalTimingIntervals(lines),
        minimumDurationMs
      ),
    };
    fullscreenInterludeSilenceCache.set(line, cached);
  }
  return cached.eligible && position >= line.StartTime && position < line.EndTime;
};

const GetNearestFocusLine = (
  lines: LyricsLine[] | LyricsSyllable[],
  index: number,
  direction: -1 | 1
): FocusLineEntry | null => {
  for (let i = index + direction; i >= 0 && i < lines.length; i += direction) {
    const line = lines[i];
    if (IsDisplayableLeadLine(line)) {
      return { line, index: i, element: line.HTMLElement };
    }
  }
  return null;
};

/** Previous lead within the current lyric section. Dot interludes stop the
 * ordinary lookup so callers can explicitly decide whether that completed
 * lead should remain visible. */
const GetPreviousFocusLine = (
  lines: LyricsLine[] | LyricsSyllable[],
  index: number
): FocusLineEntry | null => {
  for (let i = index - 1; i >= 0; i--) {
    const line = lines[i];
    if (line.DotLine) return null;
    if (IsDisplayableLeadLine(line)) {
      return { line, index: i, element: line.HTMLElement };
    }
  }
  return null;
};

/**
 * Preserve the completed lead through an interlude and through the first line
 * after it. This gives the dots a stable Previous row and lets the parked Next
 * lyric promote to Current without moving that row. A later ordinary line
 * transition naturally replaces it with the preceding post-interlude lyric.
 */
const GetPersistentPreviousFocusLine = (
  lines: LyricsLine[] | LyricsSyllable[],
  index: number
): FocusLineEntry | null => {
  const previous = GetPreviousFocusLine(lines, index);
  if (previous) return previous;

  let interludeIndex = index - 1;
  while (interludeIndex >= 0 && IsBackgroundFocusLine(lines[interludeIndex])) {
    interludeIndex--;
  }
  if (!lines[interludeIndex]?.DotLine) return null;
  return GetPreviousFocusLine(lines, interludeIndex);
};

/** Overlapping or backing vocals take priority over synthesized dots. Use
 * the original row so eligibility caching works for the entire interlude. */
const ResolveFullscreenFocusAnchor = (
  lines: LyricsLine[] | LyricsSyllable[],
  position: number
): FocusLineEntry | null => {
  const anchor = getScrollAnchor(lines, position);
  const index = anchor.vocalIndex >= 0 ? anchor.vocalIndex : anchor.index;
  const line = lines[index];
  if (!line?.HTMLElement) return null;
  if (line.DotLine && !IsEligibleFullscreenInterlude(lines, line, position)) return null;
  if (IsBackgroundFocusLine(line)) return GetNearestFocusLine(lines, index, -1);
  return { line, index, element: line.HTMLElement };
};

/** On focus entry or a seek there may be no retained row. Resolve the same
 * gap anchor for the transition targets and for the live stage. */
const GetGapFocusAnchor = (
  lines: LyricsLine[] | LyricsSyllable[],
  position: number
): FocusLineEntry | null => {
  if (getScrollAnchor(lines, position).start === -Infinity) return null;
  for (let i = lines.length - 1; i >= 0; i--) {
    const line = lines[i];
    if (!line.HTMLElement || line.StartTime > position || IsBackgroundFocusLine(line)) continue;
    if (!line.DotLine) return { line, index: i, element: line.HTMLElement };
    if (position >= line.EndTime && IsEligibleFullscreenInterlude(lines, line, line.StartTime)) {
      const next = GetNearestFocusLine(lines, i, 1);
      if (next) return next;
    }
  }
  return null;
};

const GetFocusEntryAtIndex = (
  lines: LyricsLine[] | LyricsSyllable[],
  index: number | null
): FocusLineEntry | null => {
  if (index === null || index < 0 || index >= lines.length) return null;
  const line = lines[index];
  if (!line?.HTMLElement) return null;
  if (!IsBackgroundFocusLine(line)) {
    return { line, index, element: line.HTMLElement };
  }

  for (let i = index - 1; i >= 0; i--) {
    const candidate = lines[i];
    if (candidate?.HTMLElement && !IsBackgroundFocusLine(candidate)) {
      return { line: candidate, index: i, element: candidate.HTMLElement };
    }
  }
  return null;
};

const GetAttachedBackgroundLines = (
  lines: LyricsLine[] | LyricsSyllable[],
  index: number
): FocusLineEntry[] => {
  const attached: FocusLineEntry[] = [];
  for (let i = index + 1; i < lines.length; i++) {
    const line = lines[i];
    if (!IsBackgroundFocusLine(line)) break;
    attached.push({ line, index: i, element: line.HTMLElement });
  }
  return attached;
};

const clearOutroState = () => {
  if (!outroLine) return;
  const page = PageContainer;
  page?.classList.remove("FullscreenOutroActive", "FullscreenOutroPopping");
  page?.style.removeProperty("--fullscreen-outro-progress");
  page?.style.removeProperty("--fullscreen-outro-pop-progress");
  const line = outroLine;
  line.classList.remove("FullscreenOutroLine");
  line.style.removeProperty("--fullscreen-outro-rotation");
  line.style.removeProperty("--fullscreen-outro-scale");
  line.style.removeProperty("--fullscreen-outro-opacity");
  outroLine = null;
};

const syncLineTransitionState = (
  state: FullscreenLineTransitionState | null,
  kind: FullscreenLineTransitionKind | null = null
) => {
  const page = PageContainer;
  const isActive = state?.active === true && state.direction !== 0;
  if (!page) return;
  setFrameClass(page, "FullscreenLineTransitionActive", isActive);
  fullscreenLineTransitionKindClasses.forEach((className) => {
    setFrameClass(page, className, isActive && className === `FullscreenLineTransition--${kind}`);
  });
  // Progress belongs to the handful of moving lines, not the page. Updating an
  // inherited page variable invalidated styles for every mounted word/letter.
  // setFocusLineState reconciles transition classes when a line settles.
};

function invalidateFullscreenRevealFits() {
  focusLayout = null;
  presentedFocusLines.forEach((line) => {
    if (!line.dataset.fullscreenRevealFitReady) return;
    delete line.dataset.fullscreenRevealFitReady;
    line.style.removeProperty("--fullscreen-reveal-fit");
  });
}

const syncRevealLineFit = (element: HTMLElement, enabled: boolean) => {
  if (!enabled || element.classList.contains("musical-line")) {
    if (element.dataset.fullscreenRevealFitReady) delete element.dataset.fullscreenRevealFitReady;
    setFrameStyle(element, "--fullscreen-reveal-fit", null);
    return;
  }
  if (element.dataset.fullscreenRevealFitReady === "true") return;
  // Only measure with the final focus-view geometry.
  if (!IsLyricsFocusMode()) return;
  const stage = element.closest<HTMLElement>(".FullscreenLyricsFocusStage");
  if (!stage) return;

  // The focus role has just changed, so this bounded calibration never enters
  // the steady per-frame lyric loop. scrollWidth catches an unbreakable token;
  // scrollHeight catches a many-row line after wrapping. One residual pass
  // absorbs text reflow caused by the first font-size correction.
  element.style.removeProperty("--fullscreen-reveal-fit");
  const maxWidth = element.clientWidth;
  const maxHeight = stage.clientHeight * 0.72;
  let fit = computeFullscreenRevealFit(
    element.scrollWidth,
    element.scrollHeight,
    maxWidth,
    maxHeight
  );
  element.style.setProperty("--fullscreen-reveal-fit", String(fit));
  if (fit < 1) {
    fit *= computeFullscreenRevealFit(
      element.scrollWidth,
      element.scrollHeight,
      maxWidth,
      maxHeight
    );
    element.style.setProperty("--fullscreen-reveal-fit", String(Math.min(1, fit)));
  }
  element.dataset.fullscreenRevealFitReady = "true";
};

const setFocusLineState = (element: HTMLElement, state: FocusLineState | null) => {
  for (const role of focusRoleClasses) {
    setFrameClass(element, role, state?.role === role);
  }
  setFrameClass(element, "FocusBackgroundLine", state?.isBackground === true);
  setFrameClass(element, "FocusRevealCurrentLine", state?.isRevealCurrent === true);
  setFrameClass(element, "FocusTransitionDeparting", state?.transition === "departing");
  setFrameClass(element, "FocusTransitionIncoming", state?.transition === "incoming");
  setFrameClass(element, "FocusTransitionOutgoing", state?.transition === "outgoing");
  setFrameClass(element, "FocusTransitionEntering", state?.transition === "entering");
  syncRevealLineFit(element, state?.isRevealCurrent === true);
  if (state?.isBackground) {
    setFrameStyle(element, "--focus-bg-offset", `${10 + (state.backgroundIndex ?? 0) * 5.2}cqh`);
  } else {
    setFrameStyle(element, "--focus-bg-offset", null);
  }
  if (state?.transition && state.transitionDirection) {
    setFrameStyle(element,
      "--fullscreen-line-transition-progress",
      (state.transitionProgress ?? 1).toFixed(4)
    );
    setFrameStyle(element,
      "--fullscreen-line-transition-direction",
      String(state.transitionDirection)
    );
  } else {
    setFrameStyle(element, "--fullscreen-line-transition-progress", null);
    setFrameStyle(element, "--fullscreen-line-transition-direction", null);
  }
};

const clearFocusRows = () => {
  focusLayout = null;
  finalGroup = null;
  movingFocusLines.length = 0;
  fullscreenLineTransitionTracker.reset();
  syncLineTransitionState(null);
  // Include detached animator nodes; a page query alone misses them on a
  // song/page ownership handoff and can leave stale focus styling on re-entry.
  presentedFocusLines.forEach((line) => setFocusLineState(line, null));
  presentedFocusLines.clear();
  clearOutroState();
};

export const ResetFullscreenLyricsPresentation = (deferVirtualizerRemeasure = false) => {
  clearFocusRows();
  setLyricsPresentationMode(false, deferVirtualizerRemeasure);
};

const GetFinalLeadLine = (lines: LyricsLine[] | LyricsSyllable[]): FocusLineEntry | null => {
  for (let i = lines.length - 1; i >= 0; i--) {
    if (IsDisplayableLeadLine(lines[i])) {
      return { line: lines[i], index: i, element: lines[i].HTMLElement };
    }
  }
  return null;
};

const updateOutro = (
  lines: LyricsLine[] | LyricsSyllable[],
  rawPosition: number,
  reveal: boolean
): FocusLineEntry | null => {
  if (!$fullscreenOutroAnimation.get()) {
    clearOutroState();
    return null;
  }

  // Token timings are immutable until the next apply. Keep duration and
  // playback offsets live, but resolve the final vocal group just once.
  const useTokenTiming = $currentLyricsType.get() === "Syllable";
  if (finalGroup?.lines !== lines || finalGroup.useTokenTiming !== useTokenTiming) {
    const lead = GetFinalLeadLine(lines);
    let end = 0;
    if (lead) {
      end = getFullscreenAudibleLineEnd(lead.line, useTokenTiming);
      for (const bg of GetAttachedBackgroundLines(lines, lead.index)) {
        end = Math.max(end, getFullscreenAudibleLineEnd(bg.line, useTokenTiming));
      }
    }
    finalGroup = { lines, useTokenTiming, lead, end };
  }
  const finalLine = finalGroup.lead;
  if (!finalLine) {
    clearOutroState();
    return null;
  }
  const duration = SpotifyPlayer.GetDuration();
  const rawGroupEnd = getRawPlaybackTimeForLyricsAnimation(
    finalGroup.end,
    $playbackOffset.get(),
    getLyricsAnimationPosition(0, $simpleLyricsMode.get())
  );
  const outroStart = getGuaranteedFullscreenOutroStart(
    rawGroupEnd,
    duration,
    FULLSCREEN_OUTRO_POP_DURATION_MS
  );
  if (rawPosition < outroStart) {
    clearOutroState();
    return null;
  }
  const state = computeFullscreenOutroState(
    rawPosition,
    outroStart,
    duration,
    FULLSCREEN_OUTRO_POP_DURATION_MS,
    reveal ? 1 : 1.18
  );
  if (!state.active) {
    clearOutroState();
    return null;
  }

  if (outroLine && outroLine !== finalLine.element) clearOutroState();
  outroLine = finalLine.element;
  setFrameClass(outroLine, "FullscreenOutroLine", true);
  setFrameStyle(outroLine, "--fullscreen-outro-rotation", `${state.rotationDeg}deg`);
  setFrameStyle(outroLine, "--fullscreen-outro-scale", state.scale.toFixed(4));
  setFrameStyle(outroLine, "--fullscreen-outro-opacity", state.opacity.toFixed(4));
  if (PageContainer) {
    setFrameClass(PageContainer, "FullscreenOutroActive", true);
    setFrameClass(PageContainer, "FullscreenOutroPopping", state.popProgress > 0);
  }
  return finalLine;
};

const UpdateFullscreenLyricsPresentation = (
  lines: LyricsLine[] | LyricsSyllable[],
  position: number,
  rawPosition: number,
  forceReconcile = false
) => {
  const reveal = $fullscreenRevealMode.get();
  const directAnchor = ResolveFullscreenFocusAnchor(lines, position);
  let transition = fullscreenLineTransitionTracker.update(directAnchor?.index ?? null, position);
  if (!directAnchor && transition.anchorIndex === null) {
    const gap = GetGapFocusAnchor(lines, position);
    if (gap) transition = fullscreenLineTransitionTracker.update(gap.index, position);
  }
  // A short untimed gap keeps the last lyric visible in both modes. Interlude
  // gaps are different: the lyric parked below the dots is promoted as soon as
  // the dots finish, even if its first word starts a little later.
  if (directAnchor === null && transition.anchorIndex !== null) {
    const heldLine = lines[transition.anchorIndex];
    if (heldLine?.DotLine) {
      const nextLine = GetNearestFocusLine(lines, transition.anchorIndex, 1);
      if (
        shouldAdvanceCompletedFullscreenInterlude(position, heldLine.EndTime, nextLine !== null)
      ) {
        transition = fullscreenLineTransitionTracker.update(nextLine!.index, position, true);
      }
    }
  }
  const finalLine = updateOutro(lines, rawPosition, reveal);
  const anchorIndex = finalLine?.index ?? transition.anchorIndex;
  const fromIndex = finalLine ? null : transition.fromIndex;
  // Roles and virtualizer ownership change at row boundaries, unlike word
  // masks. Between boundaries only moving rows need their progress updated.
  if (
    !forceReconcile &&
    focusLayout?.lines === lines &&
    focusLayout.anchorIndex === anchorIndex &&
    focusLayout.fromIndex === fromIndex &&
    focusLayout.reveal === reveal &&
    focusLayout.outro === !!finalLine &&
    isLyricsPresentationMode()
  ) {
    if (movingFocusLines.length) {
      const progress = transition.progress.toFixed(4);
      for (const line of movingFocusLines) {
        setFrameStyle(line, "--fullscreen-line-transition-progress", progress);
      }
    }
    return;
  }

  const desired = new Map<HTMLElement, FocusLineState>();
  const anchor = directAnchor ?? GetFocusEntryAtIndex(lines, transition.anchorIndex);

  const add = (
    entry: FocusLineEntry | null,
    role: FocusLineRole,
    state: Omit<FocusLineState, "role" | "index"> = {}
  ) => {
    if (!entry) return;
    desired.set(entry.element, { index: entry.index, role, ...state });
    if (entry.line.DotLine) return;
    GetAttachedBackgroundLines(lines, entry.index).forEach((background, index) => {
      desired.set(background.element, {
        index: background.index,
        role,
        ...state,
        isRevealCurrent: false,
        isBackground: true,
        backgroundIndex: index,
      });
    });
  };

  if (finalLine) {
    desired.set(finalLine.element, {
      index: finalLine.index,
      role: "FocusCurrentLine",
      isRevealCurrent: reveal,
    });
  } else if (anchor) {
    if (!reveal) add(GetPersistentPreviousFocusLine(lines, anchor.index), "FocusPreviousLine");
    add(anchor, "FocusCurrentLine", { isRevealCurrent: reveal });
    if (!reveal) add(GetNearestFocusLine(lines, anchor.index, 1), "FocusNextLine");
  }

  const outgoing = GetFocusEntryAtIndex(lines, fromIndex);
  const incoming = transition.active ? anchor : null;
  const hasLineTransition =
    transition.active &&
    transition.direction !== 0 &&
    outgoing !== null &&
    incoming !== null &&
    outgoing.index !== incoming.index;
  if (hasLineTransition) {
    const direction = transition.direction as -1 | 1;
    const kind = getFullscreenLineTransitionKind(
      outgoing.line.DotLine === true,
      incoming.line.DotLine === true
    );
    const plan = getFullscreenLineTransitionPlan(kind, reveal);
    const roles = resolveFullscreenLineTransitionRoles(reveal, direction);
    const transitionState = {
      transitionProgress: transition.progress,
      transitionDirection: direction,
    };
    if (kind === "enter-interlude") {
      // Evict the older Previous row, settle the just-completed lead into its
      // place, and bring the dots to center. The lyric below the dots was
      // already Next and remains completely still for the whole interlude.
      if (plan.showDepartingPrevious) {
        add(GetPersistentPreviousFocusLine(lines, outgoing.index), "FocusPreviousLine", {
          ...transitionState,
          transition: "departing",
        });
      }
      add(outgoing, plan.keepCompletedLeadAsPrevious ? "FocusPreviousLine" : "FocusCurrentLine", {
        ...transitionState,
        isRevealCurrent: reveal,
        transition: "outgoing",
      });
      add(incoming, "FocusCurrentLine", {
        ...transitionState,
        isRevealCurrent: reveal,
        transition: "incoming",
      });
    } else if (kind === "exit-interlude") {
      // The next lyric has stayed parked below the dots. Promote it without
      // moving the completed pre-interlude lead out of Previous.
      if (plan.keepCompletedLeadAsPrevious) {
        add(GetPersistentPreviousFocusLine(lines, outgoing.index), "FocusPreviousLine");
      }
      // A synthesized dot window can be shortened by a background/duet group
      // that was not considered when the row was created. Once any vocal is
      // active, unmount the dots immediately instead of crossfading them over
      // the singer for the remainder of the focus transition.
      if (IsEligibleFullscreenInterlude(lines, outgoing.line, position)) {
        add(outgoing, "FocusCurrentLine", {
          ...transitionState,
          isRevealCurrent: reveal,
          transition: "outgoing",
        });
      }
      add(incoming, "FocusCurrentLine", {
        ...transitionState,
        isRevealCurrent: reveal,
        transition: "incoming",
      });
      if (plan.showEnteringNext) {
        add(GetNearestFocusLine(lines, incoming.index, 1), "FocusNextLine", {
          ...transitionState,
          transition: "entering",
        });
      }
    } else if (reveal) {
      // Reveal has no persistent context rows, but still uses the same
      // playback-clock transition so seeks and pauses remain deterministic.
      add(outgoing, roles.outgoing, {
        ...transitionState,
        isRevealCurrent: true,
        transition: "outgoing",
      });
      add(incoming, roles.incoming, {
        ...transitionState,
        isRevealCurrent: true,
        transition: "incoming",
      });
    } else {
      // Four-part conveyor: old previous exits, current becomes previous, next
      // becomes current, and a fresh next lyric rises from below the viewport.
      add(GetPersistentPreviousFocusLine(lines, outgoing.index), "FocusPreviousLine", {
        ...transitionState,
        transition: "departing",
      });
      add(outgoing, roles.outgoing, {
        ...transitionState,
        transition: "outgoing",
      });
      add(incoming, roles.incoming, {
        ...transitionState,
        transition: "incoming",
      });
      add(GetNearestFocusLine(lines, incoming.index, 1), "FocusNextLine", {
        ...transitionState,
        transition: "entering",
      });
    }
    syncLineTransitionState(transition, kind);
  } else {
    syncLineTransitionState(null);
  }

  setLyricsPresentationIndices(Array.from(desired.values(), (state) => state.index));

  movingFocusLines.length = 0;
  presentedFocusLines.forEach((line) => {
    if (!desired.has(line)) {
      setFocusLineState(line, null);
      presentedFocusLines.delete(line);
    }
  });
  desired.forEach((state, line) => {
    setFocusLineState(line, state);
    if (state.transition) movingFocusLines.push(line);
    presentedFocusLines.add(line);
  });
  focusLayout = { lines, anchorIndex, fromIndex, reveal, outro: !!finalLine };
};

/**
 * Mount the current animator-owned focus lines before painting the lyrics
 * view. This prevents one frame of the full virtual list
 * flashing between regular fullscreen and the focus stage.
 */
export const PrepareFullscreenLyricsPresentation = () => {
  const currentType = $currentLyricsType.get() as LyricsType;
  if (currentType !== "Line" && currentType !== "Syllable") return;
  const lines = LyricsObject.Types[currentType].Lines as LyricsLine[] | LyricsSyllable[];
  const position = getLyricsAnimationPosition(SpotifyPlayer.GetPosition(), $simpleLyricsMode.get());
  const rawPosition = SpotifyPlayer.GetRawPosition();
  UpdateFullscreenLyricsPresentation(lines, position, rawPosition, true);
  syncPresentedRevealTiming(lines, position);
};

/** Align the hidden virtual list to the focus anchor before its lines are
 * restored for a lyrics-to-mixed FLIP. Without this, a long stay in focus mode
 * can leave TanStack several verses behind and immediately unmount the very
 * leaves the transition is trying to animate. */
export const PrepareFullscreenLyricsPresentationExit = (knownIndex?: number): number | null => {
  const focusLine =
    knownIndex === undefined
      ? (PageContainer?.querySelector<HTMLElement>(
          ".FullscreenLyricsFocusStage .FocusTransitionIncoming:not(.FocusBackgroundLine)"
        ) ??
        PageContainer?.querySelector<HTMLElement>(
          ".FullscreenLyricsFocusStage .FocusCurrentLine:not(.FocusBackgroundLine, .FocusTransitionOutgoing)"
        ))
      : null;
  const index = knownIndex ?? Number(focusLine?.dataset.fullscreenFocusIndex);
  if (!Number.isInteger(index) || index < 0) return null;
  prepareLyricsPresentationExit(index, 30);
  return index;
};

const UpdateFullscreenLyricsFrame = (position: number, rawPosition: number) => {
  if (!Number.isFinite(position) || !Number.isFinite(rawPosition)) return;
  // Pin ownership until the view FLIP completes and reconciles once.
  if (PageContainer?.classList.contains("FullscreenViewTransitioning")) return;
  if (!IsLyricsFocusMode()) {
    if (presentedFocusLines.size || PageContainer?.classList.contains("FullscreenLyricsPresenting")) {
      ResetFullscreenLyricsPresentation();
    }
    return;
  }
  const currentType = $currentLyricsType.get() as LyricsType;
  if (currentType !== "Line" && currentType !== "Syllable") return;
  const lines = LyricsObject.Types[currentType].Lines as LyricsLine[] | LyricsSyllable[];
  if (!lines.length) return;
  UpdateFullscreenLyricsPresentation(lines, position, rawPosition);
};

/**
 * Stable lyric leaves used by the fullscreen view FLIP. The returned elements
 * are the same animator-owned nodes before and after they move into the focus
 * stage, so the compositor can translate them without cloning or rebuilding
 * lyric markup.
 */
export const GetFullscreenLyricsTransitionTargets = (): HTMLElement[] => {
  const staged = PageContainer?.querySelectorAll<HTMLElement>(
    ".FullscreenLyricsFocusStage .line[data-fullscreen-focus-index]"
  );
  if (staged && staged.length > 0) return [...staged];

  const currentType = $currentLyricsType.get() as LyricsType;
  if (currentType !== "Line" && currentType !== "Syllable") return [];
  const lines = LyricsObject.Types[currentType].Lines as LyricsLine[] | LyricsSyllable[];
  if (!lines.length) return [];

  const position = getLyricsAnimationPosition(SpotifyPlayer.GetPosition(), $simpleLyricsMode.get());
  const anchor = ResolveFullscreenFocusAnchor(lines, position) ?? GetGapFocusAnchor(lines, position);
  if (!anchor) return [];

  const targets = new Set<HTMLElement>();
  const add = (entry: FocusLineEntry | null) => {
    if (!entry) return;
    targets.add(entry.element);
    if (!entry.line.DotLine) {
      GetAttachedBackgroundLines(lines, entry.index).forEach((background) => {
        targets.add(background.element);
      });
    }
  };

  const reveal = $fullscreenRevealMode.get();
  if (!reveal) add(GetPersistentPreviousFocusLine(lines, anchor.index));
  add(anchor);
  if (!reveal) add(GetNearestFocusLine(lines, anchor.index, 1));

  return [...targets].filter((element) => element.isConnected);
};

const resetPlaybackDrivenPresentationState = () => {
  deferredLyricsScroll.cancel();
  clearFocusRows();
  fullscreenVocalTimingCache = undefined;
  fullscreenInterludeSilenceCache = new WeakMap();
};

Global.Event.listen("lyrics:frame", UpdateFullscreenLyricsFrame);
Global.Event.listen("lyrics:apply", resetPlaybackDrivenPresentationState);
Global.Event.listen("lyrics:not-apply", resetPlaybackDrivenPresentationState);
Global.Event.listen("page:destroy", resetPlaybackDrivenPresentationState);
Global.Event.listen("playback:songchange", resetPlaybackDrivenPresentationState);
Global.Event.listen("song:seek", resetPlaybackDrivenPresentationState);

const GetScrollType = (): "Center" | "Top" => {
  if (IsLyricsFocusMode()) return "Center";
  return IsCompactMode() ? "Top" : "Center";
};

const policyEventPreset = "policy:";

let allowForceScrolling = true;

export const SetForceScrollingPolicy = (value: boolean) => {
  allowForceScrolling = value; // true = allow force scrolling, false = disallow force scrolling
  Global.Event.evoke(`${policyEventPreset}force-scrolling`, value);
};
export const GetForceScrollingPolicy = () => {
  return allowForceScrolling;
};

function endUserScroll() {
  if (!isUserScrolling) return;
  isUserScrolling = false;
  PageContainer?.querySelector(".LyricsContainer .LyricsContent")?.classList.remove("HideLineBlur");
}

export function ScrollToActiveLine(ScrollSimplebar: any, clock = readLyricsClock()) {
  const type = $currentLyricsType.get();
  if ((type !== "Line" && type !== "Syllable") || !$lyricsContainerExists.get()) return;
  // A view FLIP owns the list's coordinates until the carriers land.
  if (PageContainer?.classList.contains("FullscreenViewTransitioning")) return;
  const { positionMs, isPlaying } = clock;
  if (IsLyricsFocusMode()) {
    lastPosition = positionMs;
    return;
  }

  const lines = LyricsObject.Types[type].Lines;
  if (!lines.length || !Number.isFinite(positionMs)) return;
  // Dragging the thumb produces neither a wheel nor a touchmove event.
  if (ScrollSimplebar?.isDragging) {
    handleUserScroll(ScrollSimplebar);
    lastPosition = positionMs;
    return;
  }
  const position = getLyricsAnimationPosition(positionMs, $simpleLyricsMode.get());
  const anchor = getScrollAnchor(lines, position);
  const request = resolveLyricsScrollRequest({
    forceQueued: forceScrollQueued,
    smoothQueued: smoothForceScrollQueued,
    lastLineMissing: lastLine === null,
    pausedPositionChanged: !isPlaying && lastPosition !== positionMs,
    drasticPositionChange: lastPosition !== null && wasDrasticPositionChange(lastPosition, positionMs),
  });
  if (request && !allowForceScrolling) return;
  lastPosition = positionMs;

  // A jump into a short untimed gap should land near that gap, even when
  // the old viewport is many verses away. During playback just hold still.
  let index = anchor.index;
  if (anchor.atEnd) index = lines.length - 1;
  else if (index < 0 && request) {
    index = lines.length - 1;
    while (index > 0 && (lines[index].StartTime > position || (lines[index] as LyricsSyllable).BGLine)) {
      index--;
    }
  }
  const element = lines[index]?.HTMLElement;
  if (!element || (!request && element === lastLine && !isUserScrolling)) return;
  const container = ScrollSimplebar?.getScrollElement() as HTMLElement;
  if (!container) return;

  if (request) {
    endUserScroll();
    deferredLyricsScroll.cancel();
    lastLine = element;
    ScrollTo(container, element, request === "instant", GetScrollType(), index);
    forceScrollQueued = false;
    smoothForceScrollQueued = false;
    return;
  }

  if (isUserScrolling && performance.now() - lastUserScrollTime <= USER_SCROLL_COOLDOWN) return;
  // Virtual wrappers are translated, so offsetTop is zero even for a visible
  // row. Mount membership includes overscan and needs no synchronous layout.
  if (getLyricsVirtualizer()) {
    if (isUserScrolling && !element.isConnected && !anchor.atEnd) return;
  } else if (!anchor.atEnd) {
    const lineRect = element.getBoundingClientRect();
    const bounds = container.getBoundingClientRect();
    if (Math.min(lineRect.bottom, bounds.bottom) - Math.max(lineRect.top, bounds.top) < 5) return;
  }

  endUserScroll();
  if (element === lastLine) return;
  deferredLyricsScroll.cancel();
  lastLine = element;
  const scroll = () => ScrollTo(container, element, false, GetScrollType(), index);
  if (lines[index - 1]?.DotLine) deferredLyricsScroll.schedule(scroll, 240);
  else scroll();
}

// Function to queue a force scroll for the next frame
export function QueueForceScroll() {
  forceScrollQueued = true;
}

export function QueueSmoothForceScroll() {
  smoothForceScrollQueued = true;
}

export function ResetLastLine() {
  deferredLyricsScroll.cancel();
  lastLine = null;
  endUserScroll();
  lastUserScrollTime = 0;
  lastPosition = null;
  forceScrollQueued = false;
  smoothForceScrollQueued = false;
}

export function CleanupScrollEvents() {
  ResetLastLine();
  scrollEventBindings.dispose();
  lyricsContentObserver.disconnect();
}
