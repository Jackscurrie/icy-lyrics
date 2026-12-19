import SimpleBar from "simplebar";
import { PageContainer } from "../../../components/Pages/PageView.ts";

// This bundled SimpleBar instance is exclusively mounted by the lyric
// renderer. Its declarative API would search every added and removed
// subtree in Spotify, including search results when no lyrics are open.
SimpleBar.removeObserver();

export let ScrollSimplebar: SimpleBar | null = null;

export function MountScrollSimplebar() {
  if (!PageContainer) {
    console.warn("Cannot mount ScrollSimplebar: PageContainer not found");
    return;
  }
  const LyricsContainer = PageContainer.querySelector<HTMLElement>(
    ".LyricsContainer .LyricsContent"
  );

  if (!LyricsContainer) {
    console.warn("Cannot mount ScrollSimplebar: LyricsContainer not found");
    return;
  }

  ScrollSimplebar = new SimpleBar(LyricsContainer, { autoHide: false });
  // The virtualizer sets the height of the vertical list explicitly. Keep
  // SimpleBar's size observer, but skip the horizontal-content observer
  // that queues a full layout pass on every row swap and focus handoff.
  if (ScrollSimplebar.resizeObserver) ScrollSimplebar.mutationObserver?.disconnect();
}

export function ClearScrollSimplebar() {
  ScrollSimplebar?.unMount();
  ScrollSimplebar = null;
}

export function RecalculateScrollSimplebar() {
  ScrollSimplebar?.recalculate();
}
