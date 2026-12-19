// deno-lint-ignore-file no-explicit-any

import { $currentLyricsData, $currentLyricsType } from "../../stores.ts";
import { ClearScrollSimplebar } from "../../Scrolling/Simplebar/ScrollSimplebar.ts";
import { setBlurringLastLine } from "../Animator/Lyrics/LyricsAnimator.ts";
import { DestroyAllLyricsContainers } from "../Applyer/CreateLyricsContainer.ts";
import { EmitApply, EmitNotApplyed } from "../Applyer/OnApply.ts";
import { ApplyStaticLyrics, type StaticLyricsData } from "../Applyer/Static.ts";
import { ApplyLineLyrics } from "../Applyer/Synced/Line.ts";
import { ApplySyllableLyrics } from "../Applyer/Synced/Syllable.ts";
import { ClearLyricsPageContainer, ShowQueueLoader } from "../fetchLyrics.ts";
import { ClearLyricsContentArrays, isRomanized } from "../lyrics.ts";
import { PageContainer } from "../../../components/Pages/PageView.ts";
import { IsCompactMode } from "../../../components/Utils/CompactMode.ts";
import Fullscreen from "../../../components/Utils/Fullscreen.ts";
import { SpotifyPlayer } from "../../../components/Global/SpotifyPlayer.ts";

/**
 * Union type for all lyrics data types
 */
export type LyricsData = {
  Type: "Syllable" | "Line" | "Static" | string;
  [key: string]: any;
};


const renderedOn = new WeakMap<HTMLElement, { result: object; romanized: boolean }>();
let currentAbortController: AbortController | null = null;

export const cleanupApplyLyricsAbortController = () => {
  if (currentAbortController) {
    currentAbortController.abort();
    currentAbortController = null
  }
}

/**
 * Apply lyrics based on their type
 * @param lyrics - The lyrics data to apply
 */
export default async function ApplyLyrics(lyricsContent: [object | string, number] | null): Promise<void> {
  if (!PageContainer || !lyricsContent) return;
  const [descriptor] = lyricsContent;
  // Coalesced callers can await the same lookup during a page handoff.
  // A result is owned by the page it was rendered on, not by the track alone.
  const previous = renderedOn.get(PageContainer);
  if (previous?.result === lyricsContent && previous.romanized === isRomanized) return;
  setBlurringLastLine(null);
  cleanupApplyLyricsAbortController();

  // Each lyric renderer already performs a full teardown. Only notices
  // need one here, since they don't pass through a renderer.
  if (typeof descriptor === "string") {
    renderedOn.delete(PageContainer);
    $currentLyricsType.set("None");
    EmitNotApplyed();
    DestroyAllLyricsContainers();
    ClearLyricsContentArrays();
    ClearScrollSimplebar();
    ClearLyricsPageContainer();
  }

  let noticeContent: string | null = null;

  switch (descriptor) {
    case "lyrics-queued": {
      // HTTP 503: the lyrics server has queued our request. Keep the loader and
      // queue message visible (LyricsQueueRetry drives the backoff retry loop)
      // and render nothing else — the loop re-applies once it resolves.
      ShowQueueLoader();
      return;
    }
    case "lyrics-not-found": {
      noticeContent = `We don't have any lyrics for this song`
      break;
    }
    case "dj": {
      noticeContent = `Viewing lyrics, while using the DJ, is not supported`
      break;
    }
    case "unknown-track": {
      noticeContent = `We could not access the info for this song`
      break;
    }
    case "unknown-error": {
      noticeContent = `An unknown error happened`
      break;
    }
    case "offline": {
      noticeContent = `Please go online to enjoy your lyrics experience!`
      break;
    }
    case "status-not-200": {
      noticeContent = `A server error occurred`
      break;
    }
    case "icy-update-required": {
      noticeContent = `Icy Lyrics needs an update`
      break;
    }
    case "video-track": {
      noticeContent = `We currently don't have support for video lyrics`
      break;
    }
    case "episode-track": {
      noticeContent = `We currently don't have support for podcast episode lyrics`
      break;
    }
    case "mixed-track": {
      noticeContent = `We currently don't have support for video podcast episode lyrics`
      break;
    }
    case "local-track": {
      noticeContent = `Lyrics aren't available for local files`
      break;
    }
    default:
      break;
  }

  if (noticeContent) {
    if (descriptor === "lyrics-not-found") {
      const uri = SpotifyPlayer.GetUri() ?? "";
      $currentLyricsData.set(`NO_LYRICS:${uri}`);
    } else {
      $currentLyricsData.set("");
    }

    const lyricsContainer = PageContainer.querySelector<HTMLElement>(
      ".LyricsContainer .LyricsContent"
    );

    if (!lyricsContainer) return;

    if (!currentAbortController || currentAbortController.signal.aborted) {
      currentAbortController = new AbortController();
    }

    const currentNoticeElement = document.createElement("div");
    currentNoticeElement.classList.add("LyricsNotice");
    lyricsContainer.appendChild(currentNoticeElement);

    if (!IsCompactMode() && (Fullscreen.IsOpen || Fullscreen.CinemaViewOpen) && (descriptor === "lyrics-not-found" || descriptor === "local-track")) {
      PageContainer?.querySelector<HTMLElement>(".ContentBox .LyricsContainer")?.classList.add("Hidden");
      PageContainer?.querySelector<HTMLElement>(".ContentBox")?.classList.add("LyricsHidden");
    }

    const descriptorElement = document.createElement("p");
    descriptorElement.className = "notice-descriptor";
    descriptorElement.textContent = noticeContent.trim();
    currentNoticeElement.appendChild(descriptorElement);

    EmitApply("None", null)
    return;
  }

  const lyrics = descriptor as LyricsData;

  const romanize = isRomanized;

  if (lyrics.Type === "Syllable") {
    // ApplyLyrics is also used by local TTML uploads and Lyric Creator's live
    // renderer, both of which intentionally bypass fetchLyrics. Keep the
    // animator's source-of-truth in sync here as well; otherwise it may keep
    // animating the previous song's lyric type and every newly-created word
    // remains text-fill transparent until another network fetch occurs.
    $currentLyricsType.set("Syllable");
    ApplySyllableLyrics(lyrics as any, romanize);
  } else if (lyrics.Type === "Line") {
    $currentLyricsType.set("Line");
    ApplyLineLyrics(lyrics as any, romanize);
  } else if (lyrics.Type === "Static") {
    $currentLyricsType.set("Static");
    // Type assertion to StaticLyricsData since we've verified the Type is "Static"
    ApplyStaticLyrics(lyrics as StaticLyricsData, romanize);
  }
  renderedOn.set(PageContainer, { result: lyricsContent, romanized: romanize });
}
