import type { CreatorTrack } from "./data.ts";

export type CreatorTrackSearch = (query: string, signal?: AbortSignal) => Promise<CreatorTrack[]>;

export interface CreatorSearchCallbacks {
  onPending: (pending: boolean) => void;
  onResults: (results: CreatorTrack[]) => void;
  onError: (error: Error) => void;
}

export interface CreatorSearchControllerOptions {
  debounceMs?: number;
  minimumLength?: number;
  setTimer?: (callback: () => void, delayMs: number) => ReturnType<typeof setTimeout>;
  clearTimer?: (timer: ReturnType<typeof setTimeout>) => void;
}

// The controller lives only as long as the Creator. Reusing recent results
// makes corrections/backspacing instant without persisting search history.
const SEARCH_RESULT_LIFETIME_MS = 60_000;
const MAX_SEARCH_RESULTS = 24;

/** A debounced, abortable, last-query-wins Spotify search controller. */
export class CreatorSearchController {
  private readonly debounceMs: number;
  private readonly minimumLength: number;
  private readonly setTimer: NonNullable<CreatorSearchControllerOptions["setTimer"]>;
  private readonly clearTimer: NonNullable<CreatorSearchControllerOptions["clearTimer"]>;
  private generation = 0;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private request: AbortController | null = null;
  private activeQuery = "";
  private readonly recent = new Map<string, { results: CreatorTrack[]; expires: number }>();
  private clearPending: (() => void) | null = null;

  constructor(
    private readonly search: CreatorTrackSearch,
    options: CreatorSearchControllerOptions = {}
  ) {
    this.debounceMs = options.debounceMs ?? 170;
    this.minimumLength = options.minimumLength ?? 2;
    this.setTimer = options.setTimer ?? ((callback, delayMs) => setTimeout(callback, delayMs));
    this.clearTimer = options.clearTimer ?? ((timer) => clearTimeout(timer));
  }

  update(query: string, callbacks: CreatorSearchCallbacks): void {
    this.schedule(query, callbacks, this.debounceMs);
  }

  searchNow(query: string, callbacks: CreatorSearchCallbacks): void {
    this.schedule(query, callbacks, 0);
  }

  cancel(): void {
    this.generation += 1;
    if (this.timer !== null) this.clearTimer(this.timer);
    this.timer = null;
    this.request?.abort();
    this.request = null;
    this.activeQuery = "";
    this.clearPending?.();
    this.clearPending = null;
  }

  private schedule(query: string, callbacks: CreatorSearchCallbacks, delayMs: number): void {
    const normalized = query.trim();
    // Submitting an in-progress live search must not issue a second GraphQL request.
    if (this.request && normalized === this.activeQuery) return;
    this.cancel();
    const generation = this.generation;
    if (normalized.length < this.minimumLength) {
      callbacks.onPending(false);
      callbacks.onResults([]);
      return;
    }

    const cached = this.recent.get(normalized);
    if (cached && cached.expires > Date.now()) {
      callbacks.onPending(false);
      callbacks.onResults(cached.results);
      return;
    }

    callbacks.onPending(true);
    this.clearPending = () => callbacks.onPending(false);
    if (delayMs === 0) {
      void this.run(normalized, generation, callbacks);
      return;
    }
    this.timer = this.setTimer(() => {
      this.timer = null;
      void this.run(normalized, generation, callbacks);
    }, delayMs);
  }

  private async run(
    query: string,
    generation: number,
    callbacks: CreatorSearchCallbacks
  ): Promise<void> {
    const request = new AbortController();
    this.request = request;
    this.activeQuery = query;
    try {
      const results = await this.search(query, request.signal);
      if (request.signal.aborted || generation !== this.generation) return;
      if (results.length) {
        this.recent.delete(query);
        this.recent.set(query, { results, expires: Date.now() + SEARCH_RESULT_LIFETIME_MS });
        if (this.recent.size > MAX_SEARCH_RESULTS) this.recent.delete(this.recent.keys().next().value!);
      }
      callbacks.onResults(results);
    } catch (error) {
      if (request.signal.aborted || generation !== this.generation) return;
      if ((error as Error)?.name !== "AbortError") {
        callbacks.onError(error instanceof Error ? error : new Error("Spotify search failed."));
      }
    } finally {
      if (!request.signal.aborted && generation === this.generation) {
        this.request = null;
        this.activeQuery = "";
        this.clearPending = null;
        callbacks.onPending(false);
      }
    }
  }
}

export interface CreatorSearchKeyResult {
  activeIndex: number;
  selectIndex: number | null;
  dismiss: boolean;
}

export function creatorSearchKeyResult(
  key: string,
  activeIndex: number,
  resultCount: number
): CreatorSearchKeyResult {
  if (resultCount <= 0) return { activeIndex: -1, selectIndex: null, dismiss: key === "Escape" };
  if (key === "ArrowDown") {
    return {
      activeIndex: (activeIndex + 1 + resultCount) % resultCount,
      selectIndex: null,
      dismiss: false,
    };
  }
  if (key === "ArrowUp") {
    return {
      activeIndex: activeIndex <= 0 ? resultCount - 1 : activeIndex - 1,
      selectIndex: null,
      dismiss: false,
    };
  }
  if (key === "Home") return { activeIndex: 0, selectIndex: null, dismiss: false };
  if (key === "End") {
    return { activeIndex: resultCount - 1, selectIndex: null, dismiss: false };
  }
  if (key === "Enter" && activeIndex >= 0 && activeIndex < resultCount) {
    return { activeIndex, selectIndex: activeIndex, dismiss: false };
  }
  return { activeIndex, selectIndex: null, dismiss: key === "Escape" };
}
