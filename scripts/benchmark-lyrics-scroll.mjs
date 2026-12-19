// From the repo root, run "node scripts/benchmark-lyrics-scroll.mjs --check".
// Playwright can be installed separately via PLAYWRIGHT_PATH and CHROMIUM_PATH.
// Wall time is reported for comparison only. Assertions use DOM work and
// measured layout counts, which are less sensitive to competing processes.
import { createRequire } from "node:module";
import assert from "node:assert/strict";
import esbuild from "esbuild";
const loadPackage = createRequire(import.meta.url);
const { chromium } = loadPackage(process.env.PLAYWRIGHT_PATH || "playwright");

async function measureSimpleBar(browser) {
  const build = await esbuild.build({
    stdin: {
      resolveDir: process.cwd(),
      contents: `
      import * as controls from "./src/utils/Scrolling/Simplebar/ScrollSimplebar.ts";
      window.controls = controls;
    `,
    },
    plugins: [
      {
        name: "page",
        setup(build) {
          build.onLoad({ filter: /[/\\]components[/\\]Pages[/\\]PageView\.ts$/ }, () => ({
            contents: "export const PageContainer = document.getElementById('IcyLyricsPage');",
          }));
        },
      },
    ],
    bundle: true,
    format: "iife",
    write: false,
  });
  const page = await browser.newPage();
  try {
    await page.setContent(
      '<div id="IcyLyricsPage"><div class="LyricsContainer"><div style="width:500px;height:300px" class="LyricsContent ScrollbarScrollable"><div id="spacer" style="height:1450px"></div></div></div></div><div id="results"></div>'
    );
    await page.addStyleTag({ path: "src/css/Simplebar.css" });
    await page.addScriptTag({ content: build.outputFiles[0].text });
    return await page.evaluate(async () => {
      const settle = async () => {
        for (let i = 0; i < 5; i++) await new Promise(requestAnimationFrame);
      };
      await settle();
      const list = document.getElementById("results");
      let externalScans = 0;
      for (let i = 0; i < 200; i++) {
        const row = document.createElement("article");
        row.innerHTML = "<div><span></span></div>";
        const query = row.querySelectorAll.bind(row);
        row.querySelectorAll = (selector) => {
          if (selector.includes("data-simplebar")) externalScans++;
          return query(selector);
        };
        list.appendChild(row);
      }
      await settle();
      list.replaceChildren();
      await settle();
      controls.MountScrollSimplebar();
      const bar = controls.ScrollSimplebar;
      const spacer = document.getElementById("spacer");
      await settle();
      const before = bar.axis.y.scrollbar.size;
      let recalcs = 0;
      const recalculate = bar.recalculate.bind(bar);
      bar.recalculate = () => {
        recalcs++;
        recalculate();
      };
      for (let i = 0; i < 16; i++) {
        spacer.replaceChildren(document.createElement("span"));
        await new Promise(requestAnimationFrame);
      }
      await settle();
      const rowSwapRecalcs = recalcs;
      spacer.style.height = "2800px";
      await settle();
      const after = bar.axis.y.scrollbar.size;
      controls.ClearScrollSimplebar();
      return { externalScans, rowSwapRecalcs, before, after };
    });
  } finally {
    await page.close();
  }
}

async function setup() {
  const build = await esbuild.build({
    stdin: {
      resolveDir: process.cwd(),
      contents: `
      import * as virt from "./src/utils/Lyrics/LyricsVirtualizer";
      import * as anim from "./src/utils/Lyrics/Animator/Main";
      import { LyricsObject } from "./src/utils/Lyrics/lyrics.ts";
      import { $currentLyricsType, $fullscreenRevealMode } from "./src/utils/stores.ts";
      window.renderer={...virt, ...anim.Lyrics, LyricsObject,$currentLyricsType,$fullscreenRevealMode};
    `,
    },
    plugins: [
      {
        name: "fixtures",
        setup(build) {
          build.onLoad({ filter: /[/\\]utils[/\\]Lyrics[/\\]lyrics\.ts$/ }, () => ({
            contents: `
        export const LyricsObject={Types:{Syllable:{Lines:[]}}};
        export const preHiddenDotLineMs=500;
        export const SimpleLyricsMode_LetterEffectsStrengthConfig = {};
      `,
          }));
        },
      },
    ],
    bundle: true,
    format: "iife",
    write: false,
  });
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.CHROMIUM_PATH,
  });
  try {
    const scrollbar = await measureSimpleBar(browser);
    console.log({ scrollbar });
    const page = await browser.newPage();
    await page.setContent(
      '<style>body{margin:0} #scroller {width:600px;height:460px;overflow:auto}.VirtualLyricsContainer{position:relative} .line{height:43px} .FullscreenLyricsFocusStage{position:fixed;top:0} .musical-line:not(.Active){height:0}.musical-line.Active{height:50px}</style><div id="IcyLyricsPage" class="FullscreenView--lyrics"><div class="LyricsContent"><div id="scroller"><div class="VirtualLyricsContainer"></div></div></div></div>'
    );
    await page.addScriptTag({ content: build.outputFiles[0].text });
    const cdp = await page.context().newCDPSession(page);
    await cdp.send("Performance.enable");
    const metrics = async () =>
      Object.fromEntries(
        (await cdp.send("Performance.getMetrics")).metrics
          .filter((m) => ["LayoutCount", "RecalcStyleCount"].includes(m.name))
          .map((m) => [m.name, m.value])
      );
    const diff = (a, b) =>
      Object.fromEntries(Object.entries(a).map(([key, val]) => [key, val - b[key]]));
    await page.evaluate(() => {
      const r = window.renderer;
      r.$currentLyricsType.set("Syllable");
      r.$fullscreenRevealMode.set(true);
      const scroller = document.querySelector("#scroller");
      const virtual = document.querySelector(".VirtualLyricsContainer");
      const rows = Array.from({ length: 240 }, (_, i) => {
        const row = document.createElement("div");
        row.className = "line";
        const words = Array.from({ length: 8 }, (_, j) => {
          const w = document.createElement("span");
          w.className = "word";
          w.textContent = "Word " + j;
          row.appendChild(w);
          return {
            HTMLElement: w,
            StartTime: i * 2400 + j * 300,
            EndTime: i * 2400 + (j + 1) * 300,
            TotalTime: 300,
          };
        });
        return {
          HTMLElement: row,
          StartTime: i * 2400,
          EndTime: (i + 1) * 2400,
          Syllables: { Lead: words },
        };
      });
      rows[21].HTMLElement.classList.add("musical-line");
      rows[21].DotLine = true;
      r.LyricsObject.Types.Syllable.Lines = rows;
      const listeners = new Set();
      const add = scroller.addEventListener.bind(scroller);
      const remove = scroller.removeEventListener.bind(scroller);
      scroller.addEventListener = (type, handler, ...args) => {
        if (type === "scroll") listeners.add(handler);
        add(type, handler, ...args);
      };
      scroller.removeEventListener = (type, handler, ...args) => {
        if (type === "scroll") listeners.delete(handler);
        remove(type, handler, ...args);
      };
      const mount = () =>
        r.initLyricsVirtualizer(
          scroller,
          virtual,
          rows.map((row) => row.HTMLElement)
        );
      Object.assign(window, { rows, virtual, scroller, listeners, mount });
    });
    const start = await metrics();
    await page.evaluate(() => {
      window.mount();
      renderer.scrollLyricsToIndex(120, "center", true);
    });
    const mountMetrics = diff(await metrics(), start);
    const loaded = await page.evaluate(async () => {
      for (let i = 0; i < 5; i++) await new Promise(requestAnimationFrame);
      const r = window.renderer;
      const index = 120;
      const current = rows[index].HTMLElement;
      const top = current.getBoundingClientRect().top;
      r.setLyricsPresentationIndices([index]);
      const tick = (time) => {
        r.TimeSetter(time);
        r.Animate(time);
      };
      tick(index * 2400);
      const obs = new MutationObserver(() => {});
      for (const row of rows) obs.observe(row.HTMLElement, { attributes: true, subtree: true });
      const t0 = performance.now();
      for (let i = 1; i <= 120; i++) tick(index * 2400 + i * 16);
      const elapsed = performance.now() - t0;
      const changes = obs.takeRecords().length;
      const rewind = rows[index].Syllables.Lead[5].HTMLElement;
      const sung = rewind.classList.contains("RevealSung");
      tick(index * 2400 + 1);
      const hidden = rewind.classList.contains("RevealNotSung");
      r.setLyricsPresentationIndices([index + 1]);
      tick((index + 1) * 2400 + 100);
      const live = rows[index + 1].Syllables.Lead[0].HTMLElement.classList.contains("RevealActive");
      document.querySelector(".FullscreenLyricsFocusStage").remove();
      r.setLyricsPresentationIndices([index + 1]);
      const reattached = rows[index + 1].HTMLElement.isConnected;
      for (let i = 2; i < 120; i++) r.setLyricsPresentationIndices([index + i]);
      const afterMoves = virtual.childElementCount;
      r.prepareLyricsPresentationExit(index + 120 - 1, 0);
      r.setLyricsPresentationMode(false, true);
      r.flushDeferredLyricsPresentationRemeasure();
      for (let i = 0; i < 3; i++) await new Promise(requestAnimationFrame);
      const onExit = rows[239].HTMLElement.isConnected;
      obs.disconnect();
      window.scroller.style.width = "420px";
      r.scrollLyricsToIndex(21, "center", true);
      tick(21 * 2400 + 280);
      for (let i = 0; i < 6; i++) await new Promise(requestAnimationFrame);
      const musicHeight = Math.round(r.getLyricsVirtualizer().measurementsCache[21].size);
      tick(22 * 2400 + 200);
      for (let i = 0; i < 4; i++) await new Promise(requestAnimationFrame);
      const collapsed = r.getLyricsVirtualizer().measurementsCache[21].size === 0;
      for (let i = 0; i < 6; i++) {
        r.destroyLyricsVirtualizer();
        window.mount();
      }
      r.destroyLyricsVirtualizer();
      return {
        top,
        sung,
        hidden,
        live,
        reattached,
        afterMoves,
        onExit,
        musicHeight,
        collapsed,
        changes,
        ms: Math.round(elapsed * 100) / 100,
        leftoverListeners: listeners.size,
      };
    });
    console.log({ mountMetrics, ...loaded });
    if (process.argv.includes("--check")) {
      assert.equal(scrollbar.externalScans, 0);
      assert.equal(scrollbar.rowSwapRecalcs, 0);
      assert(scrollbar.before > scrollbar.after && scrollbar.after > 0);
      assert(mountMetrics.LayoutCount <= 14);
      assert(Math.abs(loaded.top - 208.5) < 9);
      for (const flag of ["sung", "hidden", "live", "reattached", "onExit", "collapsed"])
        assert(loaded[flag], flag);
      assert(loaded.musicHeight >= 50);
      assert.equal(loaded.leftoverListeners, 0);
      assert(loaded.afterMoves < 26);
      assert(loaded.changes < 4000);
    }
  } finally {
    await browser.close();
  }
}
setup().catch((e) => {
  console.error(e);
  process.exitCode = 1;
});
