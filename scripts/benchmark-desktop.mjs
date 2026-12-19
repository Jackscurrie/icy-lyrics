// Run a built extension against a synthetic Spotify page, without a real
// account or network. Set PLAYWRIGHT_PATH / CHROMIUM_PATH for external installs.
import { createRequire } from "node:module";
import { buildSync } from "esbuild";
import { resolve } from "node:path";
import assert from "node:assert/strict";

const { chromium } = createRequire(import.meta.url)(process.env.PLAYWRIGHT_PATH || "playwright");

async function measure(browser, path) {
  const page = await browser.newPage({ viewport: { width: 1360, height: 820 } });
  const errors = [];
  page.on("pageerror", error => errors.push(String(error.stack ?? error)));
  page.on("console", msg => {
    if (msg.type() === "error" && !msg.text().includes("Failed to load resource")) {
      errors.push(msg.text().slice(0, 240));
    }
  });
  const host = "https://icy-benchmark.invalid";
  await page.route("**/*", route => {
    if (route.request().url() === host + "/") return route.fulfill({
      contentType: "text/html",
      body: '<div id="main"><div class="Root global-nav"><div class="Root__top-container">' +
        '<div class="main-view-container" style="height:750px"><div class="main-view-container__scroll-node-child"></div></div>' +
        '<aside class="Root__right-sidebar"></aside><div data-testid="now-playing-bar">' +
        '<div class="main-nowPlayingBar-left"><div class="main-nowPlayingWidget-nowPlaying"></div></div>' +
        '<div class="main-nowPlayingBar-extraControls"><button data-testid="fullscreen-mode-button"></button>' +
        '<button data-testid="queue-button"></button><button data-testid="pip-toggle-button"></button></div></div></div></div></div>'
    });
    return route.abort();
  });
  await page.goto(host);
  const react = buildSync({
    stdin: { contents: 'Object.assign(window, {React:require("react"), ReactJSX:require("react/jsx-runtime"),ReactDOM:{...require("react-dom/client"),...require("react-dom")}})', resolveDir: process.cwd() },
    define: { "process.env.NODE_ENV": '"production"' }, bundle: true, write: false
  });
  await page.addScriptTag({ content: react.outputFiles[0].text });
  await page.evaluate(async () => {
    const uri = "spotify:track:0000000000000000000001";
    const data = { item: { uri, type:"track", mediaType:"audio", name:"Fixture",
      artists: [{ name:"Artist", uri:"spotify:artist:test" }], duration: { milliseconds: 300000 },
      images: ["large","xlarge"].map(label => ({ label, url:"spotify:image:fixture" })) } };
    const lyrics = { Type:"Syllable", StartTime:0, EndTime:300, uri, source:"icy",
      Content: Array.from({length:120}, (_,i) => ({
        Lead:{ StartTime: i*2.5, EndTime:i*2.5+2.4, Syllables:Array.from({length:9}, (_,j) => ({
          Text:"example", StartTime:i*2.5+j*0.25, EndTime:i*2.5+(j+1)*0.25, IsPartOfWord:false
        })) }
      })) };
    const cache = await caches.open("IcyLyrics_LyricsStore_g1");
    await cache.put("/"+uri, new Response(JSON.stringify({ CacheVersion:2, ExpiresAt:Date.now()+90000, Content:lyrics })));
    const view = document.querySelector(".main-view-container__scroll-node-child");
    view.innerHTML = "<section><div><a>album</a><button>song</button><span>track</span></div></section>".repeat(2400);
    const target = view.firstElementChild;
    const settings = { showNpvDynamicBg:false, staticBackgroundMode:"color" };
    localStorage.setItem("IcyLyrics:settings",JSON.stringify(settings));
    localStorage.setItem("IcyLyrics:uiState","{}");
    localStorage.setItem("IcyLyrics:dataMigrationVersion","2");
    const m = window.metrics = { themeQueries:0, cinemaQueries:0, repeats:0, positionRequests:0, callbacks:0, analysis:0, frames:0, writes:0 };
    const raf = window.requestAnimationFrame.bind(window);
    window.requestAnimationFrame = cb => raf(t => {m.callbacks++; cb(t);});
    const count = () => { m.frames++; raf(count); };
    raf(count);
    for (const proto of [Element.prototype, Document.prototype]) {
      const select = proto.querySelector;
      proto.querySelector = function(selector) {
        if (selector.includes("marketplaceUserCSS")) m.themeQueries++;
        if (selector === ".Root__cinema-view") m.cinemaQueries++;
        return select.call(this, selector);
      };
    }
    const observer = new MutationObserver(records => {
      for (const r of records) if (r.target.closest?.(".VirtualLyricsContainer")) m.writes++;
    });
    observer.observe(document.body,{subtree:true, attributes:true, attributeFilter:["style","class"]});
    const events = {};
    const history = [];
    const start = Date.now();
    const position = () => Date.now()-start+125000;
    const state = {positionAsOfTimestamp:125000,timestamp:start,isPaused:false,shuffle:false};
    window.bench = {
      reset(){ for (const key of Object.keys(m)) m[key]=0; },
      emit(name){ for(const fn of events[name] || []) fn({data}); },
      mutate(){ target.replaceChildren(document.createElement("a")); },
    };
    window.Spicetify = {
      React,ReactJSX,ReactDOM, Menu:{Item:class{register(){}}}, LocalStorage:{
        get:key=>localStorage.getItem(key),set:(k,v)=>localStorage.setItem(k,v),remove:k=>localStorage.removeItem(k)
      }, Keyboard:{KEYS:{ESCAPE:27,F11:122}, registerImportantShortcut(){}},
      Tippy:()=>({ destroy(){},setContent(){}, hide(){} }), SVGIcons:{},
      Player:{ data, isPlaying:()=>true, getProgress:position, getHeart:()=>false, getVolume:()=>0.5,
        origin:{_state:state},getRepeat(){m.repeats++;return 0;},
        addEventListener(name,fn){ (events[name]??=[]).push(fn); } },
      CosmosAsync:{get:async url=>{
        if (!url.includes("audio-analysis")) return null;
        m.analysis++;
        return {track:{tempo:120,loudness:-8},beats:[],sections:[],segments:[]};
      }},
      Platform:{version:"1.3.9.2055",PlaybackAPI:{_isLocal:true},PlayerAPI:{_state:state,_contextPlayer:{
        getPositionState:async()=>{m.positionRequests++;return {position:position()};}
      }}, History:{location:{pathname:"/"},listen(fn){history.push(fn);},
        push(loc){this.location=loc;for(const fn of history)fn(loc);}, goBack(){this.push({pathname:"/"});}
      }},GraphQL:{Definitions:{},Request:async()=>({data:{dynamicColors:[{bestFit:"DARK",dark:Object.fromEntries(
        ["minContrast","highContrast","higherContrast"].map(key=>[key,{backgroundBase:{red:0,green:0,blue:0,alpha:1}}]))}]}})}
    };
    window.fetch = async url => String(url).includes("icy-lyrics-update.json")
      ? Response.json({schemaVersion:1,version:"1.4.0",runtimeUrl:"https://jackscurrie.com/downloads/icy-lyrics-1.4.0.js",sha256:"0".repeat(64)})
      : new Response("",{status:404});
  });
  try {
    await page.addScriptTag({ path: resolve(path) });
    await page.waitForSelector("#IcyLyrics_FullscreenButton", { timeout: 4000 });
    await page.waitForTimeout(300);
    if (process.env.CHECK_PERF === "1") {
      assert.equal(await page.locator("#IcyLyrics_PopupLyricsButton").count(), 0);
      assert.equal(await page.locator('[data-testid="pip-toggle-button"]').isVisible(), false);
      assert.equal(await page.locator('[data-testid="queue-button"]').isVisible(), true);
      assert.equal(await page.locator('[data-testid="fullscreen-mode-button"]').isVisible(), false);
    }
    const browse = await page.evaluate(async () => {
      bench.reset();
      const start = performance.now();
      for(let i=0;i<400;i++) {
        bench.mutate();
        await Promise.resolve();
      }
      const mutationMs = performance.now()-start;
      bench.emit("onprogress");
      await new Promise(r=>setTimeout(r,1000));
      return { mutationMs, ...metrics };
    });
    const enter = await page.evaluate(async () => {
      bench.reset();
      const start = performance.now();
      window.dispatchEvent(new KeyboardEvent("keydown",{key:"Shift"}));
      document.querySelector("#IcyLyrics_FullscreenButton").click();
      window.dispatchEvent(new KeyboardEvent("keyup",{key:"Shift"}));
      while(!document.querySelector("#IcyLyricsPage.Fullscreen") && performance.now()-start<2000)
        await new Promise(r=>setTimeout(r,1));
      const shellMs = performance.now()-start;
      while (!document.querySelector("#IcyLyricsPage.Fullscreen .VirtualLyricsContainer .line") &&
          performance.now()-start < 4000) await new Promise(requestAnimationFrame);
      const rowsMs = performance.now()-start;
      await new Promise(requestAnimationFrame);
      return { shellMs, rowsMs, nextFrameMs: performance.now()-start };
    });
    await page.waitForSelector("#IcyLyricsPage.Fullscreen .VirtualLyricsContainer .line", {state:"attached",timeout:4000});
    await page.waitForTimeout(1000);
    const sample = () => page.evaluate(async () => {
      bench.reset();
      await new Promise(r=>setTimeout(r,1000));
      return { ...metrics, rows:document.querySelectorAll("#IcyLyricsPage .line").length };
    });
    const mixed = await sample();
    const switchMode = async dir => {
      await page.evaluate(dir=>document.querySelector(".FullscreenViewEdge--"+dir).click(),dir);
      await page.waitForTimeout(650);
    };
    await switchMode("next");
    const focus = await sample();
    await switchMode("previous");
    const final = await page.evaluate(()=>({pages:document.querySelectorAll("#IcyLyricsPage").length,
      view:document.querySelector("#IcyLyricsPage")?.dataset.fullscreenView,
      rows:document.querySelectorAll(".VirtualLyricsContainer .line").length}));
    assert.equal(final.pages,1);
    assert.equal(final.view,"mixed");
    assert.ok(final.rows > 0 && focus.rows > 0);
    if (process.env.CHECK_PERF === "1") {
      assert.equal(browse.themeQueries + browse.cinemaQueries, 0);
      assert.equal(browse.positionRequests + browse.repeats + browse.analysis + browse.callbacks, 0);
      assert.ok(mixed.positionRequests > 0 && focus.positionRequests > 0);
      assert.ok(mixed.repeats <= 6 && focus.repeats <= 6);
      const cover = page.locator("#IcyLyricsPage.Fullscreen .NowBar .MediaBox");
      const toolbar = page.locator("#IcyLyricsPage.Fullscreen .ContentBox > .ViewControls");
      const overlay = cover.locator(".MediaContent");
      const opacity = (element) => element.evaluate(node => Number(getComputedStyle(node).opacity));
      assert.equal(await cover.locator(".Heart").count(), 0);
      await page.mouse.move(680, 80);
      await page.waitForTimeout(380);
      assert.ok(await opacity(toolbar) > 0.7, "movement shows the upper toolbar");
      assert.equal(await opacity(overlay), 0, "moving off the cover hides playback");
      await cover.hover();
      await page.waitForTimeout(1450);
      assert.ok(await opacity(overlay) > 0.95, "hover keeps playback visible");
      assert.equal(await opacity(toolbar), 0, "idle hides the upper toolbar while hovering");
      await page.mouse.move(680, 90);
      await page.waitForTimeout(380);
      assert.equal(await opacity(overlay), 0, "leaving the cover hides playback");
      assert.ok(await opacity(toolbar) > 0.7, "movement restores the toolbar");
      for (const dir of ["next","previous","next","previous"]) {
        await page.evaluate(dir=>document.querySelector(".FullscreenViewEdge--"+dir).click(),dir);
        await page.waitForTimeout(95);
      }
      await page.waitForTimeout(800);
      assert.equal(await page.locator("#IcyLyricsPage").getAttribute("data-fullscreen-view"), "mixed");
      await page.evaluate(()=>Spicetify.Platform.History.goBack());
      await page.waitForSelector("#IcyLyricsPage",{state:"detached",timeout:3000});
      const afterClose = await sample();
      assert.equal(afterClose.positionRequests + afterClose.repeats + afterClose.callbacks, 0);
      for (let n = 0; n < 4; n++) {
        await page.evaluate(() => {
          window.dispatchEvent(new KeyboardEvent("keydown", {key:"Shift"}));
          document.querySelector("#IcyLyrics_FullscreenButton").click();
          window.dispatchEvent(new KeyboardEvent("keyup", {key:"Shift"}));
        });
        await page.waitForSelector("#IcyLyricsPage.Fullscreen .VirtualLyricsContainer .line", {state:"attached",timeout:4000});
        await page.evaluate(() => document.querySelector(".FullscreenViewEdge--next").click());
        await page.waitForTimeout(n % 2 ? 60 : 540);
        await page.evaluate(() => Spicetify.Platform.History.goBack());
        await page.waitForSelector("#IcyLyricsPage",{state:"detached",timeout:3000});
        assert.equal(await page.locator(".IcyLyricsLineCarrier").count(), 0);
      }
      const idle = await sample();
      assert.equal(idle.positionRequests + idle.repeats + idle.callbacks, 0);
      assert.deepEqual(errors, []);
    }
    console.log(JSON.stringify({path,browse,enter,mixed,focus,final,errors:errors.slice(0,3)}));
  } finally {
    if (errors.length) console.error(errors.slice(0,3));
    await page.close();
  }
}
(async () => {
  const browser = await chromium.launch({headless:true,executablePath:process.env.CHROMIUM_PATH});
  try {
    for (const path of process.argv.length > 2 ? process.argv.slice(2) : ["dist/icy-lyrics.js"]) await measure(browser,path);
  } finally {await browser.close();}
})().catch(error=>{console.error(error);process.exitCode=1;});
