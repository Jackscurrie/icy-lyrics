import { describe, expect, it } from "vitest";
import { getScrollAnchor } from "../src/utils/Scrolling/ScrollAnchor";

const row = (StartTime: number, EndTime: number, BGLine = false) => ({ StartTime, EndTime, BGLine });

describe("timestamp-based lyric scrolling", () => {
  it("resolves dots, gaps, end-of-song and both directions of a seek using exact boundaries", () => {
    const lines = [{ ...row(50, 100), DotLine: true }, row(100, 200), row(220, 300)];
    expect(getScrollAnchor(lines, 0)).toMatchObject({ index: -1, atEnd: false });
    expect(getScrollAnchor(lines, 50)).toMatchObject({ index: 0, vocalIndex: -1 });
    expect(getScrollAnchor(lines, 100)).toMatchObject({ index: 1, vocalIndex: 1 });
    expect(getScrollAnchor(lines, 300)).toMatchObject({ index: -1, atEnd: true });
    expect(getScrollAnchor(lines, 299)).toMatchObject({ index: 2, atEnd: false });
    expect(getScrollAnchor(lines, 200)).toMatchObject({ index: -1, atEnd: false });
    expect(getScrollAnchor(lines, 99).index).toBe(0);
  });

  it("anchors an early backing vocal to its lead and follows a distant overlapping group", () => {
    const lines = [row(200, 900), row(100, 800, true), row(300, 450), row(500, 650), row(600, 700, true)];
    expect(getScrollAnchor(lines, 125).index).toBe(0);
    expect(getScrollAnchor(lines, 375).index).toBe(2);
    expect(getScrollAnchor(lines, 625).index).toBe(3);
    expect(getScrollAnchor(lines, 675).index).toBe(3);
    expect(getScrollAnchor(lines, 720).index).toBe(0);
    // A shorter group that ends before the third lead stays anchored.
    const shorter = [row(200, 435), row(100, 495, true), ...lines.slice(2)];
    expect(getScrollAnchor(shorter, 375).index).toBe(0);
  });

  it("reuses the last interval without rereading the track and invalidates on a new lyric list", () => {
    let reads = 0;
    const lines = Array.from({ length: 800 }, (_, i) => ({
      get StartTime() { reads++; return i * 3000; },
      EndTime: (i + 1) * 3000,
    }));
    const start = 3000 * 532;
    const initial = getScrollAnchor(lines, start);
    const initialReads = reads;
    expect(initial.index).toBe(532);
    for (let i = 1; i <= 120; i++) expect(getScrollAnchor(lines, start + 16 * i)).toBe(initial);
    expect(reads).toBe(initialReads);
    expect(getScrollAnchor([...lines].reverse(), start).index).toBe(267);
    expect(getScrollAnchor(lines, start + 3000).index).toBe(533);
    expect(getScrollAnchor(lines, start - 1).index).toBe(531);
  });
});
