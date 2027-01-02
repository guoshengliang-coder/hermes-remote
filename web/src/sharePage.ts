import { renderMarkdownFragment, tableExpandIcon } from "./markdown/render";

interface Turn { timestampMs?:number; role:"user"|"assistant"; text:string; images:number[]; chartOffsets?:number[]; embedded?:number[]; localCharts?:string[] }
interface Page { agent?:string; title:string; count:number; pages:number; messages:Turn[] }

function wrapTables(doc: Document, item: HTMLElement, viewer: HTMLDialogElement) {
  for (const table of item.querySelectorAll("table")) {
    const card = doc.createElement("div");
    card.className = "table-card";
    const bar = doc.createElement("div");
    bar.className = "table-bar";
    bar.textContent = "表格";
    const scroll = doc.createElement("div");
    scroll.className = "table-scroll";
    if (table.rows[0]?.cells.length === 2) table.className = "pair";
    table.replaceWith(card);
    scroll.append(table);
    card.append(bar, scroll);
    if (!viewer.showModal) continue;

    const expand = doc.createElement("button");
    expand.append(tableExpandIcon(doc));
    expand.setAttribute("aria-label", "全屏查看表格");
    expand.setAttribute("aria-haspopup", "dialog");
    bar.append(expand);
    expand.onclick = () => {
      const controls = doc.createElement("div");
      controls.className = "table-bar";
      controls.textContent = "表格";
      const close = doc.createElement("button");
      close.textContent = "关闭";
      close.onclick = () => viewer.close();
      controls.append(close);
      // Keep the original table in place so closing preserves both scroll positions.
      viewer.replaceChildren(controls, scroll.cloneNode(true));
      doc.body.append(viewer);
      viewer.showModal();
    };
  }
}

export function sharePage(doc: Document, path: string, request: typeof fetch) {
  const token = /^\/s\/([a-f0-9]{64}\.[A-Za-z0-9_-]{32})$/.exec(path)?.[1];
  const root = "/v2/public-links/" + token + "/";
  const agent = doc.querySelector("#agent");
  const title = doc.querySelector("h1")!;
  const count = doc.querySelector("#count")!;
  const feed = doc.querySelector("section")!;
  const note = doc.querySelector("footer p")!;
  const more = doc.querySelector<HTMLButtonElement>("footer button")!;
  const dialog = doc.querySelector("dialog")!;
  dialog.onclick = () => dialog.close();
  const viewer = doc.createElement("dialog");
  viewer.className = "table-viewer";
  viewer.setAttribute("aria-label", "全屏表格");
  function discardTable() {
    if (viewer.open) return;
    viewer.remove();
    viewer.replaceChildren();
  }
  viewer.onclose = discardTable;
  let next = 0, busy = false, finished = false, epoch = 0;
  let previousDay = "";
  function clear() {
    previousDay = "";
    epoch++;
    doc.title = "对话分享";
    if (agent) agent.textContent = "Agent";
    if (viewer.open) viewer.close();
    discardTable();
    feed.replaceChildren();
    title.textContent = count.textContent = note.textContent = "";
    dialog.querySelector("img")?.removeAttribute("src");
    if (dialog.open) dialog.close();
    more.hidden = true;
    next = 0;
    finished = busy = false;
  }
  function turn(m: Turn, name: string) {
    const item = doc.createElement("article");
    item.className = m.role;
    if (m.role === "user") {
      item.setAttribute("aria-label", "用户");
    } else {
      const speaker = doc.createElement("strong");
      speaker.textContent = name;
      item.append(speaker);
    }
    let cursor = 0;
    function prose(end: number) {
      if (end > cursor) item.append(renderMarkdownFragment(m.text.slice(cursor, end)));
      cursor = end;
    }
    for (const [position, index] of m.images.entries()) {
      const offset = m.chartOffsets?.[position];
      prose(offset ?? m.text.length);
      const button = doc.createElement("button");
      button.className = "picture";
      const image = doc.createElement("img");
      if (offset !== undefined) {
        item.classList.add("charts");
        button.dataset.chart = "pending";
      }
      image.loading = offset === undefined ? "lazy" : "eager";
      image.alt = offset === undefined ? "对话图片" : "图表快照，点击放大";
      const inline = doc.location?.hostname === "reader.invalid" && m.localCharts?.[position];
      const src = inline ? "data:image/jpeg;base64," + inline : root + "i" + index;
      image.onerror = () => {
        button.textContent = "HR-SNAPSHOT-003 图片无法加载，点击重试 · Retry image";
        button.onclick = () => { button.replaceChildren(image); image.src = src; };
      };
      image.onload = () => {
        delete button.dataset.chart;
        button.onclick = () => {
          dialog.querySelector("img")!.src = image.src;
          if (dialog.showModal) dialog.showModal();
          else window.open(image.src, "_blank", "noopener,noreferrer");
        };
      };
      image.src = src;
      button.append(image);
      item.append(button);
      if (offset !== undefined && m.embedded?.includes(index)) {
        // A failed interactive preview must never silently authorize publishing the source.
        button.dataset.interactive = "pending";
        if (typeof MessageChannel === "undefined") {
          button.dataset.interactive = "failed";
          continue;
        }
        const frame = doc.createElement("iframe");
        frame.title = "交互图表";
        frame.height = "360";
        frame.setAttribute("sandbox", "allow-scripts");
        frame.referrerPolicy = "no-referrer";
        frame.className = "waiting";
        const toggle = doc.createElement("button");
        toggle.hidden = true;
        toggle.textContent = "查看静态图";
        toggle.onclick = () => {
          frame.hidden = !frame.hidden;
          button.hidden = !frame.hidden;
          toggle.textContent = frame.hidden ? "查看交互图表" : "查看静态图";
        };
        let port: MessagePort | undefined;
        const timeout = setTimeout(fallback, 10000);
        function fallback() {
          clearTimeout(timeout);
          port?.close();
          doc.defaultView?.removeEventListener("message", connect);
          button.dataset.interactive = "failed";
          frame.remove();
          toggle.remove();
          button.hidden = false;
        }
        function rendered(event: MessageEvent) {
          if (!frame.isConnected || !Number.isFinite(event.data)) return fallback();
          clearTimeout(timeout);
          port?.close();
          delete button.dataset.interactive;
          frame.height = String(Math.max(120, Math.min(800, event.data)));
          frame.className = "";
          toggle.hidden = false;
          button.hidden = true;
        }
        async function connect(event: MessageEvent) {
          if (!frame.isConnected || event.source !== frame.contentWindow || event.origin !== "null" ||
              event.data !== "chart-ready" || !event.ports[0]) return;
          doc.defaultView?.removeEventListener("message", connect);
          port = event.ports[0];
          port.onmessage = rendered;
          try {
            const response = await request(root+"c"+index, {cache:"no-store",credentials:"omit",redirect:"error"});
            if (!response.ok) return fallback();
            const source = await response.text();
            if (frame.isConnected) port.postMessage(source);
          } catch { fallback(); }
        }
        doc.defaultView?.addEventListener("message", connect);
        frame.src = "/app/chart-frame.html";
        item.append(frame, toggle);
      }
    }
    prose(m.text.length);
    wrapTables(doc, item, viewer);
    return item;
  }
  async function load() {
    if (busy || finished) return;
    const pending = epoch;
    busy = more.hidden = true;
    note.textContent = "正在读取对话…";
    try {
      const response = token ? await request(root + "p" + next, { cache:"no-store", credentials:"omit", redirect:"error" }) : null;
      if (pending !== epoch) return;
      if (!response || response.status === 404) {
        clear();
        finished = true;
        note.textContent = "HR-SNAPSHOT-005 分享不存在或无权访问。Share unavailable or access denied.";
        return;
      }
      if (!response.ok) throw new Error();
      const page = await response.json() as Page;
      if (pending !== epoch) return;
      if (!page.messages.length || page.pages !== Math.ceil(page.count/50) ||
          page.messages.length !== Math.min(50, page.count - next*50)) throw new Error();
      const name = page.agent?.trim() || "Agent";
      let day = previousDay;
      const items = doc.createDocumentFragment();
      for (const message of page.messages) {
        const item = turn(message, name);
        const ms = message.timestampMs;
        if (typeof ms === "number" && Number.isSafeInteger(ms) && ms >= 0 && ms < 253402300800000) {
          const date = new Date(ms);
          const label = `${date.getFullYear()} 年 ${date.getMonth()+1} 月 ${date.getDate()} 日`;
          if (label !== day) {
            const separator = doc.createElement("div");
            separator.className = "day";
            separator.textContent = day = label;
            items.append(separator);
          }
          const stamp = doc.createElement("time");
          stamp.textContent = String(date.getHours()).padStart(2,"0") + ":" + String(date.getMinutes()).padStart(2,"0");
          if (message.role === "assistant") item.firstElementChild!.after(stamp);
          else items.append(item);
          if (message.role === "user") {
            stamp.className = "asked";
            items.append(stamp);
            continue;
          }
        }
        items.append(item);
      }
      if (agent) agent.textContent = name;
      doc.title = page.title || "对话分享";
      title.textContent = page.title;
      count.textContent = page.count + " 条消息 · 只读快照";
      feed.append(items);
      previousDay = day;
      finished = ++next === page.pages;
      note.textContent = finished ? "以上为分享时的全部对话" : "";
      more.textContent = "继续阅读";
      more.hidden = finished;
    } catch {
      if (pending !== epoch) return;
      note.textContent = "HR-SNAPSHOT-001 无法加载对话，请重试。Unable to load conversation.";
      more.textContent = "重试 · Retry";
      more.hidden = false;
    } finally { if (pending === epoch) busy = false; }
  }
  more.onclick = load;
  return { load, clear };
}
