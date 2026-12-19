// CSS Imports
import "./css/tokens.css";
import "./css/primitives.css";
import "./css/default.css";
import "./css/default.scss";
import "./css/Simplebar.css";
import "./css/ContentBox.css";
import "./css/DynamicBG/icy-dynamic-bg.css";
import "./css/Lyrics/main.css";
import "./css/Lyrics/Mixed.css";
import "./css/Loaders/LoaderContainer.css";
import "./css/font-pack/font-pack.css";

import ApplyDynamicBackground, {
  KawarpMap,
} from "./components/DynamicBG/dynamicBackground.ts";
import {
  $currentLyricsType,
  $lyricsContainerExists,
  $lyricsViewportVisible,
  $showNpvDynamicBg,
  $staticBackgroundMode,
  $developerMode,
} from "./utils/stores.ts";
import Global from "./components/Global/Global.ts";
import Platform from "./components/Global/Platform.ts";
import Session from "./components/Global/Session.ts";
import { SpotifyPlayer } from "./components/Global/SpotifyPlayer.ts";
import PageView, { GetPageRoot, PageContainer } from "./components/Pages/PageView.ts";
import LoadFonts, { ApplyFontPixel } from "./components/Styling/Fonts.ts";
import { ICY_LYRICS_BRAND_GLYPH, Icons } from "./components/Styling/Icons.ts";
import Fullscreen, {
  EnterIcyLyricsFullscreen,
  ExitFullscreenElement,
} from "./components/Utils/Fullscreen.ts";
import { UpdateNowBar } from "./components/Utils/NowBar.ts";
import { IsPlaying } from "./utils/Addons.ts";
import { refreshPositionSync } from "./utils/Gets/GetProgress.ts";
import fetchLyrics from "./utils/Lyrics/fetchLyrics.ts";
import ApplyLyrics from "./utils/Lyrics/Global/Applyer.ts";
import { ScrollToActiveLine } from "./utils/Scrolling/ScrollToActiveLine.ts";
import { ScrollSimplebar } from "./utils/Scrolling/Simplebar/ScrollSimplebar.ts";
import { needsMigration, showMigrationModal } from "./utils/migration/DataMigration.tsx";
import { LocalLyricsManager } from "./utils/Lyrics/manager/index.ts";
import "./css/settings-panel.css";
import "./components/ReactComponents/LyricsManager/styles.css";
import "./components/ReactComponents/LyricCreator/styles.css";
import "./components/ReactComponents/LyricCreator/timing-transfer.css";
import "./css/polyfills/generic-modal-polyfill.css";
import "./css/polyfills/sonner-polyfill.css";
import "./css/NPVLyrics.css";
import { GetNPVCardElement, initNPVLyrics } from "./components/Utils/NPVLyrics.ts";
import ReactDOM from "react-dom/client";
import { runThemeMatcher } from "./utils/themeMatcher.ts";
import IcyLyricsToaster from "./components/ReactComponents/SLToaster.tsx";
import { openSettingsPanel } from "./utils/settings.ts";
import { exposeToWindow } from "./utils/expose.ts";
import Logger from "./utils/Logger.ts";
import Whentil from "./modules/Whentil.ts";
import App from "./utils/app.ts";
import {
  CancelPreparedLyricCreatorFullscreen,
  CloseLyricCreator,
  IsLyricCreatorOpen,
  OpenLyricCreator,
} from "./utils/openLyricCreator.tsx";
import { isCreatorPreviewActive } from "./components/ReactComponents/LyricCreator/previewOwnership.ts";
import { bootstrapIcyLyrics } from "./utils/AutoUpdate.ts";
import { createRoutePageRequest } from "./utils/RoutePageRequest.ts";
import { runOptionalStartupTask } from "./utils/OptionalStartupTask.ts";
import { pageBelongsToHost } from "./utils/SpotifyPageHost.ts";
import { getSpotifyPlaybarControls } from "./utils/SpotifyPlaybarHost.ts";
import { shouldReplaceSpotifyControl } from "./utils/SpotifyControlReplacement.ts";

async function main() {
  const appLogger = new Logger("App");
  const dynamicBgLogger = new Logger("Dynamic Background");
  const playbackLogger = new Logger("Playback");

  if (App.isDev() || $developerMode.get()) {
    appLogger.debug("Boot sequence");
    exposeToWindow();
    appLogger.debug("Window helpers exposed");
  }

  await Platform.OnSpotifyReady;

  if (needsMigration()) {
    showMigrationModal();
    return;
  }

  // Open the persistent local-lyrics store before NPV or the first fetch can
  // request lyrics. init() also migrates older local TTML records.
  await LocalLyricsManager.init();

  Global.SetScope("fullscreen.open", false);

  Global.SetScope("fullscreen.onopen", (cb: any) => {
    const id = Global.Event.listen("fullscreen:open", () => {
      Global.SetScope("fullscreen.open", true);
      cb();
    });
    return () => Global.Event.unListen(id);
  });

  Global.SetScope("fullscreen.onclose", (cb: any) => {
    const id = Global.Event.listen("fullscreen:exit", () => {
      Global.SetScope("fullscreen.open", false);
      cb();
    });
    return () => Global.Event.unListen(id);
  });

  LoadFonts();
  ApplyFontPixel();

  const skeletonStyle = document.createElement("style");
  skeletonStyle.innerHTML = `
        /* This style is here to prevent the @keyframes removal in the CSS. I still don't know why that's happening. */
        /* This is a part of Icy Lyrics. */
        @keyframes skeleton {
            to {
                background-position-x: 0;
            }
        }

        @keyframes Marquee_SongName {
          0% {
            transform: translateX(calc(0px + min(-100% + 86cqw, 0px) * 0));
          }
          10% {
            transform: translateX(calc(0px + min(-100% + 86cqw, 0px) * 0));
          }
          90% {
            transform: translateX(calc(0px + min(-100% + 86cqw, 0px) * 1));
          }
          100% {
            transform: translateX(calc(0px + min(-100% + 86cqw, 0px) * 1));
          }
        }

        @keyframes Marquee_SongName_SongMoreInfo {
          0% {
            transform: translateX(calc(0px + min(-100% + 98cqw, 0px) * 0));
          }
          10% {
            transform: translateX(calc(0px + min(-100% + 98cqw, 0px) * 0));
          }
          90% {
            transform: translateX(calc(0px + min(-100% + 98cqw, 0px) * 1));
          }
          100% {
            transform: translateX(calc(0px + min(-100% + 98cqw, 0px) * 1));
          }
        }

        @keyframes Marquee_Artists {
          0% {
            transform: translateX(calc(0px + min(-100% + 81cqw, 0px) * 0));
          }
          10% {
            transform: translateX(calc(0px + min(-100% + 81cqw, 0px) * 0));
          }
          90% {
            transform: translateX(calc(0px + min(-100% + 81cqw, 0px) * 1));
          }
          100% {
            transform: translateX(calc(0px + min(-100% + 81cqw, 0px) * 1));
          }
        }

        @keyframes Marquee_Artists_SongMoreInfo {
          0% {
            transform: translateX(calc(0px + min(-100% + 98cqw, 0px) * 0));
          }
          10% {
            transform: translateX(calc(0px + min(-100% + 98cqw, 0px) * 0));
          }
          90% {
            transform: translateX(calc(0px + min(-100% + 98cqw, 0px) * 1));
          }
          100% {
            transform: translateX(calc(0px + min(-100% + 98cqw, 0px) * 1));
          }
        }

        @keyframes Marquee_SongName_Compact {
          0% {
            transform: translateX(calc(0px + min(-100% + 100cqw, 0px) * 0));
          }
          10% {
            transform: translateX(calc(0px + min(-100% + 100cqw, 0px) * 0));
          }
          90% {
            transform: translateX(calc(0px + min(-100% + 100cqw, 0px) * 1));
          }
          100% {
            transform: translateX(calc(0px + min(-100% + 100cqw, 0px) * 1));
          }
        }

        @keyframes Marquee_Artists_Compact {
          0% {
            transform: translateX(calc(0px + min(-100% + 100cqw, 0px) * 0));
          }
          10% {
            transform: translateX(calc(0px + min(-100% + 100cqw, 0px) * 0));
          }
          90% {
            transform: translateX(calc(0px + min(-100% + 100cqw, 0px) * 1));
          }
          100% {
            transform: translateX(calc(0px + min(-100% + 100cqw, 0px) * 1));
          }
        }

        @keyframes SLM_Animation {
          0% {
            --SLM_GradientPosition: -27.5%;
          }
          100% {
            --SLM_GradientPosition: 100%;
          }
        }

        @keyframes Pre_SLM_GradientAnimation {
          0% {
            --SLM_GradientPosition: -50%;
          }
          100% {
            --SLM_GradientPosition: -27.5%;
          }
        }

        @keyframes MB_anim_enter {
          0% {
            transform: translate(100%, 0);
          }
          100% {
            transform: translate(0, 0);
          }
        }
  `;

  skeletonStyle.id = "icyLyrics-additionalStyling";
  document.head.appendChild(skeletonStyle);

  const pageOpenRequest = createRoutePageRequest({
    route: "/IcyLyrics",
    navigate: () => Session.Navigate({ pathname: "/IcyLyrics" }),
    getPathname: () => Spicetify.Platform.History.location?.pathname,
    getReadyPage: () => {
      const page = PageContainer;
      return PageView.IsOpened && pageBelongsToHost(page, GetPageRoot())
        ? page
        : null;
    },
    onError: (error) => {
      appLogger.error("Could not open the lyrics page", error);
      Spicetify.showNotification?.("Icy Lyrics could not open. Please try again.", true);
    },
  });
  Spicetify.Platform.History.listen((location) => {
    pageOpenRequest.onRouteChange(location.pathname);
  });
  Global.Event.listen("page:open", () => pageOpenRequest.onPageReady());

  let ButtonList: any;
  if (SpotifyPlayer.Playbar?.Button) {
    ButtonList = [
      {
        Registered: false,
        Button: new SpotifyPlayer.Playbar.Button(
          "Icy Lyrics",
          Icons.LyricsPage,
          (self) => {
            if (!self.active) {
              const openCinema = Global.Saves.shift_key_pressed === true;
              pageOpenRequest.request(() => {
                if (openCinema) Fullscreen.Open(true);
              });
            } else {
              pageOpenRequest.cancel();
              Session.GoBack();
            }
          },
          false,
          false
        ),
      },
      {
        Registered: false,
        Button: new SpotifyPlayer.Playbar.Button(
          "Enter Fullscreen",
          `<svg role="img" height="16" width="16" aria-hidden="true" viewBox="0 0 16 16" data-encore-id="icon" class="Svg-sc-ytk21e-0 Svg-img-16-icon"><path d="M6.064 10.229l-2.418 2.418L2 11v4h4l-1.647-1.646 2.418-2.418-.707-.707zM11 2l1.647 1.647-2.418 2.418.707.707 2.418-2.418L15 6V2h-4z"/></svg>`,
          (self) => {
            if (!self.active) {
              const openCinema = Global.Saves.shift_key_pressed === true;
              pageOpenRequest.request(() => Fullscreen.Open(openCinema));
            } else {
              pageOpenRequest.cancel();
              Session.GoBack();
            }
          },
          false,
          false
        ),
      },
    ];
  }

  // Add shift key tracking
  Global.Saves.shift_key_pressed = false;

  window.addEventListener("keydown", (e) => {
    if (e.key === "Shift") {
      Global.Saves.shift_key_pressed = true;
    }
  });

  window.addEventListener("keyup", (e) => {
    if (e.key === "Shift") {
      Global.Saves.shift_key_pressed = false;
    }
  });

  window.addEventListener("blur", () => {
    Global.Saves.shift_key_pressed = false;
  });

  Global.Event.listen("pagecontainer:available", () => {
    if (!ButtonList) return;
    for (const button of ButtonList) {
      if (!button.Registered) {
        if (button.Button) button.Button.register();
        button.Registered = true;
      }
    }
  });

  {
    if (!ButtonList) return;

    const fullscreenButton = ButtonList[1].Button;
    fullscreenButton.element.style.order = "100001";
    fullscreenButton.element.id = "IcyLyrics_FullscreenButton";

    // Only the native full-screen and mini-player buttons are suppressed.
    // Inspect direct siblings once and handle late controls without polling.
    Whentil.When(() => getSpotifyPlaybarControls(document), (container) => {
      const hideControl = (element: Node) => {
        if (element instanceof HTMLElement && shouldReplaceSpotifyControl(element.dataset.testid)) {
          element.style.display = "none";
        }
      };
      for (const element of container.children) hideControl(element);
      const observer = new MutationObserver(records => {
        for (const record of records) record.addedNodes.forEach(hideControl);
      });
      observer.observe(container, { childList: true });
    });
  }

  let button: any;
  if (ButtonList) {
    button = ButtonList[0];
  }

  const Hometinue = async () => {
    $lyricsContainerExists.listen(refreshPositionSync);
    $lyricsViewportVisible.listen(refreshPositionSync);
    $currentLyricsType.listen(refreshPositionSync);
    Global.Event.listen("song:seek", refreshPositionSync);
    Global.Event.listen("playback:playpause", refreshPositionSync);
    Global.Event.listen("playback:songchange", refreshPositionSync);
    refreshPositionSync();

    {
      const div = document.createElement("div");
      div.classList.add("iltoaster");
      const reactRoot = ReactDOM.createRoot(div);

      reactRoot.render(<IcyLyricsToaster />);

      document.body.appendChild(div);
    }

    // Lets set out Dynamic Background (icy-dynamic-bg) to the now playing bar
    let lastImgUrl: string | null = null;
    let lastArtworkUri: string | undefined;
    let lastNowPlayingBarElement: HTMLElement | null = null;
    let nowPlayingBarObserver: MutationObserver | undefined;
    let observedSidebar: Element | null = null;
    let cinemaViewObserver: MutationObserver | undefined;
    let cinemaViewActive = false;
    let nowPlayingBarMutationTimeout: ReturnType<typeof setTimeout> | undefined;
    let backgroundGeneration = 0;

    const getNowPlayingBarElement = () =>
      document.querySelector<HTMLElement>(".Root__right-sidebar aside.NowPlayingView") ??
      document.querySelector<HTMLElement>(
        `.Root__right-sidebar aside#Desktop_PanelContainer_Id:has(.main-nowPlayingView-coverArtContainer)`
      );

    const backgroundEnabled = () => $showNpvDynamicBg.get() && !Fullscreen.IsOpen;
    const cleanupSidebarBackground = () => {
      ++backgroundGeneration;
      clearTimeout(nowPlayingBarMutationTimeout);
      nowPlayingBarMutationTimeout = undefined;
      // delete() disposes the instance and invalidates a pending image load.
      KawarpMap.delete("npvbg");
      lastNowPlayingBarElement?.querySelectorAll(":scope > .icy-dynamic-bg").forEach(el => el.remove());
      lastNowPlayingBarElement?.classList.remove("icy-dynamic-bg-in-this");
      lastNowPlayingBarElement = null;
      lastImgUrl = null;
    };

    const applySidebarBackground = async () => {
      if (!backgroundEnabled() || cinemaViewActive) return;
      const bar = getNowPlayingBarElement();
      const coverUrl = SpotifyPlayer.GetCover("large");
      if (!bar || bar.closest("[inert]") || !coverUrl ||
          SpotifyPlayer.GetContentType() === "unknown" || SpotifyPlayer.IsDJ()) {
        cleanupSidebarBackground();
        return;
      }
      if (lastNowPlayingBarElement !== bar) cleanupSidebarBackground();
      const uri = SpotifyPlayer.GetUri();
      if (lastImgUrl === coverUrl && lastArtworkUri === uri) return;
      lastArtworkUri = uri;
      const generation = ++backgroundGeneration;
      lastNowPlayingBarElement = bar;
      lastImgUrl = coverUrl;
      bar.classList.add("icy-dynamic-bg-in-this");
      try {
        await ApplyDynamicBackground(bar, "npvbg");
      } catch (error) {
        if (generation === backgroundGeneration) lastImgUrl = null;
        dynamicBgLogger.error("Failed applying dynamic background to now playing bar", error);
      }
    };

    const scheduleNowPlayingBarDynamicBackgroundApply = () => {
      if (!backgroundEnabled() || cinemaViewActive || nowPlayingBarMutationTimeout !== undefined) return;
      nowPlayingBarMutationTimeout = setTimeout(() => {
        nowPlayingBarMutationTimeout = undefined;
        void applySidebarBackground().catch(error => dynamicBgLogger.error("Sidebar background failed", error));
      }, 50);
    };

    const watchSidebar = () => {
      const sidebar = document.querySelector(".Root__right-sidebar");
      if (sidebar !== observedSidebar) {
        nowPlayingBarObserver?.disconnect();
        observedSidebar = sidebar;
        if (!sidebar) return cleanupSidebarBackground();
        nowPlayingBarObserver = new MutationObserver(records => {
          const card = GetNPVCardElement();
          if (!card || records.some(record => !card.contains(record.target))) {
            scheduleNowPlayingBarDynamicBackgroundApply();
          }
        });
        // Watching the entire subtree for class/style writes also captures
        // every animated letter inside the lyrics card.
        nowPlayingBarObserver.observe(sidebar, {
          subtree: true, childList: true, attributeFilter: ["src", "inert"],
        });
      }
      scheduleNowPlayingBarDynamicBackgroundApply();
    };

    const stopWatchingBackground = () => {
      nowPlayingBarObserver?.disconnect();
      cinemaViewObserver?.disconnect();
      nowPlayingBarObserver = cinemaViewObserver = undefined;
      observedSidebar = null;
      cinemaViewActive = false;
      cleanupSidebarBackground();
    };
    const startWatchingBackground = () => {
      if (!backgroundEnabled() || cinemaViewObserver) return;
      const top = document.querySelector(".Root__top-container") ?? document.querySelector(".Root");
      if (!top) return;
      const refreshLayout = () => {
        // Cinema and sidebar slots are siblings. A search, scroll or lyric
        // update inside one slot cannot change those top-level slots.
        cinemaViewActive = !!top.querySelector(".Root__cinema-view");
        if (cinemaViewActive) cleanupSidebarBackground();
        else watchSidebar();
      };
      cinemaViewObserver = new MutationObserver(refreshLayout);
      cinemaViewObserver.observe(top, { childList: true });
      refreshLayout();
    };
    $showNpvDynamicBg.listen(enabled => {
      if (enabled) startWatchingBackground();
      else stopWatchingBackground();
    });
    Whentil.When(() => document.querySelector(".Root__top-container") ?? document.querySelector(".Root"), startWatchingBackground);
    Global.Event.listen("fullscreen:open", stopWatchingBackground);
    Global.Event.listen("fullscreen:exit", startWatchingBackground);

    function resolveForPage(uri: string) {
      const owner = PageContainer;
      void fetchLyrics(uri).then((lyrics) => {
        if (owner && owner === PageContainer && SpotifyPlayer.GetUri() === uri && !isCreatorPreviewActive()) {
          return ApplyLyrics(lyrics);
        }
      }).catch(error => playbackLogger.error("Could not load lyrics", error));
    }

    let lastSongUri: string | undefined;
    let lastCover: string | undefined;
    function onSongChange(event: any) {
      const songUri = event?.data?.item?.uri ?? SpotifyPlayer.GetUri();
      const cover = SpotifyPlayer.GetCover("large");
      const changed = songUri !== lastSongUri;
      if (!changed && cover === lastCover) return;
      lastSongUri = songUri;
      lastCover = cover;
      playbackLogger.debug("Song change pipeline");
      const contentType = SpotifyPlayer.GetContentType();
      playbackLogger.debug("Detected content type", contentType);

      if (contentType === "episode") {
        PageContainer?.classList.add("episode-content-type");
      } else {
        PageContainer?.classList.remove("episode-content-type");
      }

      if (button && !button.Registered) {
        button.Button.register();
        button.Registered = true;
      }

      if (PageContainer?.querySelector(".ContentBox .NowBar")) {
        if (Fullscreen.IsOpen) {
          UpdateNowBar(true);
        } else {
          UpdateNowBar();
        }
      }

      // A cover replacement on the same URI must not recreate the lyric list.
      if (changed && songUri && !isCreatorPreviewActive()) resolveForPage(songUri);
      scheduleNowPlayingBarDynamicBackgroundApply();

      const contentBox = PageContainer?.querySelector<HTMLElement>(".ContentBox");
      if (!contentBox || $staticBackgroundMode.get() === "color") return;
      void ApplyDynamicBackground(contentBox, "lpagebg").catch(err => {
        dynamicBgLogger.error("Failed applying dynamic background to page", err);
      });
    }
    Global.Event.listen("playback:songchange", onSongChange);

    window.addEventListener("online", () => {
      if (isCreatorPreviewActive()) return;
      const uri = Spicetify.Player.data?.item?.uri;
      if (!uri) return;
      // Transient failures are not settled, so this retries after reconnecting
      // while durable hits, misses, and queued results keep their cache policy.
      resolveForPage(uri);
    });

    Global.Event.listen("lyrics:frame", (_position, _raw, clock) => {
      if (ScrollSimplebar) ScrollToActiveLine(ScrollSimplebar, clock);
    });

    interface Location {
      pathname: string;
      [key: string]: any;
    }

    let lastLocation: Location | null = null;
    let pageLoadGeneration = 0;

    async function loadPage(location: Location) {
      const generation = ++pageLoadGeneration;
      const routeIsCurrent = () =>
        generation === pageLoadGeneration &&
        Spicetify.Platform.History.location?.pathname === location.pathname;

      appLogger.debug("Handling route change", location.pathname);
      if (location.pathname === "/IcyLyrics") {
        await CloseLyricCreator();
        if (!routeIsCurrent()) return;
        await PageView.Open();
        if (!routeIsCurrent()) return;
        if (button) button.Button.active = true;
      } else if (location.pathname === "/IcyLyrics/creator") {
        // The creator needs the normal page shell. Tear down cinema/document
        // presentation state before borrowing the singleton renderer for its
        // engine preview.
        // Creator is itself a document-fullscreen workspace. Preserve the
        // current fullscreen element while dismantling cinema/lyrics layout;
        // exiting it here would emit fullscreenchange immediately after
        // Creator mounts and make Creator interpret the handoff as Escape.
        if (Fullscreen.IsOpen) await Fullscreen.Close({ preserveDocumentFullscreen: true });
        if (!routeIsCurrent()) {
          await CancelPreparedLyricCreatorFullscreen();
          return;
        }
        // OpenPage performs the singleton hand-off when the NPV card or
        // another bounded owner currently holds the renderer. Calling it even
        // when IsOpened is true is what lets its ownership guards run.
        await PageView.Open();
        if (!routeIsCurrent()) {
          await CancelPreparedLyricCreatorFullscreen();
          return;
        }
        OpenLyricCreator();
        if (button) button.Button.active = true;
      } else {
        // Native searches publish a new history entry on every keystroke.
        if (!IsLyricCreatorOpen() && lastLocation?.pathname !== "/IcyLyrics" &&
            lastLocation?.pathname !== "/IcyLyrics/creator") {
          lastLocation = location;
          return;
        }
        await CloseLyricCreator();
        if (!routeIsCurrent()) return;
        if (
          lastLocation?.pathname === "/IcyLyrics" ||
          lastLocation?.pathname === "/IcyLyrics/creator"
        ) {
          await PageView.Destroy();
          if (!routeIsCurrent()) return;
          if (!button) return;
          button.Button.active = false;
        }
      }
      lastLocation = location;
    }

    const requestPageLoad = (location: Location) => {
      void loadPage(location).catch((error) => {
        appLogger.error("Could not load the requested lyrics view", error);
      });
    };
    Global.Event.listen("platform:history", requestPageLoad);

    if (
      Spicetify.Platform.History.location.pathname === "/IcyLyrics" ||
      Spicetify.Platform.History.location.pathname === "/IcyLyrics/creator"
    ) {
      Global.Event.listen("pagecontainer:available", () => {
        requestPageLoad(Spicetify.Platform.History.location);
        if (!button) return;
        button.Button.active = true;
      });
    }

    if (button) {
      runOptionalStartupTask(
        () => { button.Button.label = "Icy Lyrics"; },
        (error) => appLogger.warn("Could not update the lyrics button tooltip", error)
      );
    }

    /*
    // This probably won't be added

    let wasPageViewTippyShown = false;
    button.Button.tippy.setProps({
      ...Spicetify.TippyProps,
      content: `Icy Lyrics`,
      allowHTML: true,
      onShow(instance: any) {
        // Spotify's Code
        instance.popper.firstChild.classList.add("main-contextMenu-tippyEnter");
      },
      onMount(instance: any) {
          // Spotify's Code
          requestAnimationFrame(() => {
            instance.popper.firstChild.classList.remove("main-contextMenu-tippyEnter");
            instance.popper.firstChild.classList.add("main-contextMenu-tippyEnterActive");
          });

          const TippyElement = instance.popper;

          //TippyElement.style.removeProperty("pointer-events");

          const TippyElementContent = TippyElement.querySelector(".main-contextMenu-tippy");


          if (!PageView.IsTippyCapable) {
            TippyElementContent.style.width = "";
            TippyElementContent.style.height = "";
            TippyElementContent.style.maxWidth = "";
            TippyElementContent.style.maxHeight = "";

            TippyElement.style.setProperty("--section-border-radius", "");
            TippyElement.style.borderRadius = "";
            TippyElementContent.style.borderRadius = "";

            TippyElementContent.innerHTML = ""
            instance.setContent("Icy Lyrics");

            return;
          };

          TippyElementContent.innerHTML = "";
          TippyElementContent.style.width = "470px";
          TippyElementContent.style.height = "540px";
          TippyElementContent.style.maxWidth = "none";
          TippyElementContent.style.maxHeight = "none";

          TippyElement.style.setProperty("--section-border-radius", "8px");
          TippyElement.style.borderRadius = "var(--section-border-radius, 8px)";
          TippyElementContent.style.borderRadius = "var(--section-border-radius, 8px)";

          if (!wasPageViewTippyShown) {
            PageView.Destroy();
            instance.unmount();
            wasPageViewTippyShown = true;
            setTimeout(() => instance.show(), 75);
            return;
          }

          PageView.Open(TippyElementContent, true);
      },
      onHide(instance: any) {
          if (PageView.IsTippyCapable) {
            PageView.Destroy();
          };
          // Spotify's Code
          requestAnimationFrame(() => {
              instance.popper.firstChild.classList.remove("main-contextMenu-tippyEnterActive");
              instance.unmount();
          });
      },
    }); */

    {
      // Volume changes from anywhere (Spotify's own slider, media keys, another
      // device, our own setVolume) arrive on this native emitter, so there's nothing
      // to poll. `_events` is an undocumented internal — if Spotify ever drops it the
      // guard degrades us to "the volume slider doesn't auto-update" rather than
      // throwing during startup.
      Whentil.When(
        () => Spicetify.Platform?.PlaybackAPI,
        () => {
          try {
            Spicetify.Platform.PlaybackAPI?._events?.addListener?.(
              "volume",
              (e: { data?: { volume?: number } }) => {
                const volume = e?.data?.volume;
                if (typeof volume !== "number") return;
                Global.Event.evoke("playback:volume", volume);
              }
            );
          } catch (err) {
            console.error("Icy Lyrics: couldn't listen for volume changes", err);
          }
        }
      );
    }

    SpotifyPlayer.IsPlaying = IsPlaying();

    // Events
    {
      Spicetify.Player.addEventListener("onplaypause", (e) => {
        SpotifyPlayer.IsPlaying = !e?.data?.isPaused;
        Global.Event.evoke("playback:playpause", e);
      });
      Spicetify.Player.addEventListener("onprogress", (e) =>
        Global.Event.evoke("playback:progress", e)
      );
      Spicetify.Player.addEventListener("songchange", (e) =>
        Global.Event.evoke("playback:songchange", e)
      );

      Whentil.When(GetPageRoot, () => {
        Global.Event.evoke("pagecontainer:available", GetPageRoot());
      });

      Spicetify.Platform.History.listen((e: Location) => {
        Global.Event.evoke("platform:history", e);
      });
      Spicetify.Platform.History.listen(Session.RecordNavigation);
      Session.RecordNavigation(Spicetify.Platform.History.location);
    }
  };

  Whentil.When(
    () => SpotifyPlayer.GetContentType(),
    () => {
      const IsSomethingElseThanTrack = SpotifyPlayer.GetContentType() !== "track";

      if (IsSomethingElseThanTrack) {
        if (!button) return;
        button.Button.deregister();
        button.Registered = false;
      } else {
        if (!button) return;
        if (!button.Registered) {
          button.Button.register();
          button.Registered = true;
        }
      }
    }
  );

  initNPVLyrics();

  void Hometinue().catch((error) => {
    appLogger.error("Could not finish lyrics startup", error);
    Spicetify.showNotification?.("Icy Lyrics could not finish loading. Please restart Spotify.", true);
  });

  runThemeMatcher();

  // Keyboard is injected separately from the platform API on some clients.
  function registerShortcut(key: "ESCAPE" | "F11", callback: () => Promise<void>) {
    Whentil.When(
      () => typeof Spicetify.Keyboard?.registerImportantShortcut === "function" &&
        Spicetify.Keyboard.KEYS?.[key] != null,
      () => Spicetify.Keyboard.registerImportantShortcut(Spicetify.Keyboard.KEYS[key], callback)
    );
  }

  registerShortcut("ESCAPE", async () => {
    if (IsLyricCreatorOpen()) return;
    if (Fullscreen.CinemaViewOpen) {
      await Fullscreen.Close();
      Session.GoBack();
    }
  });

  document.addEventListener("fullscreenchange", async () => {
    if (!document.fullscreenElement && Fullscreen.IsOpen && !Fullscreen.CinemaViewOpen) {
      Fullscreen.CinemaViewOpen = true;
      await ExitFullscreenElement();
      PageView.AppendViewControls(true);
    }
  });

  registerShortcut("F11", async () => {
    if (IsLyricCreatorOpen()) return;
    if (Fullscreen.IsOpen) {
      if (!Fullscreen.CinemaViewOpen) {
        Fullscreen.CinemaViewOpen = true;
        await ExitFullscreenElement();
        PageView.AppendViewControls(true);
      } else {
        Fullscreen.CinemaViewOpen = false;
        await EnterIcyLyricsFullscreen();
        PageView.AppendViewControls(true);
      }
    }
  });

  new Spicetify.Menu.Item(
    "Icy Lyrics Settings",
    false,
    () => {
      openSettingsPanel();
    },
    `<svg version="1.0" xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 24 24" preserveAspectRatio="xMidYMid meet">${ICY_LYRICS_BRAND_GLYPH}</svg>`
  ).register();
}

void bootstrapIcyLyrics(main).catch((error) => {
  console.error("[Icy Lyrics] Startup failed.", error);
});
