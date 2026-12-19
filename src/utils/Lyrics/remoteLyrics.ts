import Platform from "../../components/Global/Platform.ts";
import { lookupIcyLyricsDatabase } from "../API/IcyLyricsDatabase.ts";
import { Query } from "../API/Query.ts";
import { SharedLookup } from "../SharedLookup.ts";
import { lyricsFromIcyDatabaseLookup } from "./IcyLyricsDatabase.ts";
import { decodeLyricsPayload } from "./payload.ts";
import { ProcessLyrics } from "./ProcessLyrics.ts";
import { isSpicyUpdateSentinel } from "./updateSentinel.ts";

// Selecting a song in Creator also starts Spotify playback. Share the actual
// provider work, including TTML conversion and romanization, between both
// callers without sharing their UI, cancellation, or source preferences.
export async function requestIcyLyrics(uri: string, signal?: AbortSignal) {
  const lookup = await lookupIcyLyricsDatabase(uri, { signal });
  signal?.throwIfAborted();
  const lyrics = await lyricsFromIcyDatabaseLookup(lookup, uri, { signal });
  signal?.throwIfAborted();
  return { lookup, lyrics };
}

export async function requestRemoteLyrics(
  uri: string,
  signal?: AbortSignal,
  variables: { id: string; auth: string; source?: string } = {
    id: uri.split(":")[2],
    auth: "SpicyLyrics-WebAuth",
  }
) {
  const accessToken = await Platform.GetSpotifyAccessToken();
  signal?.throwIfAborted();
  const result = await Query(
    [{ operation: "lyrics", variables }],
    { "SpicyLyrics-WebAuth": `Bearer ${accessToken}` },
    { signal }
  );
  signal?.throwIfAborted();
  const query = result.get("0");
  const status = query?.httpStatus;
  if (!query || status !== 200) return { status, lyrics: null };
  const lyrics = await decodeLyricsPayload(query.data, { signal });
  signal?.throwIfAborted();
  if (!lyrics) return { status, lyrics: null };
  if (isSpicyUpdateSentinel(lyrics)) return { status: 426, lyrics: null };
  await ProcessLyrics(lyrics, signal);
  signal?.throwIfAborted();
  lyrics.uri = uri;
  return { status, lyrics };
}

export const automaticIcyLyrics = new SharedLookup(requestIcyLyrics);
export const automaticRemoteLyrics = new SharedLookup(requestRemoteLyrics);
