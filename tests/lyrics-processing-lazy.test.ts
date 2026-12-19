import { afterEach, describe, expect, it, vi } from "vitest";
import { ProcessLyrics } from "../src/utils/Lyrics/ProcessLyrics.ts";

const mocks = vi.hoisted(() => ({ retrieve: vi.fn() }));
vi.mock("../src/utils/ImportPackage.ts", () => ({ RetrievePackage: mocks.retrieve }));
vi.mock("../src/utils/Logger.ts", () => ({ default: class { warn() {} } }));

afterEach(() => {
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

describe("lazy language processing", () => {
  it("skips external dictionaries for Latin and already romanized lyrics", async () => {
    const japanese = { Type: "Static", Lines: [{ Text: "おはよう", RomanizedText: "ohayou" }] };
    await ProcessLyrics(japanese);
    expect(japanese.Lines[0]).toMatchObject({ TransliteratedText: "ohayou" });
    await ProcessLyrics({ Type: "Syllable", Content: [
      { Type: "Vocal", Lead: { Syllables: [{ Text: "hello" }] }, Background: [] },
    ] });
    expect(mocks.retrieve).not.toHaveBeenCalled();
  });

  it("does not process superseded requests", async () => {
    const controller = new AbortController();
    controller.abort();
    const lyrics = { Type: "Static", Lines: [{ Text: "おはよう" }] };
    await expect(ProcessLyrics(lyrics, controller.signal)).rejects.toMatchObject({ name: "AbortError" });
    expect(lyrics).not.toHaveProperty("Language");
    expect(mocks.retrieve).not.toHaveBeenCalled();
  });

  it("retries a failed Japanese import and initializes only one dictionary for concurrent work", async () => {
    const japanese = () => ({ Type: "Static", Lines: [{ Text: "あ" }] });
    const build = vi.fn((complete) => complete(null, {
      tokenize: () => [{ surface_form: "あ", reading: "ア", pos: "名詞" }],
    }));
    mocks.retrieve.mockRejectedValueOnce(new Error("offline")).mockResolvedValue({});
    vi.stubGlobal("window", { kuromoji: { builder: () => ({ build }) } });
    await expect(ProcessLyrics(japanese())).rejects.toThrow("offline");
    const songs = [japanese(), japanese()];
    await Promise.all(songs.map(song => ProcessLyrics(song)));
    expect(mocks.retrieve).toHaveBeenCalledTimes(2);
    expect(build).toHaveBeenCalledOnce();
    for (const song of songs) expect(song.Lines[0]).toMatchObject({ TransliteratedText: "a" });
  });
});
