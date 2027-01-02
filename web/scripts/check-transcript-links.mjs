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
  messages[3].text = "## 一、示例活动报名情况\n\n|核心指标|数值|\n|---|---|\n|累计报名|123,456 人|\n|活动预算|12.34 万|\n|当前已用预算|5.67 万|\n|当前进度|46.0%|\n|预计 D30 总开支|11.05 万|\n|**预计 D30 完成率**|**89.5%**|\n|**预计 D30 预算差额**|**-1.29 万**|";
  messages[5].text = "|日期|新增|增幅|回收|备注|\n|---|---:|:---:|---|---|\n"+
    Array.from({length:20},(_,i)=>`|12/${i+10}|${120+i*3}|+${23-i}%|${78+i}|${i===19?"a".repeat(60):"自然增长"}|`).join("\n");
  messages[1].chartHtml = [`<style>body{font:20px system-ui;color:#202326;padding:12px}button{background:#004ac6;color:white;width:70%;padding:16px;border:0;border-radius:8px;font:inherit}</style><p>自然增长</p><button onclick="this.textContent='24%'">23%</button>
    <script>try { parent.document.body.innerHTML = 'unsafe' } catch {}
    fetch('/should-never-load').catch(()=>{})</script>`];
  const record = await links.publish("a",randomUUID(),Buffer.from(JSON.stringify({deviceId:"test",agent:"小雪",title:"月度分析",messages})),async()=>true);
  for (const [width, colorScheme] of [[390,"light"],[320,"dark"]]) {
    let expected, expectedChart;
    for (const local of [true, false]) {
      const root = local ? "android/app/src/main/assets/share-reader/" : "web/dist/";
      const page = await browser.newPage({viewport:{width,height:780},colorScheme});
      let brokenChart, themeChart;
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
            if (part==="c0" && (brokenChart || themeChart)) return route.fulfill({contentType:"text/plain",body:brokenChart || themeChart});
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
      const pair = page.locator("article").nth(3).locator("table");
      await pair.scrollIntoViewIfNeeded();
      const dims = await pair.evaluate(t => {
        const [a,b] = t.rows[0].cells;
        return [t.offsetWidth,a.offsetWidth,b.offsetWidth,getComputedStyle(a).textAlign,getComputedStyle(t.rows[1].cells[0]).fontSize];
      });
      assert(Math.abs(dims[0]-dims[1]-dims[2])<=2, "table must fill its card: "+dims);
      assert(Math.abs(dims[1]-dims[2])<=1);
      assert.deepEqual(dims.slice(3),["left","17px"]);
      await page.locator("article").nth(3).screenshot({path:join(process.argv[3],"pair-"+colorScheme+".png")});
      const wide = page.locator("article").nth(5);
      await wide.scrollIntoViewIfNeeded();
      assert(await wide.locator(".table-scroll").evaluate(el => {
        el.scrollLeft = 100;
        return el.scrollLeft > 0 && document.documentElement.scrollWidth <= innerWidth;
      }));
      assert.equal(await wide.locator("th").nth(1).evaluate(el=>getComputedStyle(el).textAlign),"right");
      const expand = wide.getByRole("button",{name:"全屏查看表格"});
      const before = await page.evaluate(()=>scrollY);
      await expand.click();
      const modal = page.locator("dialog[open]");
      assert.equal(await modal.locator("th").count(),5);
      assert(await modal.evaluate(el=>el.clientWidth === innerWidth && el.clientHeight === innerHeight));
      await page.screenshot({path:join(process.argv[3],"full-"+colorScheme+".png")});
      assert(await modal.locator(".table-scroll").evaluate(el => {
        el.scrollTop = 200;
        el.scrollLeft = 120;
        return el.scrollTop === 200 && el.scrollLeft === 120 &&
          Math.abs(el.querySelector("th").getBoundingClientRect().top-el.getBoundingClientRect().top)<1;
      }));
      await modal.getByRole("button",{name:"关闭"}).click();
      assert.equal(await modal.count(),0);
      assert.equal(await page.evaluate(()=>scrollY),before);
      assert.equal(await wide.locator(".table-scroll").evaluate(el=>el.scrollLeft),100);
      await expand.click();
      await page.keyboard.press("Escape");
      await page.waitForSelector("dialog[open]",{state:"detached",timeout:3000});
      assert(await expand.evaluate(el=>document.activeElement===el));
      for (const n of [100,103]) {
        await page.evaluate(()=>scrollTo(0,document.body.scrollHeight));
        await page.waitForFunction(n=>document.querySelectorAll("article").length>=n,n,{timeout:5000});
      }
      assert.equal(await page.locator("article").count(),103);
      if (colorScheme === "dark") {
        const body = page.frameLocator("iframe").locator("body");
        const background = () => body.evaluate(el => getComputedStyle(el.ownerDocument.documentElement).backgroundColor);
        const transparent = "rgba(0, 0, 0, 0)";
        // Fixed dark ink on a transparent chart needs its original white backing.
        assert.equal(await background(), transparent);
        themeChart = `<style>body{color:#172b42}@media(prefers-color-scheme:dark){body{color:#e4edf6}}</style>
          <body style="background:transparent"><p>日期</p><button style="background:#06745b;color:white">收入</button>`;
        await page.reload();
        await page.waitForSelector("iframe:not(.waiting)", {timeout:5000});
        assert.equal(await background(), "rgb(15, 18, 23)");
        assert.equal(await chart.evaluate(el => getComputedStyle(el).backgroundColor), "rgb(6, 116, 91)");
        await page.locator("iframe").scrollIntoViewIfNeeded({timeout:3000});
        const frame = page.frames().find(f => f.url().endsWith("/app/chart-frame.html"));
        for (const theme of ["light","dark"]) {
          await page.emulateMedia({colorScheme:theme});
          await frame.waitForFunction(color => getComputedStyle(document.documentElement).backgroundColor === color,
            theme === "light" ? transparent : "rgb(15, 18, 23)", {polling:50,timeout:3000});
        }
        for (const css of ["body{background:#263342}", "html{background:#263342}", "body{background:linear-gradient(#222,#444)}"]) {
          themeChart = `<style>body{color:white}${css}</style><p>日期</p>`;
          await page.reload();
          await page.waitForSelector("iframe:not(.waiting)", {timeout:5000});
          assert.equal(await background(), css.startsWith("html{background:#") ? "rgb(38, 51, 66)" : transparent);
        }
        themeChart = undefined;
      }
      if (!local && colorScheme==="dark") {
        for (brokenChart of [
          '<img width="40" height="40" src="data:image/png;base64,AA=="><canvas hidden></canvas>',
          '<p>error</p><script>throw new Error("broken chart")</script>'
        ]) {
          await page.reload();
          await page.waitForSelector("[data-interactive=failed] img",{timeout:12000});
          assert.equal(await page.locator("iframe").count(),0);
        }
        await pair.scrollIntoViewIfNeeded();
        await page.locator("article").nth(3).getByRole("button",{name:"全屏查看表格"}).click();
        await links.revoke("a",record.id);
        await assert.rejects(links.card(record.url.split("/").pop()));
        await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent("pagehide")));
        assert.equal(await page.locator("article,dialog table").count(),0);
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
