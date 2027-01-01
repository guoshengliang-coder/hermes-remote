import { render } from "preact";
import { act } from "preact/test-utils";
import { afterEach, expect, it, vi } from "vitest";
import { AppContext, type AppContextValue } from "../app/store";
import { resetOverlays } from "../app/overlayHistory";
import { historyItems, initialChatState, reduceChat } from "../chat/model";
import { selectedRows, shareTurns } from "../chat/shareTurns";
import { transcriptMarkdown } from "../chat/transcript";
import { ShareSheet } from "./ChatSheets";

const root = document.createElement("div");
const share = vi.fn(async (_data: ShareData) => {});
const rows = Array.from({ length: 10 }, (_, i) => [
  { id: i * 2, role: "user", content: "Q" + (i + 1) },
  { id: i * 2 + 1, role: "assistant", content: "A" + (i + 1) },
]).flat();

function mount(items = historyItems(rows)) {
  if (!root.isConnected) document.body.append(root);
  Object.defineProperty(navigator, "share", { configurable: true, value: share });
  const ctx = { t: (zh: string) => zh, language: "zh", flash: vi.fn() } as unknown as AppContextValue;
  act(() => render(<AppContext.Provider value={ctx}>
    <ShareSheet title="private title" transcript={{ items, loading: false, error: null, retry: vi.fn() }} onClose={vi.fn()} />
  </AppContext.Provider>, root));
}
function click(text: string) {
  const el = [...root.querySelectorAll<HTMLElement>("button,label,span")].find((e) => e.textContent === text);
  act(() => el!.click());
}
afterEach(() => {
  act(() => render(null, root));
  resetOverlays();
  share.mockClear();
  Reflect.deleteProperty(navigator, "share");
});

it("keeps the whole-chat shortcut", () => {
  mount();
  click("文字");
  expect(share).toHaveBeenCalledWith({ title: "private title", text: expect.stringContaining("A10") });
});
it("picks backwards, edits, and shares only two ordered turns with a neutral title", () => {
  mount();
  click("选择轮次");
  expect(root.querySelector<HTMLButtonElement>(".primary-button")!.disabled).toBe(true);
  click("查看回复");
  expect(root.querySelector(".turn-preview")!.textContent).toBe("A1");
  expect(root.querySelector(".turn-meta .show-answer")!.textContent).toBe("收起回复");
  expect(root.querySelector("input:checked")).toBeNull();
  for (const n of [9, 8, 7]) click("Q" + n);
  click("下一步（3 轮）");
  expect(root.textContent).toContain("已选 3 轮 · 第 7–9 轮");
  click("修改");
  click("Q8");
  click("下一步（2 轮）");
  expect(root.textContent).toContain("第 7、9 轮");
  click("文字");
  expect(share).toHaveBeenCalledWith({ title: "对话摘录", text: "你:\nQ7\n\n助手:\nA7\n\n你:\nQ9\n\n助手:\nA9" });
});
it("blocks changed rows and never reverts to full", () => {
  mount(); click("选择轮次"); click("Q7"); click("下一步（1 轮）");
  mount(historyItems(rows.map(r => r.id === 13 ? { ...r, content: "replacement" } : r)));
  expect(root.textContent).toContain("HR-SYNC-001");
  click("文字");
  expect(share).not.toHaveBeenCalled();
});
it("excludes notes and tools, keeps replies, and fences missing or stopped answers", () => {
  const history = historyItems([
    { id: 400, role: "assistant", content: "greeting" },
    ...rows.slice(0, 2),
    { id: 401, role: "user", content: "note", display_kind: "model_switch" },
    { id: 402, role: "assistant", content: "continued" },
    ...rows.slice(2, 4),
    { id: 403, role: "assistant", content: "", display_kind: "hidden", finish_reason: "interrupted" },
    ...rows.slice(4, 6),
  ]);
  const turns = shareTurns(history, true);
  expect(turns.map(t => t.complete)).toEqual([true, false, false]);
  const out = selectedRows(turns, [turns[0]!])!;
  expect(out.map(r => r.text)).toEqual(["Q1", "A1", "continued"]);
  expect(transcriptMarkdown("excerpt", out, "en", 0)).not.toMatch(/note|greeting|Q2/);
  expect(selectedRows(turns, [])).toBeNull();
  expect(selectedRows(turns, [turns[1]!])).toBeNull();
  const changed = history.map((r) => ({ ...r, key: "new" + r.key }));
  expect(selectedRows(shareTurns(changed, false), [turns[0]!])).toBeNull();
});

it("excludes note rows, injected context and inline thoughts with extracted files", () => {
  const turns = shareTurns(historyItems([
    { id: 1, role: "user", content: "Question\n--- Attached Context ---\nprivate" },
    { id: 2, role: "assistant", display_kind: "model_switch", content: "note" },
    { id: 3, role: "assistant", content: "<think>private\nMEDIA:/tmp/hidden.pdf\n</think>Answer<think>unfinished" },
    { id: 4, role: "user", content: "--- Context Warnings ---\nprivate" },
    { id: 5, role: "assistant", content: "reply" },
  ]), false);
  expect(turns[0]!.rows.map(r => r.text.trim())).toEqual(["Question", "Answer"]);
  expect(turns[0]!.rows[1]!.attachments).toEqual([]);
  expect(turns[1]!.complete).toBe(false);
});

it("does not share an answer cut short by a server error", () => {
  let state = reduceChat(initialChatState, { type: "user-sent", key: "u", text: "question", nowMs: 1 });
  state = reduceChat(state, { type: "user-delivered", key: "u" });
  for (const type of ["message.delta", "error"]) {
    state = reduceChat(state, { type: "event", event: { type, sessionId: "s", payload: { text: "partial" } } });
  }
  expect(shareTurns(state.items, state.generating)[0]!.complete).toBe(false);
});

it("keeps the Markdown attachment title neutral, omitting unselected rows and tool output", async () => {
  Object.defineProperty(navigator, "canShare", { configurable: true, value: () => true });
  try {
    mount();
    click("选择轮次"); click("Q9"); click("Q7"); click("下一步（2 轮）"); click("Markdown 文件");
    const data = share.mock.calls[0]![0];
    expect(data.title).toBe("对话摘录");
    const file = data.files![0]!;
    expect(file.name).toMatch(/^HermesGO-对话摘录-.*\.md$/);
    const body = await file.text();
    expect(body).toMatch(/Q7.*A7.*Q9.*A9/s);
    expect(body).not.toMatch(/Q8|A8|private title/);
  } finally {
    Reflect.deleteProperty(navigator, "canShare");
  }
});

it("does not export media lifted from the compression footer before prompt cleanup", () => {
  const history = historyItems([
    { id: 100, role: "user", content: "Q\n[Your active task list was preserved across context compression]\nMEDIA:/tmp/hidden.pdf" },
    { id: 101, role: "assistant", content: "A" },
  ]);
  expect(history[0]!.text).toBe("Q");
  const turns = shareTurns(history, false);
  const selected = selectedRows(turns, turns)!;
  expect(transcriptMarkdown("excerpt", selected, "en", 0)).not.toContain("hidden.pdf");
  expect(selected[0]!.attachments).toEqual([]);
});

it("projects old Hermes compaction carriers before building an excerpt", () => {
  const history = historyItems([
    { id: 1, role: "user", content: "[CONTEXT SUMMARY]\nprivate\nMEDIA:/tmp/hidden.pdf\n--- END OF CONTEXT SUMMARY — respond to the message below, not the summary above ---\nactual question" },
    { id: 2, role: "assistant", content: "answer" },
    { id: 3, role: "user", content: "[PRIOR CONTEXT — for reference only; not a new message]\nprior question\n[END OF PRIOR CONTEXT — COMPACTION SUMMARY BELOW]\nprivate" },
    { id: 4, role: "assistant", content: "second" },
    { id: 5, role: "user", content: "[CONTEXT COMPACTION — REFERENCE ONLY]\nprivate" },
    { id: 6, role: "assistant", content: "other" },
  ]);
  const turns = shareTurns(history, false);
  expect(turns.map(t => t.rows[0]?.text)).toEqual(["actual question", "prior question", ""]);
  expect(turns[2]!.complete).toBe(false);
  expect(turns[0]!.rows[0]!.attachments).toEqual([]);
});

it("previews all attachment-only files under the correct prompt or reply", () => {
  const items = historyItems(rows.slice(0, 2));
  for (const [i, item] of items.entries()) {
    item.text = "";
    item.attachments = item.deliveredAttachments = (i ? ["c.pdf", "d.pdf"] : ["a.pdf", "b.pdf"])
      .map(name => ({ kind: "download", source: "file-directive", path: "/" + name, name, mimeType: "application/pdf" }));
  }
  mount(items);
  click("选择轮次");
  click("查看回复");
  expect(root.querySelector(".prompt-text")!.textContent).toBe("附件：a.pdf\n附件：b.pdf");
  expect(root.querySelector(".turn-preview")!.textContent).toBe("附件：c.pdf\n附件：d.pdf");
});
