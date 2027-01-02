// @vitest-environment jsdom
import { describe, expect, it, vi } from "vitest";
import { sharePage } from "./sharePage";

const path = "/s/" + "e".repeat(64) + "." + "x".repeat(32);
const setup = () => {
  document.body.innerHTML = '<h1></h1><div id="count"></div><section></section><footer><p></p><button></button></footer><dialog><img></dialog>';
};
const row = {role:"assistant", text:"**test** <script>attack()</script> ![](https://example.org/x)", images:[0]};
const page = (n:number) => Response.json({title:"<img onerror=attack()>",count:51,pages:2,messages:Array(n).fill(row)});

describe("public transcript", () => {
  it("keeps two-column and wide tables separate with sanitized text and explicit alignment", async () => {
    setup();
    const text = "|指标|数值|\n|---|---:|\n|**回收**|77%|\n\n|A|B|C|\n|---|:---:|---|\n|1|2|<script>bad()</script>|";
    const messages = [{role:"assistant", text, images:[]}];
    const reader = sharePage(document, path, async () => Response.json({count:1,pages:1,messages}));
    await reader.load();
    expect(document.querySelectorAll(".table-card .table-scroll table")).toHaveLength(2);
    expect(document.querySelectorAll("table.pair")).toHaveLength(1);
    expect(document.querySelector(".pair td strong")?.textContent).toBe("回收");
    expect(document.querySelector(".pair td.md-align-right")?.textContent).toBe("77%");
    expect(document.querySelector("td.md-align-center")?.textContent).toBe("2");
    expect(document.querySelector("script")).toBeNull();
  });
  it("renders sanitized pages in sequence, retries same offset, clears after revocation", async () => {
    setup();
    const fetcher = vi.fn().mockResolvedValueOnce(page(50)).mockResolvedValueOnce(new Response("",{status:503}))
      .mockResolvedValueOnce(page(1)).mockResolvedValueOnce(new Response("",{status:404}));
    const reader = sharePage(document, path, fetcher);
    await reader.load();
    expect(document.querySelectorAll("article")).toHaveLength(50);
    expect(document.querySelector("script,h1 img,img[src^='https:']")).toBeNull();
    expect(document.querySelector("article img")!.getAttribute("src")).toContain("/i0");
    expect(fetcher.mock.calls[0]?.[1]).toMatchObject({credentials:"omit",cache:"no-store"});
    await reader.load();
    expect(document.body.textContent).toContain("HR-SNAPSHOT-001");
    await reader.load();
    expect(fetcher.mock.calls[1]?.[0]).toBe(fetcher.mock.calls[2]?.[0]);
    expect(document.querySelectorAll("article")).toHaveLength(51);
    reader.clear();
    await reader.load();
    expect(document.querySelector("article")).toBeNull();
    expect(document.body.textContent).toContain("HR-SNAPSHOT-005");
  });
  it("never fetches an unrecognized path", async () => {
    setup();
    const fetcher = vi.fn();
    await sharePage(document,"/s/invalid",fetcher).load();
    expect(fetcher).not.toHaveBeenCalled();
  });
});

it("renders an agent as text and places charts between paragraphs", async () => {
  setup();
  document.body.insertAdjacentHTML("afterbegin", '<header id="agent"></header>');
  const agent = "小雪 <img>";
  const request = vi.fn().mockResolvedValue(Response.json({title:"报告",agent,count:1,pages:1,
    messages:[{role:"assistant",text:"**前**后",images:[0],chartOffsets:[5]}]}));
  const reader = sharePage(document,path,request);
  await reader.load();
  expect(document.title).toBe("报告");
  expect(document.querySelector("#agent")?.textContent).toBe(agent);
  expect(document.querySelector("article>strong")?.textContent).toBe(agent);
  expect(document.querySelector("article>p+button+p")?.textContent).toBe("后");
  expect(document.querySelector("header img")).toBeNull();
  reader.clear();
  expect(document.title).not.toContain(agent);
});

it("keeps a static fallback and marks a failed interactive preview", async () => {
  setup();
  const reader = sharePage(document,path,vi.fn()
    .mockResolvedValueOnce(Response.json({title:"报告",count:1,pages:1,messages:[
      {role:"assistant",text:"图",images:[0],chartOffsets:[1],embedded:[0]}]}))
    .mockResolvedValueOnce(new Response("",{status:404})));
  await reader.load();
  const frame = document.querySelector("iframe")!;
  const channel = new MessageChannel();
  const connect = (origin:string) => window.dispatchEvent(new MessageEvent("message", {
    origin, source:frame.contentWindow, data:"chart-ready", ports:[channel.port1]
  }));
  connect("https://unexpected.example");
  expect(document.querySelector("[data-interactive=pending]")).not.toBeNull();
  connect("null");
  await vi.waitFor(()=>expect(document.querySelector("[data-interactive=failed] img")).not.toBeNull());
  expect(document.querySelector("iframe")).toBeNull();
  reader.clear();
});

it("keeps the snapshot title and identifies questions without a visible speaker label", async () => {
  setup();
  const request = vi.fn().mockResolvedValue(Response.json({
    title:"起风近期经营情况", agent:"芯芯", count:2, pages:1,
    messages:[{role:"user", text:"这几天的情况如何？", images:[]}, row],
  }));
  await sharePage(document,path,request).load();
  expect(document.title).toBe("起风近期经营情况");
  expect(document.querySelector("h1")?.textContent).toBe(document.title);
  const question = document.querySelector("article.user")!;
  expect(question.textContent?.trim()).toBe("这几天的情况如何？");
  expect(question.getAttribute("aria-label")).toBe("用户");
  expect(document.querySelector(".assistant>strong")?.textContent).toBe("芯芯");
});

it("keeps local dates across pages, skips missing times and stays read-only", async () => {
  setup();
  const first = new Date(2026,11,31,23,59).getTime();
  const q = {role:"user", text:"Q", images:[], timestampMs:first};
  const answer = {role:"assistant", text:"A", images:[], timestampMs:first};
  const result = (messages:unknown[]) => Response.json({title:"Chat",count:53,pages:2,messages});
  const fetcher = vi.fn().mockResolvedValueOnce(result(Array(50).fill(q)))
    .mockResolvedValueOnce(result([answer,{...q,timestampMs:first+60000},{...answer,timestampMs:undefined}]));
  const reader = sharePage(document,path,fetcher);
  await reader.load();
  await reader.load();
  expect(Array.from(document.querySelectorAll(".day"), el=>el.textContent)).toEqual(["2026 年 12 月 31 日","2027 年 1 月 1 日"]);
  expect(document.querySelectorAll("time")).toHaveLength(52);
  expect(document.querySelector(".assistant>strong+time")?.textContent).toBe("23:59");
  expect(document.querySelectorAll(".user+time").item(50).textContent).toBe("00:00");
  expect(document.querySelector("section button")).toBeNull();
});
