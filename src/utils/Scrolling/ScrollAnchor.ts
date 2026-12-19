interface ScrollRow {
  StartTime: number;
  EndTime: number;
  DotLine?: boolean;
  BGLine?: boolean;
}

interface ScrollAnchor {
  start: number;
  end: number;
  length: number;
  index: number;
  vocalIndex: number;
  atEnd: boolean;
}

// In a duet the highest active row can stay anchored through one more lead,
// including its backing vocals. Beyond that, follow the newest distant lead.
function chooseLead(lines: readonly ScrollRow[], first: number, last: number): number {
  if (first < 0) return -1;
  const adjacent = last - first <= 1;
  while (first > 0 && lines[first].BGLine) first--;
  if (adjacent) return first;
  let groupEnd = lines[first].EndTime;
  let index = first + 1;
  for (; index < lines.length && lines[index].BGLine; index++) {
    groupEnd = Math.max(groupEnd, lines[index].EndTime);
  }
  // Skip the following lead and its background group.
  index++;
  while (index < lines.length && lines[index].BGLine) index++;
  if (!lines[index] || groupEnd <= lines[index].StartTime) return first;
  while (last > 0 && lines[last].BGLine) last--;
  return last;
}

// Each application (including a creator preview edit) constructs a fresh array
// of timed rows. Vocals can overlap or precede their lead, so binary-searching
// an assumed order would lose rows. Instead, cache the interval between the
// nearest start/end boundaries in *either* direction. Seeks need one scan.
const anchors = new WeakMap<readonly ScrollRow[], ScrollAnchor>();

export function getScrollAnchor(lines: readonly ScrollRow[], position: number): ScrollAnchor {
  const cached = anchors.get(lines);
  if (cached && cached.length === lines.length && position >= cached.start && position < cached.end) {
    return cached;
  }

  let start = -Infinity;
  let end = Infinity;
  let first = -1;
  let last = -1;
  let firstVocal = -1;
  let lastVocal = -1;
  let sung = 0;
  for (let i = 0; i < lines.length; i++) {
    const { StartTime: a, EndTime: b, DotLine } = lines[i];
    if (!Number.isFinite(a) || !Number.isFinite(b)) continue;
    if (a <= position) start = Math.max(start, a);
    else end = Math.min(end, a);
    if (b <= position) start = Math.max(start, b);
    else end = Math.min(end, b);
    if (position < a) continue;
    if (position >= b) {
      sung++;
      continue;
    }
    if (first < 0) first = i;
    last = i;
    if (DotLine) continue;
    if (firstVocal < 0) firstVocal = i;
    lastVocal = i;
  }
  const index = chooseLead(lines, first, last);
  const result = {
    start, end, length: lines.length, index,
    vocalIndex: first === firstVocal && last === lastVocal
      ? index
      : chooseLead(lines, firstVocal, lastVocal),
    atEnd: sung === lines.length,
  };
  if (Number.isFinite(position)) anchors.set(lines, result);
  return result;
}
