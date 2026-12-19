import fetchLyrics, { ShowQueueLoader } from "../../utils/Lyrics/fetchLyrics.ts";
import { LyricsQueueRetry } from "../../utils/Lyrics/LyricsQueueRetry.ts";
import { $forceCompactMode } from "../../utils/uiState.ts";
import "../../css/Loaders/DotLoader.css";
import { DestroyAllLyricsContainers } from "../../utils/Lyrics/Applyer/CreateLyricsContainer.ts";
import ApplyLyrics, {
  cleanupApplyLyricsAbortController,
} from "../../utils/Lyrics/Global/Applyer.ts";
import {
  addLinesEvListener,
  ClearLyricsContentArrays,
  isRomanized,
  removeLinesEvListener,
  setRomanizedStatus,
} from "../../utils/Lyrics/lyrics.ts";
import {
  CleanupScrollEvents,
  InitializeScrollEvents,
  ResetLastLine,
} from "../../utils/Scrolling/ScrollToActiveLine.ts";
import {
  ClearScrollSimplebar,
  ScrollSimplebar,
} from "../../utils/Scrolling/Simplebar/ScrollSimplebar.ts";
import ApplyDynamicBackground, { KawarpMap } from "../DynamicBG/dynamicBackground.ts";
import {
  $currentLyricsData,
  $lineHoverBackground,
  $lyricsContainerExists,
  $minimalLyricsMode,
  $showVolumeSlider,
  $simpleLyricsMode,
  $skipIcyFont,
  $ttmlMakerMode,
  $viewControlsPosition,
} from "../../utils/stores.ts";
import Global from "../Global/Global.ts";
import Session from "../Global/Session.ts";
import { SpotifyPlayer } from "../Global/SpotifyPlayer.ts";
import { Icons } from "../Styling/Icons.ts";
import {
  DisableCompactMode,
  EnableCompactMode,
  IsCompactMode,
} from "../Utils/CompactMode.ts";
import Fullscreen, {
  EnterIcyLyricsFullscreen,
  ExitFullscreenElement,
} from "../Utils/Fullscreen.ts";
import {
  NowBarObj,
  NowBar_SwapSides,
  Session_OpenNowBar,
  ToggleNowBar,
} from "../Utils/NowBar.ts";
import TransferElement from "../Utils/TransferElement.ts";
import { NPVCardOwnsPage, DeRenderNPVCard } from "../Utils/NPVLyrics.ts";
import { isCreatorPreviewActive } from "../ReactComponents/LyricCreator/previewOwnership.ts";
import { OpenLyricsDBPanel } from "../../utils/openLyricsDBPanel.tsx";
import { openSettingsPanel } from "../../utils/settings.ts";
import Logger from "../../utils/Logger.ts";
import { ApplyExperimentClasses, onExperimentChange } from "../../utils/experiments.ts";
import { FULLSCREEN_VIEW_TOOLBAR_HTML } from "../../utils/FullscreenViewNavigation.ts";
import { requireConnectedPageHost, resolveSpotifyPageHost } from "../../utils/SpotifyPageHost.ts";

const pageLogger = new Logger("Page View");
const controlsLogger = new Logger("View Controls");

interface TippyInstance {
  destroy: () => void;
  [key: string]: any;
}

export const Tooltips: {
  Close: TippyInstance | null;
  CompactModeToggle: TippyInstance | null;
  RomanizationToggle: TippyInstance | null;
  NowBarToggle: TippyInstance | null;
  FullscreenToggle: TippyInstance | null;
  CinemaView: TippyInstance | null;
  NowBarSideToggle: TippyInstance | null;
  LyricsManager: TippyInstance | null;
  Settings: TippyInstance | null;
} = {
  Close: null,
  CompactModeToggle: null,
  RomanizationToggle: null,
  NowBarToggle: null,
  FullscreenToggle: null,
  CinemaView: null,
  NowBarSideToggle: null,
  LyricsManager: null,
  Settings: null,
};

const PageView = {
  Open: OpenPage,
  Destroy: DestroyPage,
  AppendViewControls,
  IsOpened: false,
  IsTippyCapable: true,
};

export const GetPageRoot = () => resolveSpotifyPageHost();

let PageResizeListener: ResizeObserver | null = null;
export let PageContainer: HTMLElement | null = null;
export let IsCardMode = false;
let pendingPageDestroy: Promise<void> | null = null;

async function resolvePageLyrics(page: HTMLElement, uri: string, toggleRomanization = false) {
  const lyrics = await fetchLyrics(uri);
  // The same song can remount under another owner (card, route, creator).
  if (!lyrics || PageContainer !== page || SpotifyPlayer.GetUri() !== uri || isCreatorPreviewActive()) {
    return;
  }
  if (toggleRomanization) setRomanizedStatus(!isRomanized);
  await ApplyLyrics(lyrics);
  if (toggleRomanization && PageContainer === page) AppendViewControls();
}

async function OpenPage(
  AppendTo: HTMLElement | undefined = undefined,
  options?: { cardMode?: boolean; previewMode?: boolean } | boolean
) {
  if (pendingPageDestroy) {
    await pendingPageDestroy;
    return OpenPage(AppendTo, options);
  }

  const cardMode = options === true || (typeof options === "object" && options?.cardMode === true);
  const previewMode = typeof options === "object" && options?.previewMode === true;

  if (!cardMode && NPVCardOwnsPage()) {
    // The NPV card holds the global page; hand it over to the real requester.
    await DeRenderNPVCard();
    return OpenPage(AppendTo, options);
  }

  if (PageView.IsOpened) return;

  // A missing Spotify mount used to allocate a detached page and permanently
  // set IsOpened=true, leaving both the route and fullscreen controls blank.
  const pageHost = requireConnectedPageHost(AppendTo ?? GetPageRoot());

  IsCardMode = cardMode;
  const isPreviewMode = previewMode;
  /* if (!HoverMode) {
        PageView.IsTippyCapable = false;
    } */
  const elem = document.createElement("div");
  elem.id = "IcyLyricsPage";

  elem.classList.add("IcyRenderer");

  if (IsCardMode) {
    elem.classList.add("CardMode");
  }
  if (isPreviewMode) {
    elem.classList.add("IcyLyricCreatorPreview");
  }

  /* if (HoverMode) {
        elem.classList.add("TippyMode");
    } */
  //const extractedColors = ((await Spicetify.colorExtractor(SpotifyPlayer.GetUri() ?? "spotify:track:31CsSZ9KlQmEu0JvWSkM3j")) as any) ?? { VIBRANT_NON_ALARMING: "#999999" };
  //const vibrantNonAlarmingColor = extractedColors?.VIBRANT_NON_ALARMING ?? "#999999";
  elem.innerHTML = `
        <div class="ContentBox">
            <div class="NowBar">
                <div class="CenteredView">
                    <div class="Header">
                        <div class="MediaBox">
                            <div class="MediaContent"></div>
                            <div class="MediaImageContainer">
                              <div class="fi_FromImage ib_ImageBox"></div>
                              <div class="ti_ToImage ib_ImageBox"></div>
                            </div>
                        </div>
                        <div class="Metadata">
                            <div class="SongName">
                                <span></span>
                            </div>
                            <div class="Artists">
                                <span></span>
                            </div>
                        </div>
                    </div>
                </div>
            </div>
            <div class="LyricsContainer">
                <div class="loaderContainer">
                    <div id="DotLoader"></div>
                </div>
                <div class="LyricsContent ScrollbarScrollable"></div>
            </div>
            <div class="ViewControls"></div>
        </div>
        ${FULLSCREEN_VIEW_TOOLBAR_HTML}
    `;

  if ($viewControlsPosition.get() === "Top") {
    elem.classList.add("ViewControlsPosition_Top")
  } else if ($viewControlsPosition.get() === "Bottom") {
    elem.classList.add("ViewControlsPosition_Bottom")
  }

  /*
        <div class="SongMoreInfo">
            <div class="Content">
                <div class="SongMetadata">
                    <img src="" class="SongArtwork">
                    <div class="SongMetadataTextContent">
                        <p class="SongName">
                            <span></span>
                        </p>
                        <p class="ArtistsNames">
                            <span></span>
                        </p>
                    </div>
                </div>
                <div class="SongAnnotation">
                    <div class="BackgroundVisualizer">
                        <p class="Annotation">
                            <span></span>
                        </p>
                    </div>
                </div>
            </div>
        </div>
    */


  PageContainer = elem;

  if (!$skipIcyFont.get()) {
    elem.classList.add("UseIcyFont");
  }

  if ($simpleLyricsMode.get()) {
    elem.classList.add("SimpleLyricsMode");
  }

  if ($minimalLyricsMode.get()) {
    elem.classList.add("MinimalLyricsMode");
  }

  if (!$lineHoverBackground.get()) {
    elem.classList.add("NoLineHoverBackground");
  }

  // Gates the raised .PlaybackControls offsets that make room for
  // the volume band — without it, turning the setting off would leave a gap.
  if ($showVolumeSlider.get()) {
    elem.classList.add("ShowVolumeSlider");
  }

  ApplyExperimentClasses(elem);

  const contentBox = elem.querySelector<HTMLElement>(
    ".ContentBox"
  );
  // Card mode stays transparent — the NPV's own dynamic background shows through.
  if (contentBox && !IsCardMode && !isPreviewMode) {
    try {
      ApplyDynamicBackground(contentBox, "lpagebg");
    } catch (err) {
      pageLogger.error("Error applying dynamic background", err);
    }
  }

  pageHost.appendChild(elem);

  addLinesEvListener();

  if (!isPreviewMode) {
    const currentUri = Spicetify?.Player?.data?.item?.uri;
    if (currentUri) {
      // If a 503 retry loop is already running for this track, re-show the
      // queue loader right away so reopening the page / swapping views restores
      // the queued state with no flash of empty content.
      if (LyricsQueueRetry.IsRetryingFor(currentUri)) {
        ShowQueueLoader();
      }
      void resolvePageLyrics(elem, currentUri);
    }
  }

  if (!IsCardMode && !isPreviewMode) {
    // DisableCompactMode restores the saved side. Session_OpenNowBar renders
    // the controls once with that final state, including the side toggle.
    DisableCompactMode();
    Session_OpenNowBar();
  } else if (IsCompactMode()) {
    // A previous fullscreen open left the module flag set; the card page
    // never enables compact mode, and a stale flag makes ScrollToActiveLine
    // pin the active line to the top instead of centering it.
    DisableCompactMode();
  }

  PageResizeListener = new ResizeObserver(() => {
    if (PageContainer !== elem || !Fullscreen.IsOpen || !Fullscreen.CinemaViewOpen) return;
    const wasCompact = IsCompactMode();
    Compactify(elem);
    if (wasCompact !== IsCompactMode()) AppendViewControls();
  });

  PageResizeListener.observe(elem);

  if (AppendTo === undefined) {
    const legacyPage = document.querySelector<HTMLElement>(
      ".main-view-container .os-host"
    );
    if (legacyPage) {
      legacyPage.style.containerType = "inline-size";
    }
  }

  // UpdateSongMoreInfo()

  $lyricsContainerExists.set(true);
  PageView.IsOpened = true;

  PageContainer = elem;

  const contentType = SpotifyPlayer.GetContentType();
  if (contentType === "episode") {
    elem?.classList.add("episode-content-type");
  } else {
    elem?.classList.remove("episode-content-type");
  }

  Global.Event.evoke("page:open", { cardMode: IsCardMode });
}

/* Global.Event.listen("playback:songchange", () => {
    if (!PageView.IsOpened) return;
    UpdateSongMoreInfo();
}) */

export const isSizeReadyToBeCompacted = () =>
  window.matchMedia("(max-width: 70.812rem)").matches;

export function Compactify(Element: HTMLElement | undefined = undefined) {
  if (!Fullscreen.IsOpen) return;
  const elem = Element ?? PageContainer;
  if (!elem) return;
  if (isSizeReadyToBeCompacted()) {
    if (elem.classList.contains("CompactifyEnabledCompactMode") && IsCompactMode()) return;
    elem.classList.add("CompactifyEnabledCompactMode");
    EnableCompactMode();
  } else {
    if (!elem.classList.contains("CompactifyEnabledCompactMode")) return;
    elem.classList.remove("CompactifyEnabledCompactMode");
    if (elem.classList.contains("ForcedCompactMode")) return;
    DisableCompactMode();
  }
}

function DestroyPage(): Promise<void> {
  if (pendingPageDestroy) return pendingPageDestroy;
  if (!PageView.IsOpened) return Promise.resolve();
  pendingPageDestroy = destroyOwnedPage().finally(() => { pendingPageDestroy = null; });
  return pendingPageDestroy;
}

async function destroyOwnedPage() {
  if (!PageView.IsOpened) return;
  pageLogger.debug("Destroying page");

  cleanupApplyLyricsAbortController();

  if (Fullscreen.IsOpen || Fullscreen.IsClosing) await Fullscreen.Close();
  if (!PageContainer) return;

  KawarpMap.delete("lpagebg");
  ResetLastLine();
  CleanupScrollEvents();
  PageResizeListener?.disconnect(); // Disconnect the observer
  PageResizeListener = null;
  PageView.IsOpened = false;
  $lyricsContainerExists.set(false);
  DestroyAllLyricsContainers();
  ClearLyricsContentArrays();
  LyricsApplied = false;

  const legacyPage = document.querySelector<HTMLElement>(
    ".main-view-container .os-host"
  );
  if (legacyPage) {
    legacyPage.style.containerType = "";
  }

  PageContainer?.remove();
  removeLinesEvListener();
  clearViewTooltips();
  ClearScrollSimplebar();
  IsCardMode = false;
  Global.Event.evoke("page:destroy", null);
  PageView.IsTippyCapable = true;
  PageContainer = null;
}

export let LyricsApplied = false;

Global.Event.listen("lyrics:not-apply", () => {
  CleanupScrollEvents();
  LyricsApplied = false;
});

Global.Event.listen("lyrics:apply", ({ Type }: { Type: string }) => {
  CleanupScrollEvents();

  if (!Type || Type === "Static") return;
  if (ScrollSimplebar) {
    InitializeScrollEvents(ScrollSimplebar);
    //QueueForceScroll(); // Queue a force scroll instead of directly calling with true
    LyricsApplied = true;
  }

  // The virtualizer's observer and drift watchdog own late layout changes.
});

function clearViewTooltips() {
  for (const key of Object.keys(Tooltips) as (keyof typeof Tooltips)[]) {
    Tooltips[key]?.destroy?.();
    Tooltips[key] = null;
  }
}

const renderedControls = new WeakMap<HTMLElement, string>();

function AppendViewControls(_reAppend: boolean = false) {
  if (IsCardMode) return;
  if (!PageContainer) return;
  const elem = PageContainer.querySelector<HTMLElement>(
    ".ContentBox .ViewControls"
  );
  if (!elem) return;

  const isNoLyrics =
    $currentLyricsData.get() === `NO_LYRICS:${SpotifyPlayer.GetUri()}`;
  const isTTMLMakerMode = $ttmlMakerMode.get();
  // Opening the page, entering fullscreen and resolving cached lyrics can
  // request the same overlay several times in one task. Preserve button focus,
  // listeners and tooltips while the actual controls are unchanged.
  const signature = [
    Fullscreen.CurrentHost, IsCompactMode(), isRomanized,
    NowBarObj.Open, isNoLyrics && Fullscreen.IsOpen, isTTMLMakerMode,
  ].join("|");
  if (renderedControls.get(elem) === signature && elem.querySelector("#Close")) return;
  controlsLogger.debug("Append view controls");
  clearViewTooltips();
  elem.innerHTML = `
        ${
          Fullscreen.IsOpen || Fullscreen.CinemaViewOpen
            ? ""
            : `<button id="CinemaView" class="ViewControl">${Icons.CinemaView}</button>`
        }
        ${
          Fullscreen.IsOpen || Fullscreen.CinemaViewOpen
            ? `<button id="CompactModeToggle" class="ViewControl">${
                IsCompactMode()
                  ? Icons.DisableCompactModeIcon
                  : Icons.EnableCompactModeIcon
              }</button>`
            : ""
        }
        <button id="RomanizationToggle" class="ViewControl">
          ${
            isRomanized
              ? Icons.DisableRomanization
              : Icons.EnableRomanization
          }
        </button>
        ${
          !Fullscreen.IsOpen &&
          !Fullscreen.CinemaViewOpen
            ? `<button id="NowBarToggle" class="ViewControl">${Icons.NowBar}</button>`
            : ""
        }
        ${
          NowBarObj.Open
            ? `<button id="NowBarSideToggle" class="ViewControl">${Icons.NowBarSideSwap}</button>`
            : ""
        }
        ${
          Fullscreen.IsOpen
            ? `<button id="FullscreenToggle" class="ViewControl">${
                Fullscreen.CinemaViewOpen
                  ? Icons.Fullscreen
                  : Icons.CloseFullscreen
              }</button>`
            : ""
        }
        ${
          isTTMLMakerMode
            ? `<button id="LyricsManager" class="ViewControl">${Icons.LyricsManager}</button>`
            : ""
        }
        <button id="SettingsToggle" class="ViewControl">${Icons.Settings}</button>
        <button id="Close" class="ViewControl">${Icons.Close}</button>
    `;

  // Keep controls in one page-level overlay in every view. Moving this node
  // into MediaContent made it inherit artwork transforms and briefly disappear
  // while changing fullscreen layouts.
  const contentBox = PageContainer?.querySelector<HTMLElement>(".ContentBox");
  if (contentBox && elem.parentElement !== contentBox) {
    TransferElement(elem, contentBox);
  }
  // Keep click handlers independent of the optional Spotify tooltip API.
  // Older clients can be missing Tippy entirely.
  const bind = (
    key: keyof typeof Tooltips,
    label: string,
    onClick: () => void,
    selector = `#${key}`
  ) => {
    const button = elem.querySelector<HTMLButtonElement>(selector);
    if (!button) return;
    button.addEventListener("click", onClick);
    button.setAttribute("aria-label", label);
    if (typeof Spicetify?.Tippy !== "function") return;
    try {
      Tooltips[key] = Spicetify.Tippy(button, { ...Spicetify.TippyProps, content: label });
    } catch (err) {
      controlsLogger.warn(`Failed to setup ${key} tooltip`, err);
    }
  };

  bind("Close", "Close Page", async () => {
    if (Fullscreen.IsOpen || Fullscreen.IsClosing) await Fullscreen.Close();
    Session.GoBack();
  });

  bind("CompactModeToggle", IsCompactMode() ? "Disable Compact Mode" : "Enable Compact Mode", () => {
    if (!Fullscreen.IsOpen) return;
    const enable = !IsCompactMode();
    PageContainer?.classList.toggle("ForcedCompactMode", enable);
    if (enable) EnableCompactMode();
    else DisableCompactMode();
    $forceCompactMode.set(enable);
    AppendViewControls();
  });

  bind("RomanizationToggle", isRomanized ? "Disable Romanization" : "Enable Romanization", () => {
    const uri = SpotifyPlayer.GetUri();
    if (uri && PageContainer) void resolvePageLyrics(PageContainer, uri, true);
  });

  bind("NowBarToggle", "NowBar", () => ToggleNowBar());
  bind("FullscreenToggle", Fullscreen.CinemaViewOpen ? "Fullscreen" : "Cinema View", async () => {
    const cinema = !Fullscreen.CinemaViewOpen;
    Fullscreen.CinemaViewOpen = cinema;
    if (cinema) await ExitFullscreenElement();
    else await EnterIcyLyricsFullscreen();
    if (Fullscreen.IsOpen) AppendViewControls();
  });
  bind("CinemaView", "Cinema View", () => Fullscreen.Open(true));

  if (!(isNoLyrics && Fullscreen.IsOpen)) {
    bind("NowBarSideToggle", "Swap NowBar Side", () => NowBar_SwapSides());
  }
  bind("Settings", "Icy Lyrics Settings", () => openSettingsPanel(), "#SettingsToggle");
  bind("LyricsManager", "Lyrics Manager", () => {
    OpenLyricsDBPanel();
  });
  renderedControls.set(elem, signature);

  // The view toolbar is page-owned and survives ViewControls/NowBar rebuilds.
  if (Fullscreen.IsOpen) Fullscreen.EnsureViewControls();
}

// --- Reactive setting subscriptions ---

$simpleLyricsMode.listen((v) => {
  if (!PageContainer) return;
  PageContainer.classList.toggle("SimpleLyricsMode", v);
  if (isCreatorPreviewActive()) return;
  const uri = SpotifyPlayer.GetUri();
  $currentLyricsData.set("");
  if (uri) void resolvePageLyrics(PageContainer, uri);
});

$minimalLyricsMode.listen((v) => {
  if (!PageContainer) return;
  PageContainer.classList.toggle("MinimalLyricsMode", v);
  if (isCreatorPreviewActive()) return;
  const uri = SpotifyPlayer.GetUri();
  $currentLyricsData.set("");
  if (uri) void resolvePageLyrics(PageContainer, uri);
});

// Purely a CSS toggle — no need to re-render the lyrics like the modes above do.
$lineHoverBackground.listen((v) => {
  if (!PageContainer) return;
  PageContainer.classList.toggle("NoLineHoverBackground", !v);
});

$skipIcyFont.listen((v) => {
  if (!PageContainer) return;
  PageContainer.classList.toggle("UseIcyFont", !v);
});

// Purely a CSS gate — NowBar.ts handles rebuilding the band itself.
$showVolumeSlider.listen((v) => {
  if (!PageContainer) return;
  PageContainer.classList.toggle("ShowVolumeSlider", v);
});

// Experiments own their CSS hook here; NowBar.ts handles the rebuild for the ones
// that need one. Adding an experiment requires no change to this file.
onExperimentChange(() => {
  if (!PageContainer) return;
  ApplyExperimentClasses(PageContainer);
});

$viewControlsPosition.listen((v) => {
  if (!PageContainer) return;
  PageContainer.classList.toggle("ViewControlsPosition_Top", v === "Top");
  PageContainer.classList.toggle("ViewControlsPosition_Bottom", v === "Bottom");
  AppendViewControls(true);
});

$ttmlMakerMode.listen(() => {
  if (!PageContainer) return;
  AppendViewControls(true);
})

export default PageView;
