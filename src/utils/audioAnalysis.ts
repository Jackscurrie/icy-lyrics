import type { AudioAnalysisData } from "../components/DynamicBG/BackgroundAnimationController";
import { GetExpireStore } from "../modules/Store";
import { SharedLookup } from "./SharedLookup.ts";

interface CachedAudioAnalysis {
    analysis?: AudioAnalysisData;
    /** Persisted when Spotify has no analysis for this track (HTTP 404). */
    notFound?: boolean;
}

function getCosmosErrorStatus(error: unknown): number | undefined {
    if (!error || typeof error !== "object") {
        return undefined;
    }
    const e = error as { status?: unknown; code?: unknown };
    if (typeof e.status === "number") {
        return e.status;
    }
    if (typeof e.code === "number") {
        return e.code;
    }
    return undefined;
}

export const AudioAnalysisStore = GetExpireStore<CachedAudioAnalysis>("IcyLyrics_AudioAnalysis", 1, {
    Duration: 1,
    Unit: "Months"
});

function isAudioAnalysisData(data: unknown): data is AudioAnalysisData {
    if (!data || typeof data !== "object") {
        return false;
    }

    const parsed = data as Partial<AudioAnalysisData>;
    return !!parsed.track && Array.isArray(parsed.sections) && Array.isArray(parsed.beats);
}

/**
 * Gets and validates the Spotify audio analysis for a given track URI.
 * * @param uri The Spotify track URI (e.g., 'spotify:track:4uLU6hMCjMI75M1A2tKUQC')
 * @returns The parsed AudioAnalysisData, or null if the fetch fails
 */
export function getDynamicAudioAnalysis(uri: string, signal?: AbortSignal): Promise<AudioAnalysisData | null> {
    if (!uri || !/^spotify:track:[a-zA-Z0-9]+$/u.test(uri)) return Promise.resolve(null);
    return analysisRequests.run(uri, signal).catch((error) => {
        if (!signal?.aborted) console.warn("Audio analysis unavailable", error);
        return null;
    });
}

// NPV, fullscreen and Creator can request the same large payload concurrently.
const analysisRequests = new SharedLookup<AudioAnalysisData | null>(async (uri, signal) => {
    const trackId = uri.split(":")[2];
    const cached = await AudioAnalysisStore.GetItem(trackId).catch(() => undefined);
    if (signal.aborted) return null;
    if (cached?.notFound) {
        return null;
    }
    if (cached?.analysis && isAudioAnalysisData(cached.analysis)) {
        return cached.analysis;
    }

    const url = `https://spclient.wg.spotify.com/audio-attributes/v1/audio-analysis/${trackId}?format=json`;
    try {
        const data = await Spicetify.CosmosAsync.get(url) as unknown;
        // Cosmos does not accept AbortSignal. Drop obsolete responses before
        // serializing or caching them when all consumers have moved on.
        if (signal.aborted) return null;
        if (!isAudioAnalysisData(data)) {
            throw new Error("Payload is missing required audio analysis arrays (sections/beats).");
        }

        await AudioAnalysisStore.SetItem(trackId, {
            analysis: data,
        });

        return data;
    } catch (error: unknown) {
        if (signal.aborted) return null;
        const httpStatus = getCosmosErrorStatus(error);
        const message = error && typeof error === "object" && "message" in error
            ? String((error as { message?: unknown }).message)
            : undefined;

        if (httpStatus === 404) {
            console.error("Analysis not found (404)");
            await AudioAnalysisStore.SetItem(trackId, { notFound: true });
        } else if (httpStatus === 429) {
            console.error("Rate limited (429)");
        } else {
            console.error("Network or Validation Error:", message || error);
        }
        return null;
    }
});
