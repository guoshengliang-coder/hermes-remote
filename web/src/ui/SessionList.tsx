import { changeSendFeedback, mergeSendFeedback, observeSendFeedback, readSendFeedback } from "../chat/sendListFeedback";
import { listSendRows, observeSendJournal, type SendListRow } from "../chat/sendJournal";
import { RoleSheet } from "./RoleSheet";
import { roleIncluded, toggleRole } from "../app/roleFilter";
import { loadProfileSessionPages } from "../app/profileSessionPages";
import { conversationScope } from "../app/conversationMemory";
import { inboxKey } from "../app/inbox";
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "preact/hooks";
import { useListReturn } from "../app/useListReturn";
import { useStartupPage } from "../startup/readiness";
import { BackClose } from "../app/useBackClose";
import { botSections, botSourceLabel, botStatusLine } from "../app/bots";
import { DRAFT_CHANGED, draftKey, hasDraft } from "../app/drafts";
import { toAppError } from "../app/failures";
import { groupSessions, type GroupId } from "../app/grouping";
import { createListRefresher, type ListRefresher } from "../app/listRefresh";
import { defaultProjectPath } from "../app/localPrefs";
import { useProfileNames, useProfilePreferences } from "../app/profilePreferences";
import { explicitProfile } from "../app/profile";
import { watchPinChanges } from "../app/listRefresh";
import { LegacyPinImport } from "./LegacyPinImport";
import { pinToken } from "../app/pins";
import { deriveProjects, disambiguatedLabels, inProject, basename } from "../app/projects";
import { navigate } from "../app/router";
import { rowView } from "../app/rowStatus";
import { isBotSession, isListable } from "../app/sources";
import { useApp } from "../app/store";
import { useWorkspace } from "../app/workspace";
import { appError, type AppError } from "../errors";
import type { SessionListItem } from "../hermes/types";
import { ErrorNotice } from "./ErrorNotice";
import { AccountDrawer } from "./AccountDrawer";
import { HealthStrip } from "./HealthStrip";
import { ArchiveIcon, RoleFilterIcon, BotIcon, ChatIcon, CheckIcon, ChevronIcon, ChevronUpIcon, CloseIcon, FolderIcon, MenuIcon, MoreVerticalIcon, PlusIcon, SearchIcon } from "./icons";
import { SearchView } from "./SearchView";
import { SessionActionSheet } from "./SessionActions";
import { SessionRow } from "./SessionRow";

// Session list (DESIGN §5.2 / §5.16 / §5.21, Android SessionsScreen): segments 会话 / 机器人 (only
// when there are bot conversations), groups needs-you → pinned → today → yesterday → last 7 days →
// older (each header collapses), rows with status line and trailing indicator, a reveal pill when
// something new needs you above the fold, search in the top bar, project filter and archive in the
// "more" menu, a health strip when the Relay or the Mac's Hermes is unwell, and the neutral FAB.

const GROUP_LABEL: Record<GroupId, [string, string]> = {
  "needs-you": ["需要你处理", "Needs you"],
  pinned: ["已置顶", "Pinned"],
  today: ["今天", "Today"],
  yesterday: ["昨天", "Yesterday"],
  recent: ["前 7 天", "Previous 7 days"],
  older: ["更早", "Earlier"],
};

const listRequests = new WeakMap<ReturnType<typeof useApp>["client"], Map<string, { promise: Promise<SessionListItem[]>; controller: AbortController }>>();
/** A failed cold attempt must not lend a hung single-flight request to its retry. */
export function cancelSessionLoads(client: ReturnType<typeof useApp>["client"]) {
  const requests = listRequests.get(client);
  if (!requests) return;
  for (const request of requests.values()) request.controller.abort();
  requests.clear();
}
export function loadSessions(
  client: ReturnType<typeof useApp>["client"],
  deviceId: string,
  { afterMutation = false } = {},
): Promise<SessionListItem[]> {
  let requests = listRequests.get(client);
  if (!requests) { requests = new Map(); listRequests.set(client, requests); }
  const pending = requests.get(deviceId);
  if (pending) {
    if (!afterMutation) return pending.promise;
    const fresh = () => {
      pending.controller.signal.throwIfAborted();
      return loadSessions(client, deviceId);
    };
    return pending.promise.then(fresh, fresh);
  }
  const controller = new AbortController();
  const promise = loadProfileSessionPages(client, deviceId, controller.signal).finally(() => {
    if (requests!.get(deviceId)?.promise === promise) requests!.delete(deviceId);
  });
  requests.set(deviceId, { promise, controller });
  return promise;
}
function GroupHeader({ id, label, count, folded, onToggle }: { id: string; label: string; count: number; folded: boolean; onToggle: () => void }) {
  return (
    <h2 class="group-heading">
      <button type="button" class={`group-header group-header-${id}`} aria-expanded={!folded} onClick={onToggle}>
        <span class="pillar" aria-hidden="true" />
        <span class="group-label">{label}</span>
        <span class="group-count mono">{count}</span>
        <ChevronIcon open={!folded} />
      </button>
    </h2>
  );
}

export function SessionList() {
  const app = useApp();
  const prefs = useProfilePreferences();
  const names = useProfileNames().filter(name => !prefs.hidden(name));
  const [profileFilter, setProfileFilter] = useState<string[] | null>(null);
  const [roleFilterOpen, setRoleFilterOpen] = useState(false);
  useLayoutEffect(() => { setProfileFilter(null); setRoleFilterOpen(false); }, [app.account?.id, app.device?.deviceId]);
  const visibleSessions = useMemo(() => app.sessions.filter(s => !prefs.hidden(explicitProfile(s) ?? "default")), [app.sessions, prefs.hidden]);
  const { t, language, device, client } = app;
  const sendOwner = JSON.stringify([app.account?.id, device?.deviceId]);
  const [sendSnapshot, setSendSnapshot] = useState<{ owner: string; rows: SendListRow[] }>();
  const sendRows = sendSnapshot?.owner === sendOwner ? sendSnapshot.rows : [];
  useEffect(() => {
    const account = app.account?.id;
    const mac = device?.deviceId;
    if (!account || !mac) return;
    let revision = 0;
    const refresh = () => {
      const requested = ++revision;
      void listSendRows(account, mac).then(rows => { if (revision === requested) setSendSnapshot({ owner: sendOwner, rows }); }, () => {});
    };
    const stop = observeSendJournal(refresh);
    refresh();
    return () => { revision++; stop(); };
  }, [sendOwner]);
  const paneActive = useWorkspace().listVisible !== false;
  const listReturn = useListReturn(`sessions:${device?.deviceId}`, { searching: false, query: "", botFolded: [] as string[] });
  const initialListReady = app.hasSessionListResult ?? app.sessions.length > 0;
  const [loading, setLoading] = useState(!initialListReady);
  const disposed = useRef(false);
  const [busy, setBusy] = useState(false);
  const [hasListResult, setHasListResult] = useState(initialListReady);
  const [showRefreshProgress, setShowRefreshProgress] = useState(false);
  const warmRefresh = busy && hasListResult && paneActive;
  useEffect(() => {
    if (!warmRefresh) {
      setShowRefreshProgress(false);
      return;
    }
    const timer = setTimeout(() => setShowRefreshProgress(true), 250);
    return () => clearTimeout(timer);
  }, [warmRefresh]);
  const [error, setError] = useState<AppError | null>(null);
  useStartupPage("list", !loading, error);
  const [menuOpen, setMenuOpen] = useState(false);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [searching, setSearching] = useState(listReturn.initial.searching);
  const [query, setQuery] = useState(listReturn.initial.query);
  const [submitNonce, setSubmitNonce] = useState(0);
  const [now, setNow] = useState(Date.now());
  const [projectsOpen, setProjectsOpen] = useState(false);
  const [botFolded, setBotFolded] = useState<ReadonlySet<string>>(new Set(listReturn.initial.botFolded));
  const [reveal, setReveal] = useState(0);
  const [actionFor, setActionFor] = useState<SessionListItem | null>(null);
  const [draftVersion, setDraftVersion] = useState(0);
  useEffect(() => {
    const changed = () => setDraftVersion(value => value + 1);
    window.addEventListener(DRAFT_CHANGED, changed);
    return () => window.removeEventListener(DRAFT_CHANGED, changed);
  }, []);
  useEffect(() => {
    if (!paneActive) { setMenuOpen(false); setRoleFilterOpen(false); setDrawerOpen(false); setProjectsOpen(false); setActionFor(null); }
  }, [paneActive]);
  const searchRef = useRef<HTMLInputElement>(null);
  /** The list's own scroll port: the page frame never scrolls (HG-173). */
  const scrollPort = listReturn.port;
  useLayoutEffect(() => {
    listReturn.remember({ searching, query, botFolded: [...botFolded] });
    listReturn.restore();
  });
  const deviceId = device?.deviceId ?? null;
  const offline = !hasListResult && device?.connector?.online === false;
  const filter = app.projectFilter;
  const defaultProject = deviceId ? defaultProjectPath(deviceId) : null;

  async function refresh() {
    if (!deviceId) return;
    try {
      const rows = await loadSessions(client, deviceId);
      if (disposed.current) return;
      setError(null);
      app.setSessions(rows);
      setHasListResult(true);
      setNow(Date.now());
    } catch (e) {
      if (disposed.current) return;
      setError(toAppError(e, "device"));
    } finally {
      if (!disposed.current) setLoading(false);
    }
  }

  // Every list request goes through one single-flight refresher (HG-104, app/listRefresh.ts).
  const refreshRef = useRef(refresh);
  refreshRef.current = refresh;
  const refresher = useRef<ListRefresher | null>(null);

  useEffect(() => {
    disposed.current = false;
    const scheduler = createListRefresher(() => refreshRef.current(), { onBusyChange: setBusy });
    refresher.current = scheduler;
    scheduler.now();
    const onVisible = () => {
      if (document.visibilityState === "visible") scheduler.now();
    };
    document.addEventListener("visibilitychange", onVisible);
    const tick = setInterval(() => setNow(Date.now()), 60_000);
    return () => {
      disposed.current = true;
      scheduler.dispose();
      if (refresher.current === scheduler) refresher.current = null;
      document.removeEventListener("visibilitychange", onVisible);
      clearInterval(tick);
    };
  }, [deviceId]);

  useEffect(() => {
    if (paneActive && deviceId) return watchPinChanges(() => refresher.current?.now(true), !!error);
  }, [paneActive, deviceId, !!error]);

  const previouslyVisible = useRef(paneActive);
  useEffect(() => {
    if (paneActive && !previouslyVisible.current && document.visibilityState === "visible") {
      refresher.current?.now(true);
    }
    previouslyVisible.current = paneActive;
  }, [paneActive]);

  // A lifecycle event usually means the list moved (new title, new activity): refetch, debounced —
  // the cursor can move on every inbox poll.
  useEffect(() => {
    if (app.inbox.primed) refresher.current?.soon();
  }, [app.inbox.cursor]);

  useEffect(() => {
    if (searching && paneActive) searchRef.current?.focus();
  }, [searching]);

  // Arrived from a chat's "search all chats": open the search with that query.
  useEffect(() => {
    if (app.listSearchSeed === null) return;
    setQuery(app.listSearchSeed);
    setSearching(true);
    app.setListSearchSeed(null);
  }, [app.listSearchSeed]);

  // Something new needs you while the reader is scrolled away from the top: a pill, not a jump
  // (DESIGN §5.2 keep-item, Android NeedsYouReveal). Near the top it is simply visible. The
  // distance is the list port's, not the window's: the document cannot scroll any more (HG-173).
  const seenNeedsYou = useRef<ReadonlySet<string>>(app.needsYou);
  useEffect(() => {
    const added = [...app.needsYou].filter((id) => !seenNeedsYou.current.has(id)).length;
    seenNeedsYou.current = app.needsYou;
    if (added && (scrollPort.current?.scrollTop ?? 0) > 120) setReveal((n) => n + added);
  }, [app.needsYou]);
  useEffect(() => {
    if (!reveal) return;
    const port = scrollPort.current;
    if (!port) return;
    const onScroll = () => port.scrollTop < 40 && setReveal(0);
    port.addEventListener("scroll", onScroll, { passive: true });
    return () => port.removeEventListener("scroll", onScroll);
  }, [reveal]);

  const listable = useMemo(() => visibleSessions.filter((s) => isListable(s) && !isBotSession(s) && (profileFilter === null || roleIncluded(profileFilter, names, explicitProfile(s)))), [visibleSessions, profileFilter, names.join("\0")]);
  const bots = useMemo(() => botSections(visibleSessions), [visibleSessions]);
  const showBots = bots.length > 0;
  const segment = showBots ? app.listSegment : "chats";

  const rows = useMemo(() => {
    // A session waiting on the user but not in the loaded page still gets a row.
    const known = new Set(app.sessions.map((s) => inboxKey(s.id, explicitProfile(s))));
    const extra: SessionListItem[] = [];
    for (const id of app.needsYou) {
      if (known.has(id)) continue;
      const entry = app.inbox.latest[id];
      if (!entry?.profile || prefs.hidden(entry.profile) || (profileFilter !== null && !roleIncluded(profileFilter, names, entry.profile))) continue;
      extra.push({ id: entry.storedSessionId, profile: entry.profile, title: entry?.title ?? null, last_active: entry ? entry.occurredAtMs / 1000 : null });
    }
    return [...extra, ...listable];
  }, [listable, app.needsYou, app.inbox.latest, prefs.hasHidden, profileFilter]);

  const projects = useMemo(() => names.flatMap(profile => deriveProjects(listable.filter(row => explicitProfile(row) === profile))
    .map(project => ({ ...project, profile }))), [listable, names.join("\0")]);
  const projectLabels = useMemo(() => disambiguatedLabels(projects), [projects]);
  const shown = useMemo(() => (filter ? rows.filter((r) => app.needsYou.has(inboxKey(r.id, explicitProfile(r))) || (inProject(r, filter.path) && (!filter.profile || explicitProfile(r) === filter.profile))) : rows), [rows, filter, app.needsYou]);
  const [feedbackRevision, refreshFeedback] = useState(0);
  useLayoutEffect(() => observeSendFeedback(() => refreshFeedback(value => value + 1)), []);
  const feedback = useMemo(() => readSendFeedback(app.account?.id, deviceId ?? undefined), [app.account?.id, deviceId, feedbackRevision]);
  const projection = useMemo(() => mergeSendFeedback(shown, feedback.filter(entry =>
    !prefs.hidden(entry.profile) && (profileFilter === null || roleIncluded(profileFilter, names, entry.profile)) &&
    (!filter || (filter.profile === entry.profile && (filter.path === entry.cwd ||
      shown.some(row => row.id === entry.sessionId && explicitProfile(row) === entry.profile)))),
  )), [shown, feedback, profileFilter, names.join("\0"), filter, prefs.hidden]);
  useEffect(() => {
    for (const id of projection.caughtUp) {
      changeSendFeedback(id, { synchronized: true });
    }
  }, [projection]);
  const groups = useMemo(() => groupSessions(projection.sessions, app.needsYou, now, app.isPinned), [projection, app.needsYou, now, app.isPinned]);
  const lastPinReveal = useRef(app.pinReveal);
  useLayoutEffect(() => {
    const target = app.pinReveal;
    if (!target || lastPinReveal.current === target) return;
    const group = groups.find(g => g.sessions.some(row => pinToken(row) === target.token));
    if (paneActive && group && app.collapsed.has(group.id)) {
      app.toggleGroup(group.id);
      return;
    }
    lastPinReveal.current = target;
    if (!paneActive || !group) return;
    const index = group.sessions.findIndex(row => pinToken(row) === target.token);
    scrollPort.current?.querySelectorAll(`.group-${group.id} .session-row`)[index]?.scrollIntoView?.({ block: "nearest" });
  }, [app.pinReveal, app.collapsed, paneActive, groups]);

  const drafts = useMemo(() => new Set(visibleSessions.filter(row => {
    if (!deviceId) return false;
    const owner = explicitProfile(row);
    return hasDraft(draftKey(deviceId, row.id, conversationScope(app.account?.id, deviceId, owner, row.id)));
  }).map(row => inboxKey(row.id, explicitProfile(row)))), [deviceId, app.account?.id, visibleSessions, draftVersion]);
  const noFolderLabel = t("未指定文件夹", "No folder");
  const projectName = (path: string | null, fallback: string) =>
    path === null ? noFolderLabel : defaultProject && path === defaultProject ? t("默认项目", "Default project") : (projectLabels.get(path) ?? fallback);

  function open(id: string, inChatQuery: string | null = null, profile?: string | null) {
    app.setChatSearchSeed(inChatQuery);
    navigate({ name: "chat", sessionId: id, profile: profile ?? undefined });
  }

  function closeSearch() {
    setSearching(false);
    setQuery("");
  }

  return (
    <div class="page list-page">
      {paneActive && device && !offline && !error && !app.pinBusy && app.importPins &&
        <LegacyPinImport key={sendOwner} rows={visibleSessions} device={device} apply={app.importPins} />}
      <header class="topbar">
        {searching ? <BackClose onClose={closeSearch} active={paneActive} /> : null}
        {searching ? (
          <div class="topbar-row search-row">
            <button type="button" class="icon-button" aria-label={t("关闭搜索", "Close search")} onClick={closeSearch}>
              <CloseIcon />
            </button>
            <input
              ref={searchRef}
              class="search-input"
              type="search"
              enterkeyhint="search"
              value={query}
              placeholder={t("搜索会话与消息…", "Search chats and messages…")}
              onInput={(e) => setQuery((e.target as HTMLInputElement).value)}
              onKeyDown={(e) => {
                if (e.key === "Enter") setSubmitNonce((n) => n + 1);
              }}
            />
          </div>
        ) : (
          <div class="topbar-row">
            <button type="button" class="icon-button drawer-trigger" aria-label={t("打开侧边栏", "Open sidebar")} aria-expanded={drawerOpen} onClick={() => setDrawerOpen(true)}>
              {names.length ? names.slice(0,3).map(name => <span class="profile-initial" key={name}>{prefs.label(name).slice(0,1)}</span>) : <MenuIcon />}
            </button>
            <span class="topbar-spacer" />
            <h1 class="topbar-title">{t("会话", "Chats")}</h1>

            <button type="button" class="icon-button" aria-label={t("搜索", "Search")} onClick={() => setSearching(true)}>
              <SearchIcon />
            </button>
            <button type="button" class="icon-button" aria-label={t("更多", "More")} aria-expanded={menuOpen} onClick={() => setMenuOpen(!menuOpen)}>
              <MoreVerticalIcon />
            </button>
          </div>
        )}
        {menuOpen ? (
          <>
            <BackClose onClose={() => setMenuOpen(false)} />
            <div class="menu-scrim" onClick={() => setMenuOpen(false)} />
            <div class="menu" role="menu">
            {names.length > 1 && <button type="button" role="menuitem" class="menu-item with-icon"
              onClick={() => { setMenuOpen(false); setRoleFilterOpen(true); }}><RoleFilterIcon size={18}/>{t("筛选角色", "Filter by role")}</button>}
              <button type="button" role="menuitem" class="menu-item with-icon" onClick={() => { setMenuOpen(false); setProjectsOpen(true); }}>
                <FolderIcon size={18} />
                {t("按项目查看", "View by project")}
              </button>
              <button type="button" role="menuitem" class="menu-item with-icon" onClick={() => { setMenuOpen(false); navigate({ name: "archived" }); }}>
                <ArchiveIcon size={18} />
                {t("已归档", "Archived")}
              </button>
            </div>
          </>
        ) : null}
        {roleFilterOpen && <RoleSheet names={names} label={name => prefs.display(name, names)} title={t("筛选角色", "Filter by role")}
          closeLabel={t("关闭", "Close")} multiple selected={name => roleIncluded(profileFilter, names, name)}
          allLabel={t("全部角色", "All roles")} onAll={() => setProfileFilter(null)}
          onToggle={name => setProfileFilter(previous => toggleRole(previous, names, name))} onClose={() => setRoleFilterOpen(false)}/>}
        {drawerOpen ? <AccountDrawer onClose={() => setDrawerOpen(false)} /> : null}
        {!searching && showBots ? (
          <div class="segments" role="tablist">
            <button type="button" role="tab" class={`segment${segment === "chats" ? " selected" : ""}`} aria-selected={segment === "chats"} onClick={() => app.setListSegment("chats")}>
              <ChatIcon size={18} />
              {t("会话", "Chats")}
            </button>
            <button type="button" role="tab" class={`segment${segment === "bots" ? " selected" : ""}`} aria-selected={segment === "bots"} onClick={() => app.setListSegment("bots")}>
              <BotIcon size={18} />
              {t("机器人", "Bots")}
            </button>
          </div>
        ) : null}
        {filter && !searching && segment === "chats" ? (
          <div class="filter-bar">
            <span class="filter-chip mono">
              <FolderIcon size={14} />
              <span class="filter-label">{filter.path === null ? noFolderLabel : filter.label}</span>
              <button type="button" class="filter-clear" aria-label={t("显示全部会话", "Show all conversations")} onClick={() => app.setProjectFilter(null)}>
                <CloseIcon size={14} />
              </button>
            </span>
          </div>
        ) : null}
        {!searching && segment === "chats"
          ? warmRefresh && showRefreshProgress && <div class="top-progress" role="progressbar" aria-label={t("正在更新会话", "Updating chats")} />
          : busy && app.sessions.length > 0 && <div class="top-progress" aria-hidden="true" />}
      </header>
      <div class="page-scroll" ref={scrollPort}>
        <main class="content">
          {!searching ? <HealthStrip /> : null}
          {error && app.sessions.length > 0 && !offline ? <ErrorNotice error={error} language={language} onRetry={() => refresher.current?.now()} variant="banner" /> : null}
          {offline ? <ErrorNotice error={appError("HR-CONN-005")} language={language} onRetry={() => refresher.current?.now()} variant="banner" /> : null}
          {!searching && segment === "chats" ? sendRows.filter((row, index) =>
            !prefs.hidden(row.profile) && (profileFilter === null || roleIncluded(profileFilter, names, row.profile)) &&
            (!filter || (filter.profile === row.profile && filter.path === row.cwd)) &&
            !feedback.some(entry => entry.id === row.id) &&
            !visibleSessions.some(session => session.id === row.sessionId && explicitProfile(session) === row.profile && isListable(session)) &&
            sendRows.findIndex(other => other.profile === row.profile && other.sessionId === row.sessionId) === index,
          ).map(row => (
            <button type="button" key={row.id} class="session-row" onClick={() => {
              if (row.sessionId) open(row.sessionId, null, row.profile);
              else {
                app.setProjectFilter(row.cwd === null ? null : { path: row.cwd, profile: row.profile, label: basename(row.cwd) });
                navigate({ name: "new", profile: row.profile });
              }
            }}>
              <span class="row-main">
                <span class="row-title">{row.text.trim().split("\n")[0]?.slice(0, 80) || t("新会话", "New chat")}</span>
                <span class="row-sub">{row.phase === "failed" ? t("未发送", "Not sent") : row.phase === "unknown"
                  ? t("投递结果未知", "Delivery unknown") : t("待确认发送状态", "Send status pending")}</span>
              </span>
            </button>
          )) : null}
          {searching ? (
            <SearchView
              query={query}
              submitNonce={submitNonce}
              defaultProject={defaultProject}
              onOpen={open}
              onPickRecent={(q) => {
                setQuery(q);
                setSubmitNonce((n) => n + 1);
              }}
            />
          ) : segment === "bots" ? (
            <>
              {bots.map((section) => {
                const folded = botFolded.has(section.source);
                return (
                  <section class="group group-channel" key={section.source}>
                    <GroupHeader
                      id="channel"
                      label={botSourceLabel(section.source)}
                      count={section.sessions.length}
                      folded={folded}
                      onToggle={() =>
                        setBotFolded((prev) => {
                          const next = new Set(prev);
                          if (!next.delete(section.source)) next.add(section.source);
                          return next;
                        })
                      }
                    />
                    {folded
                      ? null
                      : section.sessions.map((s) => (
                          <SessionRow key={pinToken(s)} session={s} now={now} pinned={app.isPinned(s)} bot={{ statusLine: botStatusLine(s, now, language) }} onOpen={() => open(s.id, null, explicitProfile(s))} onLongPress={() => setActionFor(s)} />
                        ))}
                  </section>
                );
              })}
            </>
          ) : (
            <>
              {error && !app.sessions.length ? <ErrorNotice error={error} language={language} onRetry={() => refresher.current?.now()} /> : null}
              {loading && !error ? <div class="center-spinner"><span class="spinner" /></div> : null}
              {!loading && !error && groups.length === 0 ? (
                <div class="empty-state">
                  <p class="empty-line">
                    {filter ? t("这个项目里没有会话，点右下角在这里新建", "No conversations in this project — start one below") : t("暂无会话", "No sessions yet")}
                  </p>
                  {!filter ? <p class="empty-sub">{t("点击右下角的加号开始对话。", "Tap + at the bottom right to start chatting.")}</p> : null}
                </div>
              ) : null}
              {groups.map((group) => {
                const folded = app.collapsed.has(group.id);
                return (
                  <section class={`group group-${group.id}`} key={group.id}>
                    <GroupHeader id={group.id} label={language === "en" ? GROUP_LABEL[group.id][1] : GROUP_LABEL[group.id][0]} count={group.sessions.length} folded={folded} onToggle={() => app.toggleGroup(group.id)} />
                    {folded
                      ? null
                      : group.sessions.map((session) => {
                        const sending = projection.byRow.get(session);
                        const runtime = rowView(inboxKey(session.id, explicitProfile(session)), app.inbox, app.needsYou);
                        return (
                          <SessionRow
                            key={feedback.find(entry => entry.newRow && entry.profile === explicitProfile(session) &&
                              (entry.sessionId ?? entry.id) === session.id)?.id ?? pinToken(session)}
                            session={session}
                            now={now}
                            view={sending && !sending.accepted && runtime.trailing !== "spinner" && runtime.trailing !== "waiting"
                              ? { ...runtime, status: { zh: "正在发送…", en: "Sending…", paint: "running" }, trailing: "spinner" }
                              : runtime}
                            pinned={app.isPinned(session)}
                            draft={drafts.has(inboxKey(session.id, explicitProfile(session)))}
                            inProject={Boolean(filter)}
                            defaultProject={defaultProject}
                            onOpen={() => {
                              if (sending && !sending.sessionId) {
                                app.setProjectFilter(sending.cwd === null ? null : { path: sending.cwd, profile: sending.profile, label: basename(sending.cwd) });
                                navigate({ name: "new", profile: sending.profile });
                              } else open(session.id, null, explicitProfile(session));
                            }}
                            onLongPress={sending && !app.sessions.some(row => row.id === session.id) ? undefined : app.needsYou.has(inboxKey(session.id, explicitProfile(session))) && !app.sessions.some((s) => s.id === session.id) ? undefined : () => setActionFor(session)}
                          />
                        ); })}
                  </section>
                );
              })}
            </>
          )}
        </main>
      </div>
      {reveal && !searching ? (
        <button
          type="button"
          class="reveal-pill"
          onClick={() => {
            scrollPort.current?.scrollTo({ top: 0, behavior: "smooth" });
            setReveal(0);
          }}
        >
          <ChevronUpIcon size={16} />
          {t(`${reveal} 个会话需要处理`, `${reveal} need${reveal === 1 ? "s" : ""} you`)}
        </button>
      ) : null}
      {segment === "chats" && !searching && !drawerOpen ? (
        <button
          type="button"
          class="fab"
          aria-label={filter?.path ? t(`在 ${filter.label} 中新建会话`, `New chat in ${filter.label}`) : t("新会话", "New chat")}
          onClick={() => navigate({ name: "new" })}
        >
          <PlusIcon size={24} />
        </button>
      ) : null}
      {actionFor ? (
        <SessionActionSheet
          session={actionFor}
          busy={rowView(inboxKey(actionFor.id, explicitProfile(actionFor)), app.inbox, app.needsYou).trailing === "spinner"}
          onClose={() => setActionFor(null)}
        />
      ) : null}
      {projectsOpen ? (
        <>
          <div class="sheet-scrim" onClick={() => setProjectsOpen(false)} />
          <div class="picker-sheet" role="dialog" aria-modal="true" aria-label={t("按项目查看", "View by project")}>
            <div class="sheet-grip" aria-hidden="true" />
            <div class="picker-head">
              <h2 class="picker-title">{t("按项目查看", "View by project")}</h2>
              <button type="button" class="icon-button" aria-label={t("关闭", "Close")} onClick={() => setProjectsOpen(false)}>
                <CloseIcon />
              </button>
            </div>
            <div class="picker-list">
              <button
                type="button"
                class={`picker-row${filter ? "" : " selected"}`}
                aria-pressed={!filter}
                onClick={() => {
                  app.setProjectFilter(null);
                  setProjectsOpen(false);
                }}
              >
                <span class="picker-text">
                  <span class="picker-name">{t("全部会话", "All conversations")}</span>
                </span>
                <span class="picker-count mono">{listable.filter((s) => !s.archived).length}</span>
                <span class="picker-check">{filter ? null : <CheckIcon size={18} />}</span>
              </button>
              {projects.map((project) => {
                const selected = filter !== null && filter.path === project.path && filter.profile === project.profile;
                const label = projectName(project.path, project.label);
                return (
                  <button
                    type="button"
                    class={`picker-row${selected ? " selected" : ""}`}
                    aria-pressed={selected}
                    key={`${project.profile}:${project.path ?? "__no_folder__"}`}
                    onClick={() => {
                      app.setProjectFilter({ path: project.path, label, profile: project.profile });
                      setProjectsOpen(false);
                    }}
                  >
                    <span class="picker-icon">
                      <FolderIcon size={18} />
                    </span>
                    <span class="picker-text">
                      <span class="picker-name">{label} · {prefs.display(project.profile, names)}</span>
                      {project.path ? (
                        // rtl so a long path is cut at its start; <bdi> keeps the path itself ltr.
                        <span class="picker-path mono">
                          <bdi>{project.path}</bdi>
                        </span>
                      ) : null}
                    </span>
                    <span class="picker-count mono">{project.count}</span>
                    <span class="picker-check">{selected ? <CheckIcon size={18} /> : null}</span>
                  </button>
                );
              })}
            </div>
            <p class="picker-note">{t("项目按会话所在的文件夹整理，只能在 Android 应用里管理。", "Projects follow each conversation's folder. Manage them in the Android app.")}</p>
          </div>
        </>
      ) : null}
    </div>
  );
}
