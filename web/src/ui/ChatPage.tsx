import { changeSendFeedback, publishSendFeedback } from "../chat/sendListFeedback";
import { finishSend, listSends, restoreSendAttachments, stageSend, updateSend, type SendPhase } from "../chat/sendJournal";
import { closeChatPage, detachChatPage, trackChatPage, waitForDetachedSend } from "../chat/detachedSends";
import { RoleSheet } from "./RoleSheet";
import { deriveProjects, disambiguatedLabels } from "../app/projects";
import { inboxKey } from "../app/inbox";
import { Fragment } from "preact";
import { useStartupPage } from "../startup/readiness";
import { BackClose } from "../app/useBackClose";
import { useEffect, useLayoutEffect, useMemo, useReducer, useRef, useState } from "preact/hooks";
import { botNoticeSeen, botOriginLabel, botSendNoticeBody, botSendNoticeTitle, markBotNoticeSeen } from "../app/bots";
import { draftKey } from "../app/drafts";
import { defaultProjectPath, rememberDefaultProject } from "../app/localPrefs";
import { isDefaultProjectPath, projectLabelOfPath } from "../app/projects";
import { explicitProfile } from "../app/profile";
import type { VoiceDeliveryReceipt } from "../chat/voiceRecordings";
import { isBotSession } from "../app/sources";
import { currentRoute, navigate, pageSnapshotKey, returnFromChat } from "../app/router";
import { useApp } from "../app/store";
import type { PendingAttachment } from "../chat/attachments";
import { hasOpenQuestion, initialChatState, reduceChat, type ChatItem } from "../chat/model";
import { ChatSession, type BackgroundProcess } from "../chat/session";
import { followAfterScroll } from "../chat/followBottom";
import { usePromptHistory } from "../chat/usePromptHistory";
import { conversationArtifacts, type ConversationArtifact } from "../chat/artifacts";
import { ArtifactsSheet } from "./ArtifactsSheet";
import { ArtifactPreview } from "./ArtifactPreview";
import { currentTurnGroup, pillGroup, turnGroups, TURN_PILL_IDLE_HIDE_MS, TURN_PILL_LIST_MIN_GROUPS, type TurnGroup } from "../chat/turns";
import { chatDay, greetingForHour } from "../chat/transcript";
import { appError } from "../errors";
import type { AnswerPlan } from "../hermes/requests";
import { Composer } from "./Composer";
import { useProfileNames, useProfilePreferences } from "../app/profilePreferences";
import { ErrorNotice } from "./ErrorNotice";
import { Sheet, SheetAction } from "./Sheet";
import { SessionActionSheet } from "./SessionActions";
import { WorkspaceSubtitle } from "./WorkspaceSubtitle";
import { ModelSheet, modelChipLabel } from "./ModelSheet";
import { copyWithFeedback } from "./Markdown";
import { speechSupported, toggleSpeak } from "../chat/speech";
import { readableText } from "../markdown/render";
import { ChatSearchBar, PromptsSheet, searchHits, ShareSheet, SourceDialog, useSearchHighlights, useShareTranscript, UserMenuSheet } from "./ChatSheets";
import {
  ArchiveIcon,
  ArrowDownIcon,
  ArrowUpIcon,
  BackIcon,
  ChevronIcon,
  TerminalIcon,
  FolderIcon,
  FileIcon,
  ListIcon,
  MoreVerticalIcon,
  PinOutlineIcon,
  PlusIcon,
  RefreshIcon,
  SearchIcon,
  ShareIcon,
} from "./icons";
import { ImageEditor } from "./ImageEditor";
import { ImageViewer, type ViewerImage } from "./ImageViewer";
import { MessageView, RunningStatusLine, type MessageActions } from "./Message";
import { QuestionSheet } from "./QuestionSheet";
import { loadSessions } from "./SessionList";
import { followChatVisualViewport } from "./chatViewport";
import { useWorkspace } from "../app/workspace";
import { conversationScope, readConversationView, viewWriter } from "../app/conversationMemory";

// Chat page for /app/s/<storedSessionId> and /app/new. A new chat keeps the same page (and
// socket) when its first send gives it a durable id and the URL is replaced.


/** Within this distance of the top the next older history page is fetched (HG-104). */
const OLDER_TRIGGER_PX = 320;

/** The first turn on screen and where it sits: kept in place when content above it changes. */
interface ScrollAnchor {
  key: string;
  offset: number;
}
interface ChatView { anchor: ScrollAnchor | null; following: boolean; searchOpen: boolean; query: string; focus: number }

function readAnchor(el: HTMLElement): ScrollAnchor | null {
  const top = el.getBoundingClientRect().top;
  for (const node of el.querySelectorAll<HTMLElement>(".turn[data-key]")) {
    const box = node.getBoundingClientRect();
    if (box.bottom > top) return { key: node.dataset.key ?? "", offset: box.top - top };
  }
  return null;
}

function restoreAnchor(el: HTMLElement, anchor: ScrollAnchor | null) {
  if (!anchor?.key) return;
  const node = el.querySelector<HTMLElement>(`.turn[data-key="${CSS.escape(anchor.key)}"]`);
  if (!node) return;
  const delta = node.getBoundingClientRect().top - el.getBoundingClientRect().top - anchor.offset;
  if (Math.abs(delta) >= 1) el.scrollTop += delta;
}

export function ChatPage({ sessionId, profileHint }: { sessionId: string | null; profileHint?: string | null }) {
  const app = useApp();
  const { t, language, device, client } = app;
  const workspace = useWorkspace();
  const preferences = useProfilePreferences();
  const profileNames = useProfileNames();
  const [selected, setSelected] = useState(profileHint ?? "default");
  useLayoutEffect(() => {
    if (sessionId === null) setSelected(profileHint ?? "default");
  }, [sessionId, profileHint, device?.deviceId, app.account?.id]);
  const choices = profileNames.filter(name => !preferences.hidden(name));
  const newProfile = choices.includes(selected) ? selected : null;
  const accountName = newProfile ? preferences.label(newProfile) : null;
  const [state, dispatch] = useReducer(reduceChat, initialChatState);
  const stateRef = useRef(state);
  stateRef.current = state;
  const anchor = useRef<ScrollAnchor | null>(null);
  const page = useRef<HTMLDivElement>(null);
  useStartupPage(sessionId === null ? "new" : "chat", sessionId === null || state.historyLoaded, state.notice, page);
  const sessionRef = useRef<ChatSession | null>(null);
  const [storedId, setStoredId] = useState<string | null>(sessionId);
  const scroller = useRef<HTMLDivElement>(null);
  const stick = useRef(true);
  const pendingFiles = useRef(new Map<string, PendingAttachment[]>());
  const [viewer, setViewer] = useState<{ images: ViewerImage[]; index: number } | null>(null);
  // A pending image opened from the composer strip: preview first, 编辑 leads to the editor.
  const [pendingImage, setPendingImage] = useState<{ attachment: PendingAttachment; replace: (next: PendingAttachment) => void; remove: () => void; editing: boolean } | null>(null);
  const [menuOpen, setMenuOpen] = useState(false);
  const [atBottom, setAtBottom] = useState(true);
  const [searchOpen, setSearchOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState("");
  const [searchFocus, setSearchFocus] = useState(0);
  const [promptsOpen, setPromptsOpen] = useState(false);
  const [artifactsOpen, setArtifactsOpen] = useState(false);
  const [artifactPreview, setArtifactPreview] = useState<ConversationArtifact | null>(null);
  const [artifactContext, setArtifactContext] = useState(false);
  const artifactScroll = useRef(0);
  const artifactScope = useRef<string | null>(null);
  const [promptPosition, setPromptPosition] = useState<string | null | undefined>(undefined);
  const [shareOpen, setShareOpen] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [userMenu, setUserMenu] = useState<ChatItem | null>(null);
  const [sourceItem, setSourceItem] = useState<ChatItem | null>(null);
  const [seed, setSeed] = useState<{ text: string; nonce: number; append?: boolean; attachments?: PendingAttachment[] } | null>(null);
  const [botNotice, setBotNotice] = useState<{ text: string; attachments: PendingAttachment[]; onDelivered?: VoiceDeliveryReceipt } | null>(null);
  const creatingVoiceReceipts = useRef(new WeakMap<ChatSession, Set<VoiceDeliveryReceipt>>());
  // Web batch 4
  const [manage, setManage] = useState<"archive" | "move" | null>(null);
  const [modelOpen, setModelOpen] = useState(false);
  const [regenerateAfterSwitch, setRegenerateAfterSwitch] = useState(false);
  const [chosenModel, setChosenModel] = useState<{ model: string; provider: string } | null>(null);
  const [explicitModelOverride, setExplicitModelOverride] = useState(false);
  const [reasoning, setReasoning] = useState<string | null>(null);
  const [answerMenu, setAnswerMenu] = useState<ChatItem | null>(null);
  const [processes, setProcesses] = useState<BackgroundProcess[]>([]);
  const [processesOpen, setProcessesOpen] = useState(false);
  const [ownedElsewhere, setOwnedElsewhere] = useState(false);

  const ownedRow = (id: string | null) => app.sessions.find(row =>
    row.id === id && (profileHint == null || explicitProfile(row) === profileHint));
  const profile = sessionId === null ? newProfile : profileHint ?? explicitProfile(ownedRow(sessionId));
  const ambiguous = sessionId !== null && profileHint == null &&
    (profile == null || app.sessions.filter(row => row.id === sessionId).length !== 1);
  const inaccessible = ambiguous || (!!profile && preferences.hidden(profile));
  const boundRoute = useRef<string | null>(null);
  const boundSessionId = useRef<string | null>(null);
  const [detachedRevision, setDetachedRevision] = useState(0);
  const [waitingForDetachedSend, setWaitingForDetachedSend] = useState(false);
  const viewKey = conversationScope(app.account?.id, device?.deviceId ?? "", sessionId === null ? null : profile, sessionId);
  const restoring = useRef<ScrollAnchor | null>(null);
  const view = useRef<ChatView>({ anchor: null, following: true, searchOpen: false, query: "", focus: 0 });
  view.current = { anchor: anchor.current, following: stick.current, searchOpen, query: searchQuery, focus: searchFocus };
  const previousId = useRef(sessionId);
  useLayoutEffect(() => {
    const adopted = previousId.current === null && sessionId !== null && sessionRef.current?.storedSessionId === sessionId;
    previousId.current = sessionId;
    if (!adopted) {
      const saved = readConversationView<ChatView>(viewKey);
      anchor.current = saved?.anchor ?? null;
      restoring.current = saved?.following === false ? saved.anchor : null;
      stick.current = saved?.following ?? true;
      setAtBottom(stick.current);
      setSearchOpen(saved?.searchOpen ?? false);
      setSearchQuery(saved?.query ?? "");
      setSearchFocus(saved?.focus ?? 0);
      setSeed(null); setMenuOpen(false); setViewer(null); setPendingImage(null);
      setPromptsOpen(false); setShareOpen(false); setUserMenu(null); setSourceItem(null);
      setArtifactsOpen(false); setArtifactPreview(null); setArtifactContext(false); artifactScroll.current = 0;
      artifactScope.current = null;
      setManage(null); setModelOpen(false); setAnswerMenu(null); setBotNotice(null);
      setProcesses([]); setProcessesOpen(false); setOwnedElsewhere(false);
      pendingFiles.current.clear();
      journalIds.current.clear();
    }
    const save = viewWriter<ChatView>(viewKey);
    return () => save({ ...view.current, anchor: restoring.current ?? anchor.current, following: stick.current });
  }, [viewKey]);

  useEffect(() => page.current ? followChatVisualViewport(page.current) : undefined, []);

  // Opened from a message-search hit: in-chat search starts pre-filled (Android initialQuery).
  useEffect(() => {
    if (!app.chatSearchSeed) return;
    setSearchQuery(app.chatSearchSeed);
    setSearchOpen(true);
    app.setChatSearchSeed(null);
  }, [sessionId, app.chatSearchSeed]);
  // A new chat opened from a project-filtered list is created in that project's folder; captured
  // once so changing the filter later cannot move a chat that is being created.
  const [draftProject, setDraftProject] = useState(app.projectFilter);
  const [draftProjectOpen, setDraftProjectOpen] = useState(false);
  const newChatProject = useRef(sessionId === null ? app.projectFilter : null);
  const draftProjects = deriveProjects(app.sessions.filter(row => explicitProfile(row) === newProfile));
  const draftProjectLabels = disambiguatedLabels(draftProjects);

  // Opened straight from a URL before the list loaded: fetch it first, because the session's
  // profile decides where resume and history look.
  const [listReady, setListReady] = useState(sessionId === null || app.sessions.length > 0);
  useEffect(() => {
    if (listReady || !device) return;
    let live = true;
    loadSessions(client, device.deviceId)
      .then((rows) => live && app.setSessions(rows), () => undefined)
      .finally(() => live && setListReady(true));
    return () => {
      live = false;
    };
  }, [listReady, device?.deviceId]);

  // One ChatSession per conversation; adopting the id a new chat just got keeps the socket.
  useLayoutEffect(() => {
    if (!device || !listReady) return;
    if (inaccessible) {
      if (sessionRef.current) closeChatPage(sessionRef.current);
      sessionRef.current = null;
      navigate({name: "list"}, {replace: true});
      return;
    }
    if (sessionId === null && !profile) {
      if (sessionRef.current) closeChatPage(sessionRef.current);
      sessionRef.current = null;
      dispatch({ type: "reset" });
      return;
    }
    const current = sessionRef.current;
    if (current && sessionId !== null && current.storedSessionId === sessionId && boundRoute.current === profile) {
      boundSessionId.current = sessionId;
      return;
    }
    if (current) detachChatPage(current, app.account?.id, device.deviceId, boundRoute.current, boundSessionId.current === null);
    sessionRef.current = null;
    dispatch({ type: "reset" });
    const settling = waitForDetachedSend(app.account?.id, device.deviceId, profile, sessionId);
    setWaitingForDetachedSend(Boolean(settling));
    if (settling) {
      let active = true;
      void settling.then(() => { if (active) setDetachedRevision(revision => revision + 1); });
      return () => { active = false; };
    }
    setChosenModel(null);
    setExplicitModelOverride(false);
    setReasoning(null);
    const project = draftProject;
    newChatProject.current = sessionId === null && project && (project.profile ?? "default") === profile ? project : null;
    const openingPage = pageSnapshotKey(location.pathname);
    const session = new ChatSession({
      client,
      deviceId: device.deviceId,
      storedSessionId: sessionId,
      cwd: newChatProject.current?.path ?? null,
      profile,
      dispatch: action => { if (sessionRef.current === session) dispatch(action); },
      onStored: (id) => {
        for (const receipt of creatingVoiceReceipts.current.get(session) ?? []) receipt.onStored?.(id);
        creatingVoiceReceipts.current.delete(session);
        if (sessionRef.current !== session) return;
        setStoredId(id);
        const route = currentRoute();
        if (pageSnapshotKey(location.pathname) === openingPage &&
            (route.name === "new" || (route.name === "chat" && route.sessionId === sessionId))) {
          navigate({ name: "chat", sessionId: id, profile: profile ?? undefined }, { replace: true });
        }
      },
      onAuthLost: app.authLost,
      // A top-level create lands in Hermes' launch folder: that is the default project (Android
      // saves the same `info.cwd` as defaultProjectPath).
      onCreated: ({ cwd, requestedCwd }) => {
        if (sessionRef.current === session && !requestedCwd) rememberDefaultProject(device.deviceId, cwd);
      },
    });
    boundRoute.current = profile;
    boundSessionId.current = sessionId;
    sessionRef.current = session;
    trackChatPage(session, app.account?.id, device.deviceId);
    setStoredId(sessionId);
    session.start();
  }, [sessionId, device?.deviceId, listReady, profile, inaccessible, draftProject, detachedRevision]);

  useLayoutEffect(() => () => {
    if (sessionRef.current) detachChatPage(sessionRef.current, app.account?.id, device?.deviceId, boundRoute.current, boundSessionId.current === null);
    sessionRef.current = null;
  }, [app.account?.id, device?.deviceId]);

  useEffect(() => {
    if (storedId) app.markSeen(storedId, profile);
  }, [storedId, profile, app.inbox.unseen]);

  // Opened straight from a URL (or a just-created chat): fetch the list once for the title.
  const titleFetched = useRef<string | null>(null);
  useEffect(() => {
    if (!device || !storedId || titleFetched.current === viewKey || ownedRow(storedId)) return;
    let current = true;
    titleFetched.current = viewKey;
    const timer = setTimeout(() => {
      loadSessions(client, device.deviceId).then(rows => {
        if (current) app.setSessions(rows);
      }, () => undefined);
    }, state.generating ? 4000 : 0);
    return () => { current = false; clearTimeout(timer); };
  }, [storedId, viewKey]);

  // Re-entering from a running list row and later lifecycle changes both re-check Hermes.
  // Inbox timestamps can lag the live socket, so they must not directly set generating.
  const lifecycle = storedId ? app.inbox.latest[inboxKey(storedId, profile)] : undefined;
  useEffect(() => {
    if (lifecycle && sessionRef.current?.storedSessionId === storedId) {
      sessionRef.current.reconcileLifecycle(lifecycle);
    }
  }, [lifecycle, storedId, device?.deviceId]);

  // Only a card this page saw close counts as settled; a page that opens with no card yet (before
  // the resume replays open requests) or that is left with one open reports nothing of the kind.
  const open = hasOpenQuestion(state);
  const wasOpen = useRef(false);
  useEffect(() => {
    if (!storedId) return;
    if (open) app.reportLiveQuestion(inboxKey(storedId, profile), "open");
    else if (wasOpen.current) app.reportLiveQuestion(inboxKey(storedId, profile), "settled");
    wasOpen.current = open;
  }, [storedId, open]);
  useEffect(() => () => {
    if (storedId) app.reportLiveQuestion(inboxKey(storedId, profile), "left");
    wasOpen.current = false;
  }, [storedId]);

  // Follow the stream while the reader is at the bottom; otherwise keep the turn they are reading
  // where it was when an older page (or its loader) appears above it.
  function finishReadingRestore(el: HTMLElement): boolean {
    const saved = restoring.current;
    if (!saved) return true;
    // History turns mount before their sanitized Markdown paints. Applying an in-turn offset
    // to that short placeholder can land in the following turn and overwrite the saved anchor.
    if (el.querySelector('.markdown[aria-busy="true"]') || !el.querySelector(`[data-key="${CSS.escape(saved.key)}"]`)) return false;
    restoreAnchor(el, saved);
    anchor.current = saved;
    restoring.current = null;
    return true;
  }
  useLayoutEffect(() => {
    const el = scroller.current;
    if (!el) return;
    if (restoring.current) {
      if (!finishReadingRestore(el)) return;
    } else if (stick.current) pinToBottom(el);
    else restoreAnchor(el, anchor.current);
    anchor.current = readAnchor(el);
  }, [state.items, open, state.older.loading, state.older.error, workspace.width, workspace.listWidth, workspace.split]);

  function onScroll() {
    const el = scroller.current;
    if (!el) return;
    if (restoring.current) return;
    const decision = followAfterScroll({
      distanceFromBottom: el.scrollHeight - el.scrollTop - el.clientHeight,
      following: stick.current,
      now: performance.now(),
      userAt: userAt.current,
      searching: searchOpenRef.current,
      contentGrew: el.scrollHeight !== pinnedHeight.current,
    });
    if (decision === "follow") stick.current = true;
    else if (decision === "release") stick.current = false;
    // Nobody touched the list: content grew under a scroll we set ourselves. Stay pinned.
    else if (decision === "repin") pinToBottom(el);
    if (stick.current !== atBottom) setAtBottom(stick.current);
    anchor.current = readAnchor(el);
    updatePill(el);
    maybeLoadOlder(el);
  }

  /** The last time the reader touched, wheeled or keyed the message list. */
  // -Infinity, not 0: performance.now() counts from page load, so 0 reads as "just now" for the
  // first second after a load — exactly when the conversation is being pinned to its bottom.
  const userAt = useRef(Number.NEGATIVE_INFINITY);
  const markUser = () => {
    restoring.current = null;
    userAt.current = performance.now();
  };
  /** scrollHeight at our last pin to the bottom: a different height means content settled since. */
  const pinnedHeight = useRef(-1);
  const pinToBottom = (el: HTMLElement) => {
    el.scrollTop = el.scrollHeight;
    pinnedHeight.current = el.scrollHeight;
  };
  const searchOpenRef = useRef(false);
  searchOpenRef.current = searchOpen;

  // Keep the newest turn in view while its content settles: Markdown, code highlighting, tables and
  // images change a turn's height after the render that scrolled to the bottom. Only while
  // following the bottom, and never during in-chat search (its hits scroll the list themselves).
  useEffect(() => {
    const el = scroller.current;
    const inner = el?.querySelector(".messages-inner");
    if (!el || !inner || typeof ResizeObserver !== "function") return;
    const observer = new ResizeObserver(() => {
      if (restoring.current) { finishReadingRestore(el); return; }
      if (stick.current && !searchOpenRef.current) pinToBottom(el);
      else if (!searchOpenRef.current) restoreAnchor(el, restoring.current ?? anchor.current);
    });
    observer.observe(inner);
    const painted = new MutationObserver(() => { if (restoring.current) finishReadingRestore(el); });
    painted.observe(inner, { subtree: true, attributes: true, attributeFilter: ["aria-busy"] });
    return () => { observer.disconnect(); painted.disconnect(); };
  }, []);

  /** Earlier messages, fetched page by page as the reader reaches the top (HG-104). */
  function loadOlder() {
    const s = stateRef.current;
    void sessionRef.current?.loadOlder({ rows: s.historyRows, epoch: s.historyEpoch });
  }

  function maybeLoadOlder(el: HTMLElement) {
    const s = stateRef.current;
    if (!s.historyLoaded || !s.older.hasMore || s.older.loading || s.older.error) return;
    if (el.scrollTop > OLDER_TRIGGER_PX) return;
    loadOlder();
  }

  // A page too short to scroll (or still near the top after a prepend) keeps reaching back.
  useEffect(() => {
    const el = scroller.current;
    if (restoring.current && state.historyLoaded && state.older.hasMore && !state.older.loading && !state.older.error) loadOlder();
    else if (el) maybeLoadOlder(el);
    if (state.historyLoaded && !state.older.hasMore && !state.older.loading && restoring.current && !el?.querySelector(`[data-key="${CSS.escape(restoring.current.key)}"]`)) restoring.current = null;
  }, [state.historyRows, state.older.hasMore, state.older.loading]);

  // "Back to this prompt" pill (DESIGN §5.4, Android TurnJump): shown while the list moves, gone
  // 1.5 s after it stops; hidden when the group's own prompt is on screen or the reader is at the
  // bottom following the stream.
  const [pill, setPill] = useState<TurnGroup | null>(null);
  const pillTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  function groupTops(el: HTMLDivElement, groups: readonly TurnGroup[]) {
    const tops = new Map<string, { top: number; bottom: number }>();
    const base = el.getBoundingClientRect().top - el.scrollTop;
    for (const g of groups) {
      if (!g.key) continue;
      const node = el.querySelector<HTMLElement>(`.turn[data-key="${CSS.escape(g.key)}"]`);
      if (!node) continue;
      const box = node.getBoundingClientRect();
      tops.set(g.key, { top: box.top - base, bottom: box.bottom - base });
    }
    return tops;
  }
  function rememberPromptPosition() {
    const groups = turnGroups(stateRef.current.items);
    const el = scroller.current;
    const current = stick.current ? groups.at(-1) : el ? currentTurnGroup(groups, groupTops(el, groups), el.scrollTop) : undefined;
    setPromptPosition(current?.key);
  }
  function openPrompts() {
    rememberPromptPosition();
    setPromptsOpen(true);
  }
  const promptHistory = usePromptHistory(promptsOpen || artifactsOpen, Boolean(storedId), state,
    () => sessionRef.current?.loadFullHistory(artifactsOpen) ?? Promise.resolve([]),
    (rows, epoch) => dispatch({ type: "older-loaded", rows, hasMore: false, epoch }));
  const artifacts = useMemo(() => artifactsOpen ? conversationArtifacts(state.items) : [], [artifactsOpen, state.items]);
  function openArtifact(artifact: ConversationArtifact) {
    if (artifact.attachment.kind === "image") setViewer({ images: [{ kind: "mac", path: artifact.attachment.path, name: artifact.displayName }], index: 0 });
    else setArtifactPreview(artifact);
  }
  function artifactToContext(artifact: ConversationArtifact) {
    const scope = viewKey;
    setArtifactsOpen(false); setArtifactContext(true);
    setSearchOpen(false); setSearchQuery("");
    stick.current = false;
    anchor.current = { key: artifact.messageKey, offset: 0 };
    restoring.current = anchor.current;
    setAtBottom(false);
    requestAnimationFrame(() => {
      if (artifactScope.current !== scope) return;
      const el = scroller.current;
      if (!el) return;
      finishReadingRestore(el);
      jumpTo(artifact.messageKey);
    });
  }
  function updatePill(el: HTMLDivElement) {
    const groups = turnGroups(state.items);
    const tops = groupTops(el, groups);
    const group = stick.current || searchOpen ? null : pillGroup(groups, tops, el.scrollTop);
    setPill(group);
    if (pillTimer.current) clearTimeout(pillTimer.current);
    if (group) pillTimer.current = setTimeout(() => setPill(null), TURN_PILL_IDLE_HIDE_MS);
  }
  useEffect(() => () => {
    if (pillTimer.current) clearTimeout(pillTimer.current);
  }, []);
  // Rotation, a foldable opening or the keyboard re-flow the list without a scroll event: a pill
  // that is showing is re-measured so it names the group now at the top (it never pops up anew).
  const pillShown = useRef(false);
  pillShown.current = pill !== null;
  const remeasure = useRef(() => {});
  remeasure.current = () => {
    if (pillShown.current && scroller.current) updatePill(scroller.current);
  };
  useEffect(() => {
    const el = scroller.current;
    if (!el || typeof ResizeObserver !== "function") return;
    const observer = new ResizeObserver(() => remeasure.current());
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  const voiceDeliveries = useRef(new Map<string, VoiceDeliveryReceipt>());
  const journalIds = useRef(new Set<string>());

  async function requireTransition(id: string, expected: readonly SendPhase[], phase: SendPhase, sessionId?: string) {
    if (!await updateSend(id, expected, { phase, ...(sessionId ? { sessionId } : {}) })) throw new Error("message operation changed");
  }

  function sendProgress(id: string, prepare: () => Promise<boolean>) {
    return {
      prepare,
      beforeCreate: () => requireTransition(id, ["active"], "creating"),
      created: async (storedId: string) => {
        await requireTransition(id, ["creating"], "active", storedId);
        changeSendFeedback(id, { sessionId: storedId });
      },
      beforeSubmit: () => requireTransition(id, ["active"], "submitting"),
      settled: async (outcome: "sent" | "failed" | "unknown") => {
        if (outcome === "sent") {
          changeSendFeedback(id, { accepted: true });
          await finishSend(id);
        } else {
          try {
            await updateSend(id, ["active", "creating", "submitting"], { phase: outcome });
          } finally {
            changeSendFeedback(id, null);
          }
        }
      },
    };
  }

  useEffect(() => {
    if (!app.account?.id || !device || !profile || waitingForDetachedSend) return;
    let active = true;
    void listSends({ account: app.account.id, device: device.deviceId, profile }, sessionId).then(records => {
      if (!active) return;
      for (const record of records) {
        if (stateRef.current.items.some(item => item.key === record.id) || journalIds.current.has(record.id)) continue;
        journalIds.current.add(record.id);
        const attachments = restoreSendAttachments(record);
        pendingFiles.current.set(record.id, attachments);
        dispatch({ type: "user-sent", key: record.id, text: record.text, nowMs: record.createdAt,
          localFiles: attachments.map(attachment => attachment.name) });
        const safelyRetryable = (record.phase === "failed" || record.phase === "prepared") &&
          (sessionId !== null || record.cwd === (newChatProject.current?.path ?? null));
        dispatch({ type: "user-failed", key: record.id, error: appError(safelyRetryable ? "HR-SESS-007" : "HR-SESS-022") });
      }
    }, () => {});
    return () => { active = false; };
  }, [app.account?.id, device?.deviceId, profile, sessionId, waitingForDetachedSend, detachedRevision]);
  async function send(text: string, attachments: PendingAttachment[], confirmed = false, onDelivered?: VoiceDeliveryReceipt) {
    if (inaccessible || (sessionId === null && !newProfile) || !app.account?.id || !device || !profile) return false;
    const session = sessionRef.current;
    if (!session || session.pendingSendCompletion) return false;
    // First message into a bot conversation: say once, per channel, that it stays in Hermes (§5.16).
    const bot = storedId ? ownedRow(storedId) : undefined;
    if (!confirmed && bot && isBotSession(bot) && !botNoticeSeen(bot.source!)) {
      setBotNotice({ text, attachments, onDelivered });
      return true;
    }
    const key = crypto.randomUUID();
    const stamp = Date.now();
    const record = {
      id: key, account: app.account.id, device: device.deviceId, profile, sessionId: session.storedSessionId,
      cwd: newChatProject.current?.path ?? null, text, createdAt: stamp,
    };
    const original = ownedRow(record.sessionId);
    publishSendFeedback({ ...record, newRow: record.sessionId === null,
      baselineCount: original?.message_count,
      text: text.trim().split("\n")[0]?.slice(0, 80) || attachments[0]?.name || t("新会话", "New chat"),
    });
    return new Promise<boolean>(resolve => {
      const progress = sendProgress(key, async () => {
        try {
          await stageSend(record, attachments);
          await requireTransition(key, ["prepared"], "active");
        } catch {
          changeSendFeedback(key, null);
          if (sessionRef.current === session) app.flash(appError("HR-SESS-030"));
          resolve(false);
          return false;
        }
        if (sessionRef.current === session) {
          journalIds.current.add(key);
          pendingFiles.current.set(key, attachments);
          stick.current = true;
          dispatch({
            type: "user-sent", key, text, nowMs: stamp,
            localImages: attachments.flatMap(a => a.previewUrl ? [a.previewUrl] : []),
            localFiles: attachments.filter(a => a.kind === "file").map(a => a.name),
          });
        }
        if (onDelivered && !session.storedSessionId) {
          const receipts = creatingVoiceReceipts.current.get(session) ?? new Set<VoiceDeliveryReceipt>();
          receipts.add(onDelivered);
          creatingVoiceReceipts.current.set(session, receipts);
        }
        resolve(true);
        return true;
      });
      void session.send(key, text, attachments, progress).then(delivered => {
        if (delivered) onDelivered?.();
        else if (onDelivered && sessionRef.current === session) voiceDeliveries.current.set(key, onDelivered);
        resolve(false);
      }, () => resolve(false));
    });
  }

  function retry(item: ChatItem) {
    const session = sessionRef.current;
    if (!session || session.pendingSendCompletion || !journalIds.current.has(item.key)) return;
    const progress = sendProgress(item.key, async () => {
      try {
        await requireTransition(item.key, ["failed", "prepared"], "active");
        if (sessionRef.current === session) dispatch({ type: "user-retry", key: item.key });
        return true;
      } catch {
        if (sessionRef.current === session) app.flash(appError("HR-SESS-030"));
        return false;
      }
    });
    void session.send(item.key, item.text, pendingFiles.current.get(item.key) ?? [], progress).then(delivered => {
      if (delivered) { voiceDeliveries.current.get(item.key)?.(); voiceDeliveries.current.delete(item.key); }
    });
  }

  function answer(plan: AnswerPlan) {
    void sessionRef.current?.answer(plan);
  }

  /** Cancelled: the typed text goes back into the composer instead of being lost. */
  function cancelBotNotice() {
    if (botNotice) setSeed({ text: botNotice.text, attachments: botNotice.attachments, nonce: Date.now() });
    setBotNotice(null);
  }

  function regenerate() {
    const last = [...state.items].reverse().find((i) => i.role === "user" && !i.note && i.text.trim());
    if (last && last.error?.code !== "HR-SESS-022") void send(last.text, []);
  }

  async function refresh() {
    const session = sessionRef.current;
    if (!session || refreshing) return;
    setRefreshing(true);
    session.reconnectNow();
    const ok = storedId ? await session.loadHistory({ quiet: true }) : true;
    setRefreshing(false);
    app.flash(ok ? t("当前对话已刷新", "Conversation refreshed") : appError("HR-SYNC-001", "chat refresh: history reload failed; the transcript on screen was kept"));
  }

  function jumpTo(key: string) {
    const el = scroller.current?.querySelector<HTMLElement>(`.turn[data-key="${CSS.escape(key)}"]`);
    if (!el) return;
    stick.current = false;
    el.scrollIntoView({ block: "start" });
    // The outline goes on the prompt bubble itself (1.5px brand colour, then a fade).
    const target = el.querySelector<HTMLElement>(".bubble") ?? el;
    target.classList.remove("landing");
    void target.offsetWidth;
    target.classList.add("landing");
  }

  function toLatest() {
    const el = scroller.current;
    if (!el) return;
    stick.current = true;
    pinToBottom(el);
    setAtBottom(true);
  }

  // Who owns this conversation (session.access, managed patch 030): checked on every (re)connect.
  // Owned elsewhere replaces the composer (HR-SESS-013); an older Hermes fails open (Android HG-66).
  useEffect(() => {
    if (!app.features.has("session-access") || !storedId || state.connection !== "ready") return;
    let live = true;
    void sessionRef.current?.access().then((a) => live && setOwnedElsewhere(a === "owned_elsewhere"));
    return () => {
      live = false;
    };
  }, [state.connection, storedId, app.features]);

  // Background processes (process.list): polled while a run is live or a process still runs.
  useEffect(() => {
    if (!app.features.has("process-list") || state.connection !== "ready") return;
    if (!state.generating && !processes.some((p) => p.running)) return;
    let live = true;
    const poll = () =>
      sessionRef.current?.processes().then(
        (list) => live && setProcesses(list),
        () => undefined,
      );
    void poll();
    const timer = setInterval(() => void poll(), 4000);
    return () => {
      live = false;
      clearInterval(timer);
    };
  }, [state.generating, state.connection, processes.some((p) => p.running), app.features]);

  // Reasoning effort, read once per conversation for the composer chip.
  useEffect(() => {
    if (!app.features.has("model-select") || !storedId || state.connection !== "ready") return;
    let live = true;
    sessionRef.current?.reasoning().then((v) => live && setReasoning(v), () => undefined);
    return () => {
      live = false;
    };
  }, [storedId, state.connection === "ready", app.features]);

  const row = storedId ? ownedRow(storedId) : undefined;
  const title = row?.title || (storedId && app.inbox.latest[inboxKey(storedId, profile)]?.title) || (storedId ? t("会话", "Conversation") : t("新会话", "New chat"));
  const listRow = storedId ? (row ?? { id: storedId, profile }) : null;
  const pinned = listRow ? app.isPinned(listRow) : false;
  const emptyNew = sessionId === null && state.items.length === 0;

  // `[folder] project · [branch] branch` (DESIGN §5.4): the live workspace from session.info, else
  // the list row. Display only on the Web — moving a chat is not in the browser allowlist.
  const workspacePath = state.workspace?.cwd ?? row?.git_repo_root ?? row?.cwd ?? null;
  const workspaceBranch = state.workspace ? state.workspace.branch : (row?.git_branch ?? null);
  // The default project shows the house-folder + 「默认项目」, not the launch folder's basename
  // (DESIGN §5.4, Android WorkspaceSubtitle): a project last opened from the Web saves its cwd as
  // defaultProjectPath, the same value Android stores.
  const defaultProject = device ? defaultProjectPath(device.deviceId) : null;
  const workspaceIsDefault = isDefaultProjectPath(workspacePath, defaultProject);
  const workspaceLabel = projectLabelOfPath(workspacePath, defaultProject);
  const botRow = row && isBotSession(row) ? row : null;
  const canMove = app.features.has("workspace-move") && !botRow && Boolean(storedId);
  const currentModel = chosenModel ?? { model: state.liveModel ?? row?.model ?? null, provider: row?.provider ?? null };
  const runningProcesses = processes.filter((p) => p.running);

  const connectionLine =
    state.connection === "reconnecting"
      ? t("连接中断，正在恢复…", "Reconnecting…")
      : state.connection === "offline"
        ? t("网络不可用", "Offline")
        : state.connection === "connecting" && state.historyLoaded
          ? t("正在连接…", "Connecting…")
          : "";

  const shareHistory = useShareTranscript(shareOpen, state, storedId ? () => sessionRef.current?.loadFullHistory() ?? Promise.resolve([]) : null);
  const shareTranscript = storedId && (state.historyError || !state.historyLoaded) ? {
    items: null, loading: !state.historyError, error: state.historyError,
    retry: () => { void sessionRef.current?.loadHistory(); },
  } : shareHistory;

  const hits = useMemo(() => (searchOpen ? searchHits(state.items, searchQuery) : []), [searchOpen, searchQuery, state.items]);
  useEffect(() => setSearchFocus(hits.length ? hits.length - 1 : 0), [searchQuery]);
  useSearchHighlights(searchOpen ? scroller.current : null, searchQuery, hits, Math.min(searchFocus, Math.max(0, hits.length - 1)), state.items);

  const lastAssistantKey = [...state.items].reverse().find((i) => i.role === "assistant" && !i.note)?.key ?? null;
  const actionsFor = (item: ChatItem): MessageActions => ({
    onRetry: retry,
    ...(storedId && item.error?.code === "HR-SESS-022" ? { onCheckDelivery: () => {
      void sessionRef.current?.loadHistory({ quiet: true }).then(ok => {
        app.flash(ok ? appError("HR-SESS-022") : appError("HR-SYNC-001"));
      });
    } } : {}),
    onOpenImage: (images, index) => setViewer({ images, index }),
    onUserMenu: (it) => setUserMenu(it),
    onViewSource: (it) => setAnswerMenu(it),
    ...(item.key === lastAssistantKey && !state.generating && !state.terminal ? { onRegenerate: regenerate } : {}),
  });

  const [pickingRole, setPickingRole] = useState(false);
  const selectedDraftProject = draftProject && (draftProject.profile ?? "default") === newProfile ? draftProject : null;
  const ownerBadge = !emptyNew && !botRow && profile && (
    <span class="role-owner-name">{preferences.display(profile, choices)}</span>
  );
  let previousDay = "";
  const todayMs = Date.now();

  return (
    <div class="page chat-page" ref={page} hidden={inaccessible}>
      <header class="topbar">
        {searchOpen ? <BackClose onClose={() => { setSearchOpen(false); setSearchQuery(""); }} /> : null}
        {searchOpen ? (
          <ChatSearchBar
            query={searchQuery}
            onQuery={setSearchQuery}
            hits={hits.length}
            focus={Math.min(searchFocus, Math.max(0, hits.length - 1))}
            onFocus={setSearchFocus}
            onClose={() => {
              setSearchOpen(false);
              setSearchQuery("");
            }}
            onSearchAll={() => {
              app.setListSearchSeed(searchQuery.trim());
              navigate({ name: "list" });
            }}
          />
        ) : (
          <div class="topbar-row">
            <button type="button" class="icon-button" aria-label={workspace.eligible ? workspace.split ? t("收起会话栏", "Hide conversations") : t("展开会话栏", "Show conversations") : t("返回", "Back")}
              aria-expanded={workspace.eligible ? workspace.split : undefined} aria-controls={workspace.eligible ? "conversation-list-pane" : undefined}
              onClick={workspace.eligible ? workspace.toggleList : returnFromChat}>
              {workspace.eligible ? <ListIcon /> : <BackIcon />}
            </button>
            <div class="chat-title">
              <div class="owner-title-line"><h1 class={`topbar-title left${title.length > 24 ? " long" : ""}`}>{emptyNew ? t("新会话", "New chat") : title}</h1></div>
              <div class="owner-title-line chat-subtitle">
                {ownerBadge}
                {connectionLine ? (
                  <span class="chat-status" title={connectionLine}>{connectionLine}</span>
                ) : botRow ? (
                  <span class="chat-workspace">{botOriginLabel(botRow, language)}</span>
                ) : emptyNew ? (
                  <WorkspaceSubtitle projectLabel={selectedDraftProject?.label ?? null} branch={null}
                    canMove={!!newProfile} enabled={!state.generating} onClick={() => setDraftProjectOpen(true)}/>
                ) : (workspaceLabel !== null || workspaceIsDefault) ? (
                  // The subtitle is also the way to move the chat (DESIGN §5.4); WorkspaceSubtitle
                  // carries the default-project label and the live/branch layout.
                  <WorkspaceSubtitle
                    projectLabel={workspaceLabel}
                    branch={workspaceBranch ?? null}
                    canMove={canMove}
                    enabled={!state.generating}
                    onClick={() => setManage("move")}
                  />
                ) : null}
              </div>
            </div>
            {emptyNew ? (
              <span class="topbar-spacer" />
            ) : (
              <>
                <button type="button" class="icon-button" aria-label={t("新会话", "New chat")} onClick={() => navigate({ name: "new" })}>
                  <PlusIcon />
                </button>
                <button type="button" class="icon-button" aria-label={t("更多", "More")} aria-expanded={menuOpen} onClick={() => setMenuOpen(!menuOpen)}>
                  <MoreVerticalIcon />
                </button>
              </>
            )}
          </div>
        )}
        {menuOpen && !searchOpen ? (
          <>
            <BackClose onClose={() => setMenuOpen(false)} />
            <div class="menu-scrim" onClick={() => setMenuOpen(false)} />
            <div class="menu" role="menu">
              <button type="button" role="menuitem" class="menu-item with-icon" onClick={() => { setMenuOpen(false); setSearchOpen(true); }}>
                <SearchIcon size={18} />
                {t("搜索对话", "Search this chat")}
              </button>
              <button type="button" role="menuitem" class="menu-item with-icon" onClick={() => { setMenuOpen(false); openPrompts(); }}>
                <ListIcon size={18} />
                {botRow ? t("对方的提问", "Their prompts") : t("我的提问", "Your prompts")}
              </button>
              <button type="button" role="menuitem" class="menu-item with-icon" onClick={() => { setMenuOpen(false); artifactScope.current = viewKey; setArtifactContext(false); setArtifactsOpen(true); }}>
                <FileIcon size={18} />{t("产物", "Artifacts")}
              </button>
              <button type="button" role="menuitem" class="menu-item with-icon" disabled={refreshing} onClick={() => { setMenuOpen(false); void refresh(); }}>
                <RefreshIcon size={18} />
                {t("刷新对话", "Refresh conversation")}
              </button>
              <button type="button" role="menuitem" class="menu-item with-icon" onClick={() => { setMenuOpen(false); rememberPromptPosition(); setShareOpen(true); }}>
                <ShareIcon size={18} />
                {t("分享对话", "Share transcript")}
              </button>
              {listRow ? (
                <button
                  type="button"
                  role="menuitem"
                  class="menu-item with-icon"
                  onClick={() => {
                    setMenuOpen(false);
                    app.togglePin(listRow);
                  }}
                  disabled={app.pinBusy === true}
                >
                  <PinOutlineIcon size={18} />
                  {pinned ? t("取消置顶", "Unpin") : t("置顶", "Pin")}
                </button>
              ) : null}
              {listRow && app.features.has("session-manage") ? (
                <button type="button" role="menuitem" class="menu-item with-icon" onClick={() => { setMenuOpen(false); setManage("archive"); }}>
                  <ArchiveIcon size={18} />
                  {t("归档对话", "Archive conversation")}
                </button>
              ) : null}
            </div>
          </>
        ) : null}
        {refreshing ? <div class="top-progress" aria-hidden="true" /> : null}
      </header>
      <div class="messages" ref={scroller} onScroll={onScroll} onPointerDown={markUser} onTouchStart={markUser} onWheel={markUser} onKeyDown={markUser}>
        {pill ? (
          <div class="turn-pill-slot">
            <div class="turn-pill">
              <button
                type="button"
                class="turn-pill-main"
                aria-label={t(`回到这条提问：${pill.summary.zh}`, `Back to this prompt: ${pill.summary.en}`)}
                onClick={() => {
                  setPill(null);
                  if (pill.key) jumpTo(pill.key);
                  else if (scroller.current) {
                    stick.current = false;
                    scroller.current.scrollTop = 0;
                  }
                }}
                onContextMenu={(e) => {
                  e.preventDefault();
                  setPill(null);
                  openPrompts();
                }}
              >
                <span class="turn-pill-chip" aria-hidden="true">
                  <ArrowUpIcon size={14} />
                </span>
                <span class="turn-pill-label">{language === "en" ? pill.summary.en : pill.summary.zh}</span>
              </button>
              {turnGroups(state.items).length >= TURN_PILL_LIST_MIN_GROUPS ? (
                <>
                  <span class="turn-pill-divider" aria-hidden="true" />
                  <button type="button" class="turn-pill-list" aria-label={botRow ? t("对方的提问", "Their prompts") : t("我的提问", "Your prompts")} onClick={() => { setPill(null); openPrompts(); }}>
                    <ListIcon size={16} />
                  </button>
                </>
              ) : null}
            </div>
          </div>
        ) : null}
        <div class="messages-inner">
          {!state.historyLoaded && !(emptyNew && !newProfile) ? <div class="center-spinner"><span class="spinner" /></div> : null}
          {state.older.loading ? (
            <div class="older-history" role="status">
              <span class="spinner tiny" aria-hidden="true" />
              {t("正在加载更早的消息…", "Loading earlier messages…")}
            </div>
          ) : state.older.error ? (
            <ErrorNotice error={state.older.error} language={language} onRetry={loadOlder} variant="inline" />
          ) : null}
          {(state.historyLoaded || (emptyNew && !newProfile)) && state.items.length === 0 && !state.generating ? (
            sessionId === null ? (
              <div class="greeting">
                <span class="greeting-avatar" aria-hidden="true">{Array.from(accountName ?? "")[0]?.toUpperCase() || "…"}</span>
                {choices.length > 0 && <button type="button" class="role-switch" disabled={storedId !== null || state.generating}
                  onClick={() => setPickingRole(true)}>{t("切换角色", "Switch role")}</button>}

                <p class="greeting-title">{greetingForHour(new Date().getHours(), language, accountName)}</p>
                <p class="greeting-sub">
                  {!newProfile ? (choices.length ? t("请选择角色", "Choose a role") : t("请在设置中检查可见身份", "Check visible profiles in settings")) : state.connection === "ready" || state.connection === "connecting"
                    ? t("有什么要做的，直接说。", "Whatever you need — just say it.")
                    : t("连接恢复后就能开始。", "Ready as soon as we reconnect.")}
                </p>

              </div>
            ) : (
              <p class="empty-chat">{t("发条消息，开始和 Hermes 对话。", "Send a message to start chatting with Hermes.")}</p>
            )
          ) : null}
          {state.items.map((item, index) => {
            const day = !item.note && item.role !== "system" && item.timestampMs != null
              ? chatDay(item.timestampMs, language, todayMs) : "";
            const separator = day && day !== previousDay;
            if (day) previousDay = day;
            return (
              <Fragment key={item.key}>
                {separator ? <div class="time-separator">{day}</div> : null}
                <MessageView item={item} actions={actionsFor(item)} previewCwd={workspacePath ?? undefined} chartContext={storedId ? {
                  scope: [location.origin, app.account?.id ?? "", device?.deviceId ?? "", profile ?? "", storedId, item.key],
                  prompt: state.items.slice(0, index).reverse().find(row => row.role === "user" && !row.note)?.text ?? "",
                  source: `${t("会话", "Session")} ${storedId} · ${t("消息", "message")} ${item.key} ${item.text.split(/\r?\n/).filter(line => /来源|数据源|source/i.test(line) && !line.trim().startsWith("|")).join(" ").slice(0, 500)}`,
                  prepare: text => setSeed({ text, nonce: Date.now(), append: true }),
                } : undefined} />
              </Fragment>
            );
          })}
          {state.generating && !state.items.some(item => item.streaming) && !open ? (
            <RunningStatusLine item={{ tools: [], text: "", reasoning: "", timestampMs: state.runStartedAtMs }} />
          ) : null}
          {state.notice ? (
            <ErrorNotice
              error={state.notice}
              language={language}
              onRetry={() => {
                dispatch({ type: "notice", error: null });
                sessionRef.current?.reconnectNow();
                if (storedId) void sessionRef.current?.loadHistory();
              }}
              onDismiss={state.terminal ? undefined : () => dispatch({ type: "notice", error: null })}
            />
          ) : null}
        </div>
      </div>
      <footer class={`chat-bottom${searchOpen ? " hidden" : ""}`}>
        {artifactContext && !searchOpen && artifactScope.current === viewKey ? <>
          <BackClose onClose={() => { setArtifactContext(false); setArtifactsOpen(true); }} />
          <button type="button" class="return-artifacts" onClick={() => { setArtifactContext(false); setArtifactsOpen(true); }}>{t("返回产物", "Back to artifacts")}</button>
        </> : null}
        {/* The jump-latest button is anchored to this footer's top edge, so it clears the composer
            at any height (a two-row or attachment-bearing composer is far taller than the old
            6.5rem offset — HG-179). */}
        {!atBottom && !searchOpen && state.items.length ? (
          <button type="button" class="jump-latest" aria-label={t("回到最新消息", "Jump to latest message")} onClick={toLatest}>
            <ArrowDownIcon size={20} />
          </button>
        ) : null}
        {open ? (
          <QuestionSheet questions={state.questions} sessionId={sessionRef.current?.answerSessionId() ?? ""} t={t} onAnswer={answer} />
        ) : null}
        {runningProcesses.length ? (
          <div class="process-card">
            <button type="button" class="process-head" aria-expanded={processesOpen} onClick={() => setProcessesOpen(!processesOpen)}>
              <TerminalIcon size={16} />
              <span>{t(`后台任务运行中 · ${runningProcesses.length}`, `${runningProcesses.length} background task${runningProcesses.length === 1 ? "" : "s"} running`)}</span>
              <ChevronIcon open={processesOpen} />
            </button>
            {processesOpen
              ? runningProcesses.map((p) => (
                  <div class="process-item" key={p.id}>
                    <code class="process-command mono">$ {p.command || p.id}</code>
                    {p.outputTail.trim() ? <pre class="process-output mono">{p.outputTail.trimEnd()}</pre> : null}
                  </div>
                ))
              : null}
          </div>
        ) : null}
        <Composer
          t={t}
          language={language}
          generating={state.generating}
          disabled={waitingForDetachedSend || state.terminal || !device || inaccessible || (sessionId === null && !newProfile)}
          voiceReady={state.connection === "ready"}
          onSend={(text, files, onDelivered) => send(text, files, false, onDelivered)}
          onInterrupt={() => void sessionRef.current?.interrupt()}
          draftKey={device ? draftKey(device.deviceId, storedId, conversationScope(app.account?.id, device.deviceId, storedId ? profile : null, storedId)) : null}
          sessionId={storedId}
          onOpenAttachment={(attachment, replace, remove) => setPendingImage({ attachment, replace, remove, editing: false })}
          seed={seed}
          chip={app.features.has("model-select") && !botRow ? { label: modelChipLabel(currentModel.model, reasoning, language), onClick: () => setModelOpen(true) } : null}
          blocked={
            ownedElsewhere ? (
              <div class="owned-elsewhere">
                <ErrorNotice
                  error={appError("HR-SESS-013", "session.access: owned_elsewhere")}
                  language={language}
                  onRetry={() => void sessionRef.current?.access().then((a) => setOwnedElsewhere(a === "owned_elsewhere"))}
                  variant="inline"
                />
              </div>
            ) : null
          }
        />
      </footer>
      {viewer ? <ImageViewer images={viewer.images} index={viewer.index} onClose={() => setViewer(null)} /> : null}
      {/* The preview stays mounted under the editor: 取消 / back from the editor returns to it. */}
      {pendingImage && pendingImage.attachment.previewUrl ? (
        <ImageViewer
          images={[{ kind: "local", url: pendingImage.attachment.previewUrl, name: pendingImage.attachment.name }]}
          index={0}
          onClose={() => setPendingImage(null)}
          pending={{
            onEdit: () => setPendingImage({ ...pendingImage, editing: true }),
            onRemove: () => {
              pendingImage.remove();
              setPendingImage(null);
            },
          }}
        />
      ) : null}
      {pendingImage?.editing ? (
        <ImageEditor
          attachment={pendingImage.attachment}
          onClose={() => setPendingImage({ ...pendingImage, editing: false })}
          onDone={(next) => {
            pendingImage.replace(next);
            setPendingImage(null);
          }}
        />
      ) : null}
      {pickingRole && emptyNew && <RoleSheet names={choices} label={name => preferences.display(name, choices)}
        title={t("切换角色", "Switch role")} closeLabel={t("关闭", "Close")} selected={name => name === newProfile}
        onToggle={name => { if (name !== newProfile) { setSelected(name); setDraftProject(null); } setPickingRole(false); }} onClose={() => setPickingRole(false)}/>}
      {draftProjectOpen && emptyNew && <Sheet title={t("选择项目", "Choose project")} closeLabel={t("关闭", "Close")}
        onClose={() => setDraftProjectOpen(false)}>
        <button type="button" class="sheet-action" onClick={() => { setDraftProject(null); setDraftProjectOpen(false); }}>{t("默认项目", "Default project")}</button>
        {draftProjects.filter(project => project.path !== null).map(project => <button type="button" class="sheet-action" key={project.path!}
          onClick={() => { setDraftProject({ path: project.path, label: draftProjectLabels.get(project.path) ?? project.label, profile: newProfile ?? undefined }); setDraftProjectOpen(false); }}>
          <FolderIcon size={18}/>{draftProjectLabels.get(project.path) ?? project.label}
        </button>)}
      </Sheet>}
      {artifactsOpen && artifactScope.current === viewKey && !artifactPreview && !viewer ? <ArtifactsSheet artifacts={artifacts}
        loading={promptHistory.loading && !state.historyError} error={promptHistory.error ?? state.historyError}
        scrollTop={artifactScroll.current} onScroll={(top) => { artifactScroll.current = top; }}
        onRetry={() => { if (state.historyError || !state.historyLoaded) void sessionRef.current?.loadHistory(); else promptHistory.retry(); }}
        onOpen={openArtifact} onContext={artifactToContext} onClose={() => setArtifactsOpen(false)} /> : null}
      {artifactPreview && artifactScope.current === viewKey ? <ArtifactPreview artifact={artifactPreview} onClose={() => setArtifactPreview(null)} /> : null}
      {promptsOpen ? (
        <PromptsSheet
          items={state.items}
          currentKey={promptPosition}
          bot={Boolean(botRow)}
          loading={promptHistory.loading}
          error={promptHistory.error}
          onRetry={promptHistory.retry}
          onJump={(key) => {
            setPromptsOpen(false);
            if (key) jumpTo(key);
            else if (scroller.current) { stick.current = false; scroller.current.scrollTop = 0; setAtBottom(false); }
          }}
          onLatest={() => {
            setPromptsOpen(false);
            toLatest();
          }}
          onClose={() => setPromptsOpen(false)}
        />
      ) : null}
      {shareOpen ? <ShareSheet bot={Boolean(botRow)} key={viewKey} currentKey={promptPosition} running={state.generating} title={storedId ? title : null} transcript={shareTranscript} onClose={() => setShareOpen(false)} /> : null}
      {userMenu ? (
        <UserMenuSheet
          item={userMenu}
          onEdit={() => setSeed({ text: userMenu.text, nonce: Date.now() })}
          onViewSource={() => setSourceItem(userMenu)}
          onClose={() => setUserMenu(null)}
        />
      ) : null}
      {sourceItem ? <SourceDialog item={sourceItem} onClose={() => setSourceItem(null)} /> : null}
      {manage && listRow ? (
        <SessionActionSheet
          session={row ?? listRow}
          start={manage}
          busy={state.generating}
          onClose={() => setManage(null)}
          move={async (cwd) => {
            const owner = sessionRef.current;
            if (!owner) throw appError("HR-SESS-001");
            const moved = await owner.moveWorkspace(cwd);
            if (sessionRef.current !== owner) return;
            dispatch({ type: "event", event: { type: "session.info", sessionId: owner.liveSessionId ?? "", payload: { cwd: moved.cwd ?? cwd, ...(moved.branch ? { branch: moved.branch } : {}) } } });
          }}
          onChanged={(change) => {
            if (change === "archived") navigate({ name: "list" });
          }}
        />
      ) : null}
      {modelOpen && sessionRef.current ? (
        <ModelSheet
          current={currentModel}
          profile={profile}
          explicitOverride={explicitModelOverride}
          actions={{
            switchModel: (provider, model, confirmed) => sessionRef.current!.switchModel(provider, model, confirmed, app.features.has("session-model-config")),
            reasoning: () => sessionRef.current!.reasoning(),
            setReasoning: (value) => sessionRef.current!.setReasoning(value),
          }}
          onSwitched={(provider, model, restored, warning) => {
            setChosenModel({ provider, model });
            setExplicitModelOverride(!restored);
            if (!warning) app.flash(restored ? t(`已恢复默认模型 ${model}`, `Restored default model ${model}`) : t(`已切换到 ${model}`, `Switched to ${model}`));
            if (regenerateAfterSwitch && !warning) regenerate();
            setRegenerateAfterSwitch(false);
          }}
          onReasoning={setReasoning}
          onClose={() => {
            setModelOpen(false);
            setRegenerateAfterSwitch(false);
          }}
        />
      ) : null}
      {answerMenu ? (
        <Sheet closeLabel={t("关闭", "Close")} onClose={() => setAnswerMenu(null)}>
          <SheetAction
            label={t("复制", "Copy")}
            onClick={() => {
              setAnswerMenu(null);
              void copyWithFeedback(answerMenu.text, app.flash, t("已复制", "Copied"));
            }}
          />
          {answerMenu.key === lastAssistantKey && !state.generating && !state.terminal ? (
            <>
              <SheetAction
                label={t("重新生成", "Regenerate")}
                onClick={() => {
                  setAnswerMenu(null);
                  regenerate();
                }}
              />
              {app.features.has("model-select") && !botRow ? (
                <SheetAction
                  label={t("换个模型重试", "Retry with another model")}
                  onClick={() => {
                    setAnswerMenu(null);
                    setRegenerateAfterSwitch(true);
                    setModelOpen(true);
                  }}
                />
              ) : null}
            </>
          ) : null}
          {speechSupported() ? (
            <SheetAction
              label={t("朗读", "Read aloud")}
              onClick={() => {
                setAnswerMenu(null);
                toggleSpeak(answerMenu.key, readableText(answerMenu.text));
              }}
            />
          ) : null}
          <SheetAction
            label={t("查看原文 / 选择", "View source / Select")}
            onClick={() => {
              setSourceItem(answerMenu);
              setAnswerMenu(null);
            }}
          />
        </Sheet>
      ) : null}
      {botNotice && botRow ? (
        <Sheet title={botSendNoticeTitle(botRow.source, language)} closeLabel={t("取消", "Cancel")} onClose={cancelBotNotice}>
          <p class="sheet-body">{botSendNoticeBody(botRow.source, language)}</p>
          <div class="sheet-buttons">
            <button type="button" class="text-button subtle" onClick={cancelBotNotice}>
              {t("取消", "Cancel")}
            </button>
            <button
              type="button"
              class="primary-button inline"
              onClick={() => {
                markBotNoticeSeen(botRow.source!);
                const pending = botNotice;
                setBotNotice(null);
                send(pending.text, pending.attachments, true, pending.onDelivered);
              }}
            >
              {t("知道了，发送", "Got it, send")}
            </button>
          </div>
        </Sheet>
      ) : null}
    </div>
  );
}
