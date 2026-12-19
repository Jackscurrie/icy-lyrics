import {
  $currentLyricsType,
  $fullscreenRevealMode,
  $simpleLyricsMode,
} from "../../../../utils/stores.ts";
import { LyricsObject, type LyricsLine, type LyricsSyllable } from "../../lyrics.ts";
import { lyricsVirtualizer } from "../../LyricsVirtualizer.ts";
import { getLyricsAnimationPosition } from "../Shared.ts";
import { timedElementProgress, timedElementStatus } from "../../../FullscreenPresentation.ts";
import { setFrameClass, setFrameStyle } from "../../../DOM/FrameWrites.ts";

function syncRevealTiming(
  element: HTMLElement,
  currentTime: number,
  startTime: number,
  endTime: number
) {
  if (!element || !Number.isFinite(startTime) || !Number.isFinite(endTime)) return;
  const status = timedElementStatus(currentTime, startTime, endTime);
  const statusClass = `Reveal${status}`;
  if (status !== "Active" && element.classList.contains(statusClass)) return;

  setFrameClass(element, "RevealTimed", true);
  if (!element.classList.contains(statusClass)) {
    setFrameClass(element, "RevealNotSung", status === "NotSung");
    setFrameClass(element, "RevealActive", status === "Active");
    setFrameClass(element, "RevealSung", status === "Sung");
  }

  const progress = timedElementProgress(currentTime, startTime, endTime);
  setFrameStyle(element, "--reveal-progress", progress.toFixed(4));
  setFrameStyle(element, "--reveal-gradient-position", `${(-20 + 120 * progress).toFixed(3)}%`);
}

// Presentation updates transfer ownership before this pass. A freshly mounted
// row is therefore classified on its very first frame, including backwards
// seeks. Offstage rows and individual letters never carry a visible mask.
export function syncPresentedRevealTiming(lines: readonly (LyricsLine | LyricsSyllable)[], position: number) {
  if (!$fullscreenRevealMode.get()) return;
  for (const index of lyricsVirtualizer.getPresentationIndices()) {
    const line = lines[index];
    if (!line) continue;
    const words = line.Syllables?.Lead;
    if (words?.length) {
      for (const word of words) {
        syncRevealTiming(word.HTMLElement, position, word.StartTime, word.EndTime);
      }
    } else {
      syncRevealTiming(line.HTMLElement, position, line.StartTime, line.EndTime);
    }
  }
}

export function TimeSetter(position: number): void {
  if (!$fullscreenRevealMode.get()) return;
  const type = $currentLyricsType.get();
  if (type !== "Syllable" && type !== "Line") return;
  syncPresentedRevealTiming(
    LyricsObject.Types[type].Lines,
    getLyricsAnimationPosition(position, $simpleLyricsMode.get())
  );
}
