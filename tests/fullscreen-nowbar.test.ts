import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { UpdateNowBar } from "../src/components/Utils/NowBar.ts";

const view = vi.hoisted(() => ({
  cover: "",
  title: "",
  load: vi.fn(),
  query: vi.fn(),
  getArtists: vi.fn(),
}));
vi.mock("../src/utils/BlobURLMaker.ts", () => ({ default: view.load }));
vi.mock("../src/utils/Lyrics/Applyer/CreateLyricsContainer.ts", () => ({}));
vi.mock("../src/utils/Lyrics/SongProgressBar.ts", () => ({}));
vi.mock("../src/utils/Scrolling/ScrollToActiveLine.ts", () => ({}));
vi.mock("../src/utils/stores.ts", () => ({
  $showVolumeSlider: { listen: vi.fn() }, $timelineOutsideMediaContent: { subscribe: vi.fn() },
}));
vi.mock("../src/utils/experiments.ts", () => ({ onExperimentChange: vi.fn() }));
vi.mock("../src/utils/uiState.ts", () => ({ $isNowBarOpen: { get: () => true } }));
vi.mock("../src/components/Global/Global.ts", () => ({ default: { Event: { listen: vi.fn() } } }));
vi.mock("../src/components/Global/Session.ts", () => ({}));
vi.mock("../src/components/Global/SpotifyPlayer.ts", () => ({
  SpotifyPlayer: {
    GetCover: () => view.cover, GetName: () => view.title,
    GetContentType: () => "track", GetArtists: view.getArtists,
  },
}));
vi.mock("../src/components/Pages/PageView.ts", () => ({ PageContainer: { querySelector: view.query } }));
vi.mock("../src/components/Styling/Icons.ts", () => ({}));
vi.mock("../src/components/Utils/Fullscreen.ts", () => ({ default: { IsOpen: false } }));
vi.mock("../src/components/Utils/CompactMode.ts", () => ({}));

class FakeElement extends EventTarget {
  attributes = new Map<string, string>();
  getAttribute = (key: string) => this.attributes.get(key);
  setAttribute = (key: string, value: string) => this.attributes.set(key, value);
  classes = new Set<string>();
  classList = {
    add: (...keys: string[]) => keys.forEach((key) => this.classes.add(key)),
    remove: (...keys: string[]) => keys.forEach((key) => this.classes.delete(key)),
    contains: (key: string) => this.classes.has(key),
  };
  querySelector = vi.fn();
  style = { backgroundImage: "" };
  textContent = "";
  isConnected = true;
}

let from: FakeElement;
let to: FakeElement;
let name: FakeElement;
let metadata: FakeElement;
beforeEach(() => {
  vi.useFakeTimers();
  vi.stubGlobal("window", { setTimeout, clearTimeout });
  view.cover = "spotify:image:artA";
  view.title = "Song A";
  view.load.mockResolvedValue("blob:artA");
  from = new FakeElement();
  to = new FakeElement();
  name = new FakeElement();
  metadata = new FakeElement();
  metadata.querySelector.mockImplementation((selector) => selector.includes("SongName") ? name : null);
  const art = new FakeElement();
  art.querySelector.mockImplementation((selector) => selector.includes("FromImage") ? from : to);
  view.query.mockReturnValue({
    querySelector: (selector: string) => selector.endsWith(".Metadata") ? metadata : art,
  });
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

describe("NowBar cover and metadata ownership", () => {
  it("merges overlapping route/fullscreen requests and ignores a delayed B cover after A → B → A", async () => {
    UpdateNowBar();
    UpdateNowBar(true);
    expect(view.load).toHaveBeenCalledExactlyOnceWith("https://i.scdn.co/image/artA");
    await vi.advanceTimersByTimeAsync(1);
    expect(from.style.backgroundImage).toBe('url("blob:artA")');
    const request = Promise.withResolvers<string>();
    view.load.mockReturnValueOnce(request.promise);
    view.cover = "spotify:image:artB";
    view.title = "Song B";
    UpdateNowBar();
    view.cover = "spotify:image:artA";
    view.title = "Song A";
    UpdateNowBar();
    request.resolve("blob:artB");
    await vi.advanceTimersByTimeAsync(2500);
    expect(from.style.backgroundImage).toBe('url("blob:artA")');
    expect(to.classes.has("MB_hidden")).toBe(true);
    expect(name.textContent).toBe("Song A");
    expect(metadata.classes.has("tr_VisuallyHidden")).toBe(false);
    expect(view.getArtists).toHaveBeenCalledTimes(2);
  });

  it("settles the newest crossfade and uses a valid CDN URL if blob creation fails", async () => {
    UpdateNowBar();
    await vi.advanceTimersByTimeAsync(1);
    view.load.mockResolvedValueOnce("blob:artB");
    view.cover = "spotify:image:artB";
    UpdateNowBar();
    await vi.advanceTimersByTimeAsync(400);
    view.load.mockRejectedValueOnce(new Error("blob unavailable"));
    view.cover = "spotify:image:artC";
    view.title = "Song C";
    UpdateNowBar();
    await vi.advanceTimersByTimeAsync(800);
    expect(from.style.backgroundImage).toBe('url("blob:artA")');
    expect(to.style.backgroundImage).toBe('url("https://i.scdn.co/image/artC")');
    await vi.advanceTimersByTimeAsync(1500);
    expect(from.style.backgroundImage).toBe(to.style.backgroundImage);
    expect(to.classes.has("MB_hidden")).toBe(true);
    expect(name.textContent).toBe("Song C");
    expect(vi.getTimerCount()).toBe(0);
  });
});
