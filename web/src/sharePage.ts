import { renderMarkdownFragment } from "./markdown/render";

interface Turn { role:"user"|"assistant"; text:string; images:number[] }
interface Page { title:string; count:number; pages:number; messages:Turn[] }

export function sharePage(doc: Document, path: string, request: typeof fetch) {
  const token = /^\/s\/([a-f0-9]{64}\.[A-Za-z0-9_-]{32})$/.exec(path)?.[1];
  const root = "/v2/public-links/" + token + "/";
  const title = doc.querySelector("h1")!;
  const count = doc.querySelector("#count")!;
  const feed = doc.querySelector("section")!;
  const note = doc.querySelector("footer p")!;
  const more = doc.querySelector<HTMLButtonElement>("footer button")!;
  const dialog = doc.querySelector("dialog")!;
  dialog.onclick = () => dialog.close();
  let next = 0, busy = false, finished = false, epoch = 0;
  function clear() {
    epoch++;
    feed.replaceChildren();
    title.textContent = count.textContent = note.textContent = "";
    dialog.querySelector("img")?.removeAttribute("src");
    if (dialog.open) dialog.close();
    more.hidden = true;
    next = 0;
    finished = busy = false;
  }
  function turn(m: Turn) {
    const item = doc.createElement("article");
    const speaker = doc.createElement("strong");
    speaker.textContent = m.role === "user" ? "用户" : "Hermes";
    item.className = m.role;
    item.append(speaker, renderMarkdownFragment(m.text));
    for (const index of m.images) {
      const button = doc.createElement("button");
      button.className = "picture";
      const image = doc.createElement("img");
      image.loading = "lazy";
      image.alt = "对话图片";
      image.onerror = () => {
        button.textContent = "HR-SNAPSHOT-003 图片无法加载，点击重试 · Retry image";
        button.onclick = () => { button.replaceChildren(image); image.src = root + "i" + index; };
      };
      image.onload = () => {
        button.onclick = () => {
          dialog.querySelector("img")!.src = image.src;
          if (dialog.showModal) dialog.showModal();
          else window.open(image.src, "_blank", "noopener,noreferrer");
        };
      };
      image.src = root + "i" + index;
      button.append(image);
      item.append(button);
    }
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
      const items = page.messages.map(turn);
      title.textContent = page.title;
      count.textContent = page.count + " 条消息 · 只读快照";
      feed.append(...items);
      finished = ++next === page.pages;
      note.textContent = finished ? "以上为分享时的全部对话 · Hermes GO" : "";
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
