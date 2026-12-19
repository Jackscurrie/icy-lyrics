import {
  $currentLyricsType,
  $lyricsContainerExists,
  $lyricsViewportVisible,
  $minimalLyricsMode,
  $simpleLyricsMode,
} from "../stores.ts";
import { $romanization } from "../uiState.ts";
import Global from "../../components/Global/Global.ts";
import { SpotifyPlayer } from "../../components/Global/SpotifyPlayer.ts";
import { Lyrics } from "./Animator/Main.ts";
import { PageContainer } from "../../components/Pages/PageView.ts";
import { Maid } from "../../modules/Maid.ts";
import { getLyricsAnimationPosition } from "./Animator/Shared.ts";
import { createLyricsClock, type LyricsClockReading } from "./clock.ts";

export type { LyricsClockReading } from "./clock.ts";

export const getLyricsBetweenShow = () => ($minimalLyricsMode.get() ? 5 : 3);

export const SimpleLyricsMode_LetterEffectsStrengthConfig = {
  LongerThan: 1500,
  Longer: {
    Glow: 0.4,
    YOffset: 0.45,
    Scale: 1.103,
  },
  Shorter: {
    Glow: 0.285,
    YOffset: 0.1,
    Scale: 1.09,
  },
};

// Define types for lyrics objects
// Define the AnimatorStore interface for syllables
export interface SyllableAnimatorStore {
  Scale: any;
  YOffset: any;
  Glow: any;
  Opacity?: any;
  [key: string]: any;
}

// Define the AnimatorStore interface for letters
export interface LetterAnimatorStore {
  Scale: any;
  YOffset: any;
  Glow: any;
  [key: string]: any;
}

// Define the AnimatorStore interface for lines
export interface LineAnimatorStore {
  Glow: any;
  [key: string]: any;
}

// Define the Lead item interface for syllables
export interface SyllableLead {
  HTMLElement: HTMLElement;
  StartTime: number;
  EndTime: number;
  TotalTime: number;
  LetterGroup?: boolean;
  Letters?: Array<{
    HTMLElement: HTMLElement;
    StartTime: number;
    EndTime: number;
    AnimatorStore?: LetterAnimatorStore;
    SLMAnimated?: boolean;
    PreSLMAnimated?: boolean;
  }>;
  BGWord?: boolean;
  Dot?: boolean;
  AnimatorStore?: SyllableAnimatorStore;
  SLMAnimated?: boolean;
  PreSLMAnimated?: boolean;
}

export interface LyricsSyllable {
  HTMLElement: HTMLElement;
  StartTime: number;
  EndTime: number;
  TotalTime?: number;
  Syllables?: {
    Lead: SyllableLead[];
  };
  DotLine?: boolean;
  BGLine?: boolean;
  AnimatorStore?: LineAnimatorStore;
  SLMAnimated?: boolean;
  PreSLMAnimated?: boolean;
}

export interface LyricsLine {
  HTMLElement: HTMLElement;
  StartTime: number;
  EndTime: number;
  TotalTime?: number;
  DotLine?: boolean;
  Syllables?: {
    Lead: SyllableLead[];
  };
  AnimatorStore?: LineAnimatorStore;
}

export interface LyricsStatic {
  HTMLElement: HTMLElement;
}

export type LyricsType = "Syllable" | "Line" | "Static";

export const LyricsObject = {
  Types: {
    Syllable: {
      Lines: [] as LyricsSyllable[],
    },
    Line: {
      Lines: [] as LyricsLine[],
    },
    Static: {
      Lines: [] as LyricsStatic[],
    },
  },
};

export let CurrentLineLyricsObject = LyricsObject.Types.Syllable.Lines.length - 1;
export let LINE_SYNCED_CurrentLineLyricsObject = LyricsObject.Types.Line.Lines.length - 1;

export function SetWordArrayInAllLines() {
  LyricsObject.Types.Syllable.Lines.forEach((_, i) => {
    LyricsObject.Types.Syllable.Lines[i].Syllables = {
      Lead: [],
    };
  });
}

export function SetWordArrayInCurentLine() {
  CurrentLineLyricsObject = LyricsObject.Types.Syllable.Lines.length - 1;

  if (CurrentLineLyricsObject >= 0) {
    LyricsObject.Types.Syllable.Lines[CurrentLineLyricsObject].Syllables = {
      Lead: [],
    };
  }
}

export function SetWordArrayInCurentLine_LINE_SYNCED() {
  LINE_SYNCED_CurrentLineLyricsObject = LyricsObject.Types.Line.Lines.length - 1;

  if (LINE_SYNCED_CurrentLineLyricsObject >= 0) {
    LyricsObject.Types.Line.Lines[LINE_SYNCED_CurrentLineLyricsObject].Syllables = {
      Lead: [],
    };
  }
}

export function ClearLyricsContentArrays() {
  LyricsObject.Types.Syllable.Lines = [];
  LyricsObject.Types.Line.Lines = [];
  LyricsObject.Types.Static.Lines = [];
}

const lyricsClock = createLyricsClock({
  positionMs: () => SpotifyPlayer.GetPosition(),
  rawPositionMs: () => SpotifyPlayer.GetRawPosition(),
  isPlaying: () => SpotifyPlayer.IsPlaying,
});

/** Animation, frame events, and list scrolling must follow the same clock. */
export const readLyricsClock = () => lyricsClock.read();

/**
 * Temporarily replaces only the lyric animation clock. The returned release
 * function is ownership-bound, so an older preview cannot clear a newer one.
 */
export function acquireLyricsClockOverride(
  provider: () => LyricsClockReading | null
): () => void {
  return lyricsClock.acquire(provider);
}

// Drive scroll, presentation, and highlights from *one* playback sample.
// Transfer ownership before painting, so newly visible rows get their class
// and gradients on the same frame as the scroll/seek that revealed them.
let frame: number | null = null;

function drawLyricsFrame() {
  frame = null;
  if (!shouldAnimate()) return;
  // Schedule first so a transient renderer error cannot permanently kill the
  // clock. A synchronous page teardown will cancel the outstanding request.
  frame = requestAnimationFrame(drawLyricsFrame);
  const clock = readLyricsClock();
  const position = getLyricsAnimationPosition(clock.positionMs, $simpleLyricsMode.get());
  Global.Event.evoke("lyrics:frame", position, clock.rawPositionMs, clock);
  Lyrics.TimeSetter(clock.positionMs);
  Lyrics.Animate(clock.positionMs);
}

function shouldAnimate() {
  const type = $currentLyricsType.get();
  return $lyricsContainerExists.get() && $lyricsViewportVisible.get()
    && (type === "Line" || type === "Syllable");
}

function syncLyricsFrames() {
  if (shouldAnimate()) {
    if (frame === null) frame = requestAnimationFrame(drawLyricsFrame);
  } else if (frame !== null) {
    cancelAnimationFrame(frame);
    frame = null;
  }
}

$currentLyricsType.listen(syncLyricsFrames);
$lyricsViewportVisible.listen(syncLyricsFrames);
$lyricsContainerExists.subscribe(syncLyricsFrames);

// Define proper types for event listener variables
let LinesEvListenerMaid: Maid | null = null;
let LinesEvListenerExists: boolean = false;

// Define proper type for event parameter
function LinesEvListener(e: MouseEvent) {
  const target = e.target as HTMLElement;
  const type = $currentLyricsType.get();
  if (type !== "Line" && type !== "Syllable") return;
  const carrier = target.closest<HTMLElement>(".IcyLyricsLineCarrier");
  const index = Number(carrier?.dataset.lyricsCarrierIndex);
  const line = LyricsObject.Types[type].Lines[index];
  if (!line || !line.HTMLElement.contains(target)) return;
  const startTime = line.Syllables?.Lead?.[0]?.StartTime ?? line.StartTime;
  SpotifyPlayer.Seek(startTime);
  Global.Event.evoke("song:seek", startTime);
}

export function addLinesEvListener() {
  if (LinesEvListenerExists) return;
  const el = PageContainer?.querySelector<HTMLElement>(".LyricsContainer .LyricsContent");
  if (!el) return;
  LinesEvListenerExists = true;
  LinesEvListenerMaid = new Maid();
  el.addEventListener("click", LinesEvListener);
  LinesEvListenerMaid.Give(() => el.removeEventListener("click", LinesEvListener));
}

export function removeLinesEvListener() {
  LinesEvListenerExists = false;
  LinesEvListenerMaid?.Destroy();
  LinesEvListenerMaid = null;
}

export let isRomanized = $romanization.get();

export const setRomanizedStatus = (val: boolean) => {
  isRomanized = val;
  $romanization.set(val);
};

export const preHiddenDotLineMs = 500;
export const getInterludeTimePadding = () => (preHiddenDotLineMs + 50) * -1;
