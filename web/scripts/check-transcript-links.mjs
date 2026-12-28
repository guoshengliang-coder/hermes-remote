// Local built-asset check. Synthetic data only. No connection to any account or real server.
import { readFile, mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
import { TranscriptLinks } from "../../gateway/dist/account/transcript-links.js";
const { chromium } = await import(process.argv[2]);
const browser = await chromium.launch({ channel: "chrome" });
const dir = await mkdtemp(join(tmpdir(),"transcript-browser-"));
try {
  const origin = "https://go.mrlgs.net";
  const links = new TranscriptLinks(dir,origin,{active:async()=>true,exclusive:async op=>op()},"web/dist");
  const source = await browser.newPage({viewport:{width:480,height:160}});
  await source.setContent('<div style="font:36px sans-serif;padding:40px;background:#e2ebff;color:#004ac6">自然增长 <span style="background:#004ac6;color:white;padding:0 28px">+23%</span></div>');
  const picture = await source.screenshot({type:"jpeg",encoding:"base64"});
  const messages = Array.from({length:103},(_,i)=>({
    role:i%2?"assistant":"user",
    text:i===0?"本月各渠道的增长情况如何？":i===1?"**自然增长**占比最高。\n\n|渠道|新增|增幅|\n|---|---|---|\n|自然增长|120|+23%|\n|广告|78|+11%|":i===2?"~~~js\n"+ "a".repeat(300)+"\n~~~":String(i),
    chartOffsets:i===1?["**自然增长**占比最高。".length]:[],
    images:i===1?[picture.toString("base64")]:[],
  }));
  messages[1].chartHtml = [`<style>body{font:20px system-ui;color:#202326;padding:12px}button{background:#004ac6;color:white;width:70%;padding:16px;border:0;border-radius:8px;font:inherit}</style><p>自然增长</p><button onclick="this.textContent='24%'">23%</button>
    <script>try { parent.document.body.innerHTML = 'unsafe' } catch {}
    fetch('/should-never-load').catch(()=>{})</script>`];
  const record = await links.publish("a",randomUUID(),Buffer.from(JSON.stringify({deviceId:"test",agent:"小雪",title:"月度分析",messages})),async()=>true);
  for (const [width, colorScheme] of [[390,"light"],[320,"dark"]]) {
    let expected, expectedChart;
    for (const local of [true, false]) {
      const root = local ? "android/app/src/main/assets/share-reader/" : "web/dist/";
      const page = await browser.newPage({viewport:{width,height:780},colorScheme});
      let brokenChart;
      const host = local ? "https://reader.invalid" : origin;
      const entry = record.url.replace(origin, host);
      const failures = [];
      page.on("pageerror",e=>{ if (!brokenChart || e.message !== "broken chart") failures.push(e.name); });
      await page.route("**/*",async route=>{
        const url = new URL(route.request().url());
        assert.equal(url.origin,host);
        if (url.pathname.startsWith("/v2/public-links/")) {
          const [, , , token,part] = url.pathname.split("/");
          try {
            if (brokenChart && part==="c0") return route.fulfill({contentType:"text/plain",body:brokenChart});
            const value = await links.read(token,part);
            if (local && part==="p0") value.messages[1].localCharts = messages[1].images;
            if (local && part==="i0") failures.push("offline chart requested an image");
            await route.fulfill(part.startsWith("c") ? {body:value,contentType:"text/plain"} : Buffer.isBuffer(value) ? {body:value,contentType:"image/jpeg"}:{json:value});
          } catch { await route.fulfill({status:404}); }
          return;
        }
        if (url.pathname==="/app/chart-frame.html") return route.fulfill({
          contentType:"text/html; charset=utf-8",
          headers:{"Content-Security-Policy":"sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; form-action 'none'; base-uri 'none'; frame-ancestors 'self'"},
          body:await readFile(root+"chart-frame.html")
        });
        if (url.href===entry) return route.fulfill({contentType:"text/html; charset=utf-8",
          headers:{"Content-Security-Policy":"default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self'" + (local ? " data:" : "") + "; frame-src 'self'"},
          body:local ? await readFile(root+"share.html") : await links.card(record.url.split("/").pop())});
        if (/^\/app\/assets\/(share|render)-[\w-]+\.(css|js)$/.test(url.pathname))
          return route.fulfill({path:root+url.pathname.slice(local ? 12 : 5)});
        failures.push("unexpected request");
        await route.abort();
      });
      await page.goto(entry);
      await page.waitForSelector("table",{timeout:5000});
      await page.waitForFunction(()=>document.querySelector("article img")?.naturalWidth>0);
      assert(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth));
      assert.equal(await page.title(), "月度分析");
      assert.equal(await page.locator("#agent").textContent(), "小雪");
      if (!local) assert.match(await page.locator('meta[property="og:image"]').getAttribute("content"),/\/i0$/);
      await page.waitForSelector("iframe:not(.waiting)",{timeout:5000});
      const chart = page.frameLocator("iframe").locator("button");
      assert((await page.locator("iframe").boundingBox()).height < 300, "short chart should shrink to its contents");
      const interactive = await page.screenshot({path:join(process.argv[3],(local?"local-chart-":"reader-chart-")+colorScheme+".png")});
      if (local) expectedChart = interactive;
      else assert(interactive.equals(expectedChart), "interactive layouts differ");
      await chart.click({timeout:3000});
      assert.equal(await chart.textContent(),"24%");
      await page.getByText("查看静态图").click();
      const screenshot = await page.screenshot({path:join(process.argv[3],(local?"local-":"reader-")+colorScheme+".png")});
      if (local) expected = screenshot;
      else assert(screenshot.equals(expected), "reader layouts differ");
      await page.locator("article img").first().click();
      assert(await page.locator("dialog").isVisible());
      await page.keyboard.press("Escape");
      for (const n of [100,103]) {
        await page.evaluate(()=>scrollTo(0,document.body.scrollHeight));
        await page.waitForFunction(n=>document.querySelectorAll("article").length>=n,n,{timeout:5000});
      }
      assert.equal(await page.locator("article").count(),103);
      if (!local && colorScheme==="dark") {
        for (brokenChart of [
          '<img width="40" height="40" src="data:image/png;base64,AA=="><canvas hidden></canvas>',
          '<p>error</p><script>throw new Error("broken chart")</script>'
        ]) {
          await page.reload();
          await page.waitForSelector("[data-interactive=failed] img",{timeout:12000});
          assert.equal(await page.locator("iframe").count(),0);
        }
        await links.revoke("a",record.id);
        await assert.rejects(links.card(record.url.split("/").pop()));
        await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent("pagehide")));
        assert.equal(await page.locator("article").count(),0);
      }
      assert.deepEqual(failures,[]);
      await page.close();
    }
  }
  console.log("Reader checked at 320 and 390 pixels");
} finally {
  await browser.close();
  await rm(dir,{recursive:true,force:true});
}
