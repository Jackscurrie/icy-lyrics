import React, { forwardRef, useEffect, useImperativeHandle, useMemo, useState } from "react";
import { toast } from "sonner";
import { searchSpotifyTracks, type CreatorTrack } from "./data.ts";
import { CreatorSearchController, creatorSearchKeyResult } from "./searchController.ts";

export interface CreatorSongPickerHandle {
  reset: (value?: string) => void;
}

interface CreatorSongPickerProps {
  searchInputRef: React.RefObject<HTMLInputElement | null>;
  chooseTrack: (track: CreatorTrack) => void;
  chooseCurrentTrack: () => void;
  setActionStatus: (message: string) => void;
  children: React.ReactNode;
}

// Search and highlight changes stay local so typing and hovering don't
// reconcile hundreds of lyric inputs or rebuild a live preview.
export const CreatorSongPicker = forwardRef<CreatorSongPickerHandle, CreatorSongPickerProps>(
  function CreatorSongPicker({ searchInputRef, chooseTrack, chooseCurrentTrack, setActionStatus, children }, ref) {
    const [searchQuery, setSearchQuery] = useState("");
    const [searchResults, setSearchResults] = useState<CreatorTrack[]>([]);
    const [activeSearchIndex, setActiveSearchIndex] = useState(-1);
    const [searching, setSearching] = useState(false);
    const searchController = useMemo(() => new CreatorSearchController(searchSpotifyTracks), []);

    useEffect(() => () => searchController.cancel(), [searchController]);
    useImperativeHandle(ref, () => ({
      reset(value = "") {
        searchController.cancel();
        setSearchQuery(value);
        setSearchResults([]);
        setActiveSearchIndex(-1);
      },
    }), [searchController]);

    const runSearch = (value: string, immediate = false) => {
      const callbacks = {
        onPending: setSearching,
        onResults: (results: CreatorTrack[]) => {
          setSearchResults(results);
          setActiveSearchIndex(results.length ? 0 : -1);
          if (immediate) setActionStatus(results.length
            ? `${results.length} Spotify result${results.length === 1 ? "" : "s"} found.`
            : "No matching Spotify tracks found."
          );
        },
        onError: (error: Error) => {
          setActionStatus(error.message);
          toast.error(error.message);
        },
      };
      if (immediate) searchController.searchNow(value, callbacks);
      else searchController.update(value, callbacks);
    };

    const onSearchKeyDown = (event: React.KeyboardEvent<HTMLInputElement>) => {
      if (event.nativeEvent.isComposing) return;
      const result = creatorSearchKeyResult(event.key, activeSearchIndex, searchResults.length);
      const handled =
        event.key === "Escape" ||
        (searchResults.length > 0 && ["ArrowDown", "ArrowUp", "Home", "End"].includes(event.key)) ||
        result.selectIndex !== null;
      if (handled) {
        event.preventDefault();
        event.stopPropagation();
      }
      setActiveSearchIndex(result.activeIndex);
      if (result.activeIndex >= 0 && result.activeIndex !== activeSearchIndex) {
        document.getElementById(`il-creator-search-result-${result.activeIndex}`)
          ?.scrollIntoView({ block: "nearest" });
      }
      if (result.dismiss) {
        searchController.cancel();
        setSearchResults([]);
        setActiveSearchIndex(-1);
      }
      if (result.selectIndex !== null) {
        const track = searchResults[result.selectIndex];
        if (track) void chooseTrack(track);
      }
    };

    return (
      <section className="il-creator-song-picker" aria-label="Choose a song">
        <form
          role="search"
          onSubmit={(event) => {
            event.preventDefault();
            runSearch(searchQuery, true);
          }}
        >
          <span className="il-creator-search-icon" aria-hidden="true">
            <svg viewBox="0 0 24 24">
              <circle cx="11" cy="11" r="6.5" />
              <path d="m16 16 4 4" />
            </svg>
          </span>
          <input
            ref={searchInputRef}
            role="combobox"
            aria-autocomplete="list"
            aria-expanded={searchResults.length > 0}
            aria-controls="il-creator-search-results"
            aria-activedescendant={
              activeSearchIndex >= 0 ? `il-creator-search-result-${activeSearchIndex}` : undefined
            }
            value={searchQuery}
            onChange={(event) => {
              const value = event.currentTarget.value;
              setSearchQuery(value);
              setSearchResults([]);
              setActiveSearchIndex(-1);
              runSearch(value);
            }}
            onKeyDown={onSearchKeyDown}
            placeholder="Search Spotify or paste a track URI"
            aria-label="Search Spotify for a song"
          />
          <button type="submit" disabled={searchQuery.trim().length < 2}>
            {searching ? "Searching…" : "Search"}
          </button>
          <button type="button" onClick={chooseCurrentTrack}>
            Use current song
          </button>
        </form>

        {children}

        {searchResults.length > 0 && (
          <div
            id="il-creator-search-results"
            className="il-creator-search-results"
            role="listbox"
            aria-label="Spotify track results"
          >
            {searchResults.map((track, index) => (
              <button
                id={`il-creator-search-result-${index}`}
                type="button"
                role="option"
                aria-selected={index === activeSearchIndex}
                className={index === activeSearchIndex ? "is-active" : ""}
                key={track.uri}
                onMouseEnter={() => setActiveSearchIndex(index)}
                onClick={() => void chooseTrack(track)}
              >
                {track.coverUrl ? (
                  <img src={track.coverUrl} decoding="async" alt="" />
                ) : (
                  <span className="il-creator-cover-placeholder" aria-hidden="true" />
                )}
                <span>
                  <strong>{track.name}</strong>
                  <small>
                    {track.artists.join(", ")} · {track.album}
                  </small>
                </span>
              </button>
            ))}
          </div>
        )}
      </section>
    );
  }
);
