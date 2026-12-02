import { render } from "preact";
import { act } from "preact/test-utils";
import { afterEach, expect, it, vi } from "vitest";
import { initialInbox } from "../app/inbox";
import { AppContext, type AppContextValue } from "../app/store";
import { AccountDrawer } from "./AccountDrawer";
import { Composer } from "./Composer";
import { SessionList } from "./SessionList";
import { SessionRow } from "./SessionRow";

const hosts: HTMLElement[] = [];
const context = { t: (zh: string) => zh, language: "zh", device: null, features: new Set() } as unknown as AppContextValue;
afterEach(() => { for (const host of hosts.splice(0)) { render(null, host); host.remove(); } });

function mount(node: preact.ComponentChildren): HTMLElement {
  const host = document.createElement("div");
  document.body.append(host);
  hosts.push(host);
  act(() => render(<AppContext.Provider value={context}>{node}</AppContext.Provider>, host));
  return host;
}

it("keeps time in search results but reserves only the indicator slot in the main list", () => {
  const session = { id: "s1", title: "A", last_active: 1_600_000_000 };
  const host = mount(<SessionRow session={session} now={1_600_060_000_000} onOpen={() => {}} />);
  expect(host.querySelector(".row-time")).toBeNull();
  expect(host.querySelector(".row-side")?.classList.contains("with-time")).toBe(false);
  act(() => render(<AppContext.Provider value={context}>
    <SessionRow session={session} now={1_600_060_000_000} showTime onOpen={() => {}} />
  </AppContext.Provider>, host));
  expect(host.querySelector(".row-time")?.textContent).toBeTruthy();
  expect(host.querySelector(".row-side")?.classList.contains("with-time")).toBe(true);
});

it("moves the model control inside the composer only while focused", () => {
  const host = mount(<Composer t={(zh) => zh} language="zh" generating={false} disabled={false}
    onSend={() => {}} onInterrupt={() => {}} chip={{ label: "model", onClick: () => {} }} />);
  expect(host.querySelector(".model-chip")).toBeNull();
  expect(host.querySelector(".composer-add")).not.toBeNull();
  const area = host.querySelector("textarea")!;
  act(() => area.focus());
  expect(host.querySelector(".composer.expanded .model-chip")).not.toBeNull();
  expect(host.querySelector(".composer-actions .send-button")).not.toBeNull();
  expect(host.querySelector(".composer-disclaimer")?.textContent).toBe("内容由 AI 生成");
});

it("keeps theme changes pending until Save and cancels them without changing the setting", () => {
  const chosen: string[] = [];
  const value = {
    ...context,
    themeMode: "system",
    languagePreference: "system",
    setThemeMode: (mode: string) => chosen.push(`theme:${mode}`),
    setLanguagePreference: (choice: string) => chosen.push(`language:${choice}`),
  } as AppContextValue;
  const host = document.createElement("div");
  document.body.append(host);
  hosts.push(host);
  act(() => render(<AppContext.Provider value={value}><AccountDrawer onClose={() => {}} /></AppContext.Provider>, host));
  const button = (label: string) => [...host.querySelectorAll("button")].find((node) => node.getAttribute("aria-label") === label || node.textContent === label)!;
  act(() => button("主题").click());
  act(() => button("黑曜石深色").click());
  expect(chosen).toEqual([]);
  act(() => button("关闭").click());
  expect(host.querySelector('[aria-label="外观与主题"]')).toBeNull();
  act(() => button("主题").click());
  expect(host.querySelector('[aria-label="跟随系统"]')?.getAttribute("aria-checked")).toBe("true");
  act(() => button("黑曜石深色").click());
  act(() => { window.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape" })); });
  expect(chosen).toEqual([]);
  act(() => button("主题").click());
  act(() => host.querySelector<HTMLElement>(".drawer-theme-scrim")!.click());
  expect(host.querySelector('[aria-label="外观与主题"]')).toBeNull();
  act(() => button("主题").click());
  act(() => button("温润浅色").click());
  act(() => button("保存").click());
  expect(chosen).toEqual(["theme:light"]);
});

it("keeps shared settings on the card page and commits a sheet choice only on Save", () => {
  const chosen: string[] = [];
  const value = {
    ...context,
    themeMode: "system",
    languagePreference: "system",
    setThemeMode: (mode: string) => chosen.push(`theme:${mode}`),
    setLanguagePreference: (choice: string) => chosen.push(`language:${choice}`),
    fontSize: "standard",
    setFontSize: (size: string) => chosen.push(`font:${size}`),
  } as AppContextValue;
  const host = document.createElement("div");
  document.body.append(host);
  hosts.push(host);
  act(() => render(<AppContext.Provider value={value}><AccountDrawer onClose={() => {}} /></AppContext.Provider>, host));
  const button = (label: string) => [...host.querySelectorAll("button")].find((node) => node.getAttribute("aria-label") === label || node.textContent === label)!;
  const sheet = (label: string) => host.querySelector(`[role="dialog"][aria-label="${label}"]`);
  const option = (label: string) => host.querySelector(`[role="dialog"] [role="radio"][aria-label="${label}"]`);
  // The gear and the settings layer are gone: the drawer stays one card page.
  expect(host.querySelector('.account-drawer')?.getAttribute("aria-label")).toBe("Hermes GO");
  expect(host.querySelector('button[aria-label="设置"]')).toBeNull();
  expect(host.querySelector('button[aria-label="返回"]')).toBeNull();
  // HG-171: the version tile is gone — it only repeated static versions and never changed.
  expect(host.querySelector('[aria-label="关于"]')).toBeNull();
  // Language: picking only moves the pending item; 当前使用 still marks the applied one.
  act(() => button("语言").click());
  expect(sheet("语言")).not.toBeNull();
  act(() => button("English").click());
  expect(chosen).toEqual([]);
  expect(option("English")?.getAttribute("aria-checked")).toBe("true");
  expect(option("跟随系统")?.getAttribute("aria-checked")).toBe("false");
  expect(option("跟随系统")?.textContent).toContain("当前使用");
  act(() => button("保存").click());
  expect(chosen).toEqual(["language:en"]);
  expect(sheet("语言")).toBeNull();
  // Font size: Escape cancels the pending choice without writing, and reopening resets it.
  act(() => button("字体大小").click());
  act(() => button("特大").click());
  expect(chosen).toEqual(["language:en"]);
  act(() => { window.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape" })); });
  expect(chosen).toEqual(["language:en"]);
  expect(sheet("字体大小")).toBeNull();
  act(() => button("字体大小").click());
  expect(option("标准")?.getAttribute("aria-checked")).toBe("true");
  act(() => button("特大").click());
  act(() => button("保存").click());
  expect(chosen).toEqual(["language:en", "font:xlarge"]);
  expect(sheet("字体大小")).toBeNull();
  expect(host.querySelector('.account-drawer')?.getAttribute("aria-label")).toBe("Hermes GO");
});

it("puts the Hermes GO account card above the remote node and opens the account page (HG-181)", () => {
  const value = {
    ...context,
    account: { id: "account-1", displayName: "芯芯", email: "person@example.com" },
    themeMode: "system",
    languagePreference: "system",
    setThemeMode: () => {},
    setLanguagePreference: () => {},
    fontSize: "standard",
    setFontSize: () => {},
  } as unknown as AppContextValue;
  const host = document.createElement("div");
  document.body.append(host);
  hosts.push(host);
  act(() => render(<AppContext.Provider value={value}><AccountDrawer onClose={() => {}} /></AppContext.Provider>, host));

  const card = host.querySelector<HTMLElement>(".drawer-account")!;
  expect(card).not.toBeNull();
  expect(card.querySelector(".drawer-account-copy strong")?.textContent).toBe("芯芯");
  expect(card.querySelector(".drawer-account-copy small")?.textContent).toBe("person@example.com");
  // The card sits directly under the title, above the remote-node card (Android's identity card).
  const drawer = host.querySelector<HTMLElement>(".account-drawer")!;
  const order = [...drawer.querySelectorAll(".drawer-account, .drawer-device")].map((n) => n.className);
  expect(order[0]).toContain("drawer-account");
  expect(order[1]).toContain("drawer-device");
  // The old bottom account tile is gone.
  expect(host.querySelector(".drawer-card")).toBeNull();

  act(() => card.click());
  expect(location.pathname).toBe("/app/account");
  act(() => window.history.replaceState(null, "", "/"));
});

it("indicates a slow refresh of a loaded empty list without changing its title", async () => {
  vi.useFakeTimers();
  const visibility = vi.spyOn(document, "visibilityState", "get").mockReturnValue("visible");
  const pending: Array<(value: { sessions: [] }) => void> = [];
  const deviceApi = vi.fn(() => new Promise<{ sessions: [] }>(resolve => pending.push(resolve)));
  const value = {
    ...context,
    device: { deviceId: "preview", connector: { online: true } },
    client: { deviceApi: (_id: string, _method: string, path: string) =>
      path.startsWith("profiles/sessions?") ? deviceApi() : Promise.resolve({}) },
    setListSearchSeed: () => {},
    listSearchSeed: null,
    sessions: [],
    needsYou: new Set(),
    inbox: initialInbox,
    isPinned: () => false,
    collapsed: new Set(),
    listSegment: "chats",
    setSessions: () => {},
  } as unknown as AppContextValue;
  const host = document.createElement("div");
  document.body.append(host);
  const progress = () => host.querySelector('[role="progressbar"][aria-label="正在更新会话"]');
  const settle = async () => {
    pending.shift()!({ sessions: [] });
    await vi.advanceTimersByTimeAsync(0);
  };
  try {
    await act(async () => render(<AppContext.Provider value={value}><SessionList /></AppContext.Provider>, host));
    await act(async () => { await vi.advanceTimersByTimeAsync(300); });
    expect(progress()).toBeNull();
    await act(settle);

    const reveal = () => document.dispatchEvent(new Event("visibilitychange"));
    await act(async () => { reveal(); });
    expect(deviceApi).toHaveBeenCalledTimes(2);
    await act(async () => { await vi.advanceTimersByTimeAsync(249); });
    expect(progress()).toBeNull();
    await act(async () => { await vi.advanceTimersByTimeAsync(1); });
    expect(progress()).not.toBeNull();
    expect(host.querySelector("h1")?.textContent).toBe("会话");
    await act(settle);
    expect(progress()).toBeNull();

    await act(async () => { reveal(); await settle(); });
    await act(async () => { await vi.advanceTimersByTimeAsync(300); });
    expect(progress()).toBeNull();
    expect(deviceApi).toHaveBeenCalledTimes(3);

    act(() => render(null, host));
    const cached = { ...value, hasSessionListResult: true };
    await act(async () => render(<AppContext.Provider value={cached}><SessionList /></AppContext.Provider>, host));
    await act(async () => { await vi.advanceTimersByTimeAsync(250); });
    expect(progress()).not.toBeNull();
    await act(settle);
    expect(progress()).toBeNull();
  } finally {
    act(() => render(null, host));
    host.remove();
    visibility.mockRestore();
    vi.useRealTimers();
  }
});

it("opens the drawer from a menu glyph and overflows with vertical dots in the list top bar", () => {
  // HG-170: Web has no profile switching, so the account-initial block is gone — the left slot is a
  // chrome-tone menu glyph — and the overflow is the Android-style ⋮, not the wide ⋯.
  const value = {
    ...context,
    client: {} as never,
    sessions: [],
    needsYou: new Set<string>(),
    inbox: initialInbox,
    isPinned: () => false,
    collapsed: new Set<string>(),
    toggleGroup: () => {},
    projectFilter: null,
    setProjectFilter: () => {},
    listSegment: "chats",
    setListSegment: () => {},
    setSessions: () => {},
    listSearchSeed: null,
    setListSearchSeed: () => {},
    setChatSearchSeed: () => {},
  } as unknown as AppContextValue;
  const host = document.createElement("div");
  document.body.append(host);
  hosts.push(host);
  act(() => render(<AppContext.Provider value={value}><SessionList /></AppContext.Provider>, host));

  const trigger = host.querySelector<HTMLElement>("button.drawer-trigger")!;
  expect(trigger.getAttribute("aria-label")).toBe("打开侧边栏");
  expect(host.querySelector(".avatar-circle")).toBeNull();
  expect(trigger.textContent).toBe("");
  expect(trigger.querySelector("svg")).not.toBeNull();

  const dots = [...host.querySelectorAll('button[aria-label="更多"] circle')]
    .map((dot) => [dot.getAttribute("cx"), dot.getAttribute("cy")]);
  expect(dots).toEqual([["12", "5"], ["12", "12"], ["12", "19"]]);

  // HG-171: the new-chat FAB is list-page chrome; once the drawer covers the list it is gone.
  expect(host.querySelector(".fab")).not.toBeNull();
  act(() => host.querySelector<HTMLButtonElement>(".fab")!.click());
  expect(location.pathname).toBe("/app/new");
  act(() => window.history.replaceState(null, "", "/"));
  act(() => trigger.click());
  expect(host.querySelector(".account-drawer")).not.toBeNull();
  expect(host.querySelector(".fab")).toBeNull();
});

it("scrolls the list inside its own port and points the needs-you pill at that port (HG-173)", () => {
  // The document cannot scroll any more (styles.css: html/body are the frame), so a pill that
  // watched `window.scrollY` would never appear on the phone. It follows the list port instead,
  // and the top bar stays outside that port so nothing can pull it down with the rows.
  const base = {
    ...context,
    client: {} as never,
    sessions: [],
    needsYou: new Set<string>(),
    inbox: initialInbox,
    isPinned: () => false,
    collapsed: new Set<string>(),
    toggleGroup: () => {},
    projectFilter: null,
    setProjectFilter: () => {},
    listSegment: "chats",
    setListSegment: () => {},
    setSessions: () => {},
    listSearchSeed: null,
    setListSearchSeed: () => {},
    setChatSearchSeed: () => {},
  } as unknown as AppContextValue;

  const host = document.createElement("div");
  document.body.append(host);
  hosts.push(host);
  const draw = (value: AppContextValue) =>
    act(() => render(<AppContext.Provider value={value}><SessionList /></AppContext.Provider>, host));
  draw(base);

  const port = host.querySelector<HTMLElement>(".page-scroll")!;
  expect(port).not.toBeNull();
  expect(port.querySelector("main.content")).not.toBeNull();
  expect(host.querySelector(".page.list-page > .topbar")).not.toBeNull();

  // Reading far down the list, something new needs you: the pill appears…
  port.scrollTop = 200;
  draw({ ...base, needsYou: new Set(["s1"]) } as unknown as AppContextValue);
  expect(host.querySelector(".reveal-pill")?.textContent).toContain("1 个会话需要处理");

  // …and it clears off the port's own scroll event, not the window's.
  port.scrollTop = 0;
  act(() => { port.dispatchEvent(new Event("scroll")); });
  expect(host.querySelector(".reveal-pill")).toBeNull();
});
