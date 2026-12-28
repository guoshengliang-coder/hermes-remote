import { discardSendFeedback } from "./chat/sendListFeedback";
import { clearSendJournal } from "./chat/sendJournal";
import { discardChatSends } from "./chat/detachedSends";
import { clearVoiceRecordings } from "./chat/voiceRecordings";
import { AccountProfileSyncClient, clearAccountProfileSync, PROFILE_SYNC_LOGOUT, type ProfileSyncStatus } from "./account/profileSync";
import { AccountModelPreferences, clearModelPreferences, type ModelSyncView } from "./account/modelPreferences";
import { useCallback, useEffect, useMemo, useReducer, useRef, useState } from "preact/hooks";
import {
  GatewayClient,
  GatewayHttpError,
  supportsWebDeviceAccess,
  webDeviceFeatures,
  type WebDeviceFeature,
  type AccountDevice,
  type PublicAccount,
  type WebSignInResponse,
} from "./api/gateway";
import { toAppError } from "./app/failures";
import { readVoiceFeedback, saveVoiceFeedback, type VoiceFeedback } from "./app/voiceFeedback";
import type { GroupId } from "./app/grouping";
import { detectLanguage, translator } from "./app/i18n";
import { applyFontSize, applyTheme, effectiveLanguage, readFontSize, readLanguagePreference, readThemeMode, saveFontSize, saveLanguagePreference, saveThemeMode, type FontSize, type LanguagePreference, type ThemeMode } from "./app/appearance";
import {
  applyLiveReport,
  deriveNeedsYou, inboxKey,
  initialInbox,
  noticeCount,
  reduceInbox,
  settledMark,
  undeliveredIds,
  type InboxAction,
  type LiveQuestionReport,
  type LiveSettled,
} from "./app/inbox";
import { bindPushWorker, resetPushWorker, clearPushTarget, disablePush, messagePushWorker, pendingPushTarget, rememberPushTarget } from "./app/push";
import { explicitProfile } from "./app/profile";
import { clearBotNotices } from "./app/bots";
import { clearAllDrafts } from "./app/drafts";
import { clearPrompts } from "./app/prompts";
import { clearLocalPrefs } from "./app/localPrefs";
import { clearMediaCache } from "./app/mediaCache";
import { writePin } from "./app/writePin";
import { clearAllPins, displayedPins, pinRoot, pinToken, retirePin } from "./app/pins";
import { clearPageSnapshots, currentRoute, navigate, useRoute, type Route } from "./app/router";
import {
  AppContext,
  autoSelectDevice,
  readStoredDevice,
  writeStoredDevice,
  type AppContextValue,
  type ProjectFilter,
} from "./app/store";
import { appError, display, type AppError } from "./errors";
import type { LifecycleEvent, SessionListItem } from "./hermes/types";
import { ArchivedPage } from "./ui/ArchivedPage";
import { AccountPage } from "./ui/AccountPage";
import { ChatPage } from "./ui/ChatPage";
import { DevicePicker } from "./ui/DevicePicker";
import { ErrorNotice } from "./ui/ErrorNotice";
import { Login } from "./ui/Login";
import { useProfileCatalog, useScopedProfilePreferences } from "./app/profilePreferences";
import { SessionToast } from "./ui/SessionToast";
import { ConversationWorkspace } from "./ui/ConversationWorkspace";
import { clearConversationMemory } from "./app/conversationMemory";
import { StartupContext } from "./startup/readiness";
import { Sheet, SheetAction } from "./ui/Sheet";
import { cancelSessionLoads, loadSessions } from "./ui/SessionList";

// App shell: capability gate → web session → sign-in → Mac → routes.

type Phase =
  | { name: "boot" }
  | { name: "disabled" }
  | { name: "failed"; error: AppError }
  | { name: "signed-out"; reason: AppError | null }
  | { name: "pick-device"; error: AppError | null }
  | { name: "ready" };

rememberPushTarget();
const client = new GatewayClient();
applyTheme(readThemeMode());
applyFontSize(readFontSize());

const INBOX_POLL_MS = 5000;
const BASE_TITLE = "Hermes GO";

/**
 * Drop every Cache Storage entry, the persisted chat images, and tell the service worker to do the
 * same. The images are in IndexedDB rather than any HTTP cache (HG-108), so they have to be cleared
 * by name here — that on-disk copy is the cost of the cache and sign-out is where it is paid back.
 */
async function clearCaches(): Promise<void> {
  try {
    if (typeof caches !== "undefined") {
      for (const key of await caches.keys()) await caches.delete(key);
    }
  } catch {
    /* no Cache Storage */
  }
  await clearMediaCache();
  try {
    navigator.serviceWorker?.controller?.postMessage({ type: "clear" });
  } catch {
    /* no service worker */
  }
}

// List rows may be empty on a successful read. Preserve that distinction across page mounts.
const UNLOADED_SESSIONS: SessionListItem[] = [];

export function App() {
  const route = useRoute();
  const [languagePreference, setLanguagePreference] = useState<LanguagePreference>(readLanguagePreference);
  const [themeMode, setThemeMode] = useState<ThemeMode>(readThemeMode);
  const [fontSize, setFontSize] = useState<FontSize>(readFontSize);
  const [voiceFeedback, setVoiceFeedback] = useState<VoiceFeedback>(readVoiceFeedback);
  const [systemLanguage, setSystemLanguage] = useState(detectLanguage);
  const language = languagePreference === "system" ? systemLanguage : effectiveLanguage(languagePreference);
  const t = translator(language);
  const [phase, setPhase] = useState<Phase>({ name: "boot" });
  const [account, setAccount] = useState<PublicAccount | null>(null);
  const [profileSyncEnabled, setProfileSyncEnabled] = useState(false);
  const [modelSyncEnabled,setModelSyncEnabled]=useState(false);
  const [modelSyncView,setModelSyncView]=useState<ModelSyncView|undefined>();
  const [modelSyncLoadedFor,setModelSyncLoadedFor]=useState<string|null>(null);
  const modelSync=useRef<AccountModelPreferences|null>(null);
  const [profileSyncStatus, setProfileSyncStatus] = useState<ProfileSyncStatus>({ pending: false, error: null });
  const profileSync = useRef<AccountProfileSyncClient | null>(null);
  const [profileSyncRevisions, setProfileSyncRevisions] = useState<{ nameRevision: string; avatarRevision: string } | undefined>();
  const [pushRoute,setPushRoute] = useState<ReturnType<typeof pendingPushTarget>>(null);
  const [pushEnabled,setPushEnabled] = useState(false);
  const [pickingDevice, setPickingDevice] = useState(false);
  const [pickerError, setPickerError] = useState<AppError | null>(null);
  const [devices, setDevices] = useState<AccountDevice[]>([]);
  const [device, setDevice] = useState<AccountDevice | null>(null);
  useEffect(() => { discardChatSends(account?.id, device?.deviceId); }, [account?.id, device?.deviceId]);
  const [sessions, setSessions] = useState<SessionListItem[]>(UNLOADED_SESSIONS);
  const sessionListScope = useMemo(() => ({}), [account?.id, device?.deviceId, device?.generation]);
  const currentSessionListScope = useRef(sessionListScope);
  currentSessionListScope.current = sessionListScope;
  const [inbox, dispatchInbox] = useReducer(reduceInbox, initialInbox);
  const [live, setLive] = useState<{ open: ReadonlySet<string>; settled: LiveSettled }>({
    open: new Set(),
    settled: new Map(),
  });
  const profileCatalog = useProfileCatalog(client, account?.id, device?.deviceId);
  const profileDisplay = useScopedProfilePreferences(account?.id, device?.deviceId, profileCatalog);
  const [toast, setToast] = useState<{ id: string; profile: string | null; deviceId: string; title: string; waiting: boolean; event: LifecycleEvent["event"] } | null>(null);
  const [pinReveal, setPinReveal] = useState<{ token: string }>();
  const [pinBusy, setPinBusy] = useState(false);
  const [pinFailed, setPinFailed] = useState(false);
  const pinAbort = useMemo(() => new AbortController(), [sessionListScope]);
  const livePinAbort = useRef(pinAbort);
  livePinAbort.current = pinAbort;
  const pinLock = useRef<AbortController | null>(null);
  const currentRows = useRef(sessions);
  currentRows.current = sessions;
  useEffect(() => {
    setPinBusy(false);
    setPinFailed(false);
    return () => pinAbort.abort();
  }, [pinAbort]);
  const [collapsed, setCollapsed] = useState<ReadonlySet<GroupId>>(new Set());
  const [projectFilter, setProjectFilter] = useState<ProjectFilter | null>(null);
  const [listSearchSeed, setListSearchSeed] = useState<string | null>(null);
  const [chatSearchSeed, setChatSearchSeed] = useState<string | null>(null);
  const [listSegment, setListSegment] = useState<"chats" | "bots">("chats");
  const [features, setFeatures] = useState<ReadonlySet<WebDeviceFeature>>(new Set());
  const [flashMessage, setFlashMessage] = useState<{ id: number; text: string; error: boolean } | null>(null);
  /** Where the user was headed before sign-in / device choice (select-only, never an action). */
  const intended = useRef<Route>(currentRoute());
  const signingOut = useRef(false);
  const pickerRequest = useRef(0);
  const coldStart = useRef(true);
  const [starting, setStarting] = useState(true);
  const bootRequest = useRef(0);
  const failStartup = useCallback((error: AppError) => {
    if (!coldStart.current || (window.hermesStartup && !window.hermesStartup.pending)) return;
    bootRequest.current++;
    cancelSessionLoads(client);
    window.hermesStartup?.fail(error);
    setPhase({ name: "failed", error });
  }, []);
  const reportStartup = useCallback((error?: AppError | null) => {
    if (!coldStart.current || (window.hermesStartup && !window.hermesStartup.pending)) return;
    if (error) { failStartup(error); return; }
    coldStart.current = false;
    setStarting(false);
    window.hermesStartup?.complete();
  }, [failStartup]);
  const startup = useMemo(() => ({ target: route.name, report: reportStartup }), [route.name, reportStartup]);

  useEffect(() => {
    document.documentElement.lang = language === "en" ? "en" : "zh-CN";
    window.hermesStartup?.language(language);
  }, [language]);
  useEffect(() => {
    applyTheme(themeMode);
    const media = window.matchMedia?.("(prefers-color-scheme: dark)");
    const update = () => applyTheme(themeMode, media?.matches ?? false);
    media?.addEventListener?.("change", update);
    return () => media?.removeEventListener?.("change", update);
  }, [themeMode]);
  useEffect(() => {
    applyFontSize(fontSize);
  }, [fontSize]);
  useEffect(() => {
    const update = () => setSystemLanguage(detectLanguage());
    window.addEventListener("languagechange", update);
    return () => window.removeEventListener("languagechange", update);
  }, []);

  function chooseTheme(mode: ThemeMode) { saveThemeMode(mode); setThemeMode(mode); }
  function chooseFontSize(size: FontSize) { saveFontSize(size); setFontSize(size); }
  function chooseVoiceFeedback(choice: VoiceFeedback) { saveVoiceFeedback(choice); setVoiceFeedback(choice); }
  function chooseLanguage(choice: LanguagePreference) { saveLanguagePreference(choice); setLanguagePreference(choice); }

  const currentSessionId = route.name === "chat" ? route.sessionId : null;

  // ---- boot ----

  const loadDevices = useCallback(async (preferPicker = false, currentAttempt: () => boolean = () => true) => {
    try {
      const { items } = await client.devices();
      if (!currentAttempt()) return;
      const target = pendingPushTarget();
      const current = await client.webSession();
      if (!currentAttempt()) return;
      setDevices(items);
      const notificationDevice = target && current.session.authenticated && target.accountId === current.session.account.id ? items.find((d)=>d.deviceId === target.deviceId) : undefined;
      if (target && notificationDevice) {
        clearPushTarget();
        setPushRoute(target);
        setDevice(notificationDevice);
        writeStoredDevice(notificationDevice.deviceId);
        setSessions(UNLOADED_SESSIONS);
        intended.current = {name:"chat",sessionId:target.sessionId};
        navigate(intended.current,{replace:true});
        setPhase({name:"ready"});
        return;
      }
      if (target && current.session.authenticated) clearPushTarget();
      const chosen = preferPicker ? null : autoSelectDevice(items, readStoredDevice());
      if (chosen) {
        setDevice(chosen);
        writeStoredDevice(chosen.deviceId);
        setPhase({ name: "ready" });
      } else {
        setPhase({ name: "pick-device", error: null });
      }
    } catch (e) {
      if (!currentAttempt()) return;
      setPhase({ name: "pick-device", error: toAppError(e, "account") });
    }
  }, []);

  const boot = useCallback(async () => {
    if (coldStart.current && window.hermesStartup && !window.hermesStartup.pending) return;
    const request = ++bootRequest.current;
    cancelSessionLoads(client);
    const currentAttempt = () => request === bootRequest.current && (!window.hermesStartup || window.hermesStartup.pending || !coldStart.current);
    setPhase({ name: "boot" });
    setSessions(UNLOADED_SESSIONS);
    setDevice(null);
    setDevices([]);
    try {
      const caps = await client.capabilities();
      if (!currentAttempt()) return;
      setModelSyncEnabled(caps.accountAuth.modelPreferencesSync?.version===1 && caps.accountAuth.modelPreferencesSync.maxModels===500 && caps.accountAuth.modelPreferencesSync.retentionDays===90);
      if (!supportsWebDeviceAccess(caps)) {
        setPhase({ name: "disabled" });
        return;
      }
      setFeatures(webDeviceFeatures(caps));
      setProfileSyncEnabled(caps.accountAuth.accountDataSync?.version === 1 && caps.accountAuth.accountDataSync.entities.includes("accountProfile"));
      let web = await client.webSession();
      if (!currentAttempt()) return;
      // Not authenticated at boot usually means only that the 15-minute access cookie lapsed
      // while the app was closed. The refresh cookie is good for 30 days: use it before asking
      // anyone to sign in again.
      if (!web.session.authenticated && (await client.resume())) {
        if (!currentAttempt()) return;
        web = await client.webSession();
      }
      if (!currentAttempt()) return;
      if (!web.session.authenticated) {
        void resetPushWorker().catch(()=>undefined);
        setPhase({ name: "signed-out", reason: null });
        return;
      }
      setAccount(web.session.account);
      await loadDevices(false, currentAttempt);
    } catch (e) {
      if (!currentAttempt()) return;
      failStartup(toAppError(e, "account"));
    }
  }, [loadDevices, failStartup]);

  useEffect(() => {
    const unbind = window.hermesStartup?.bind(() => void boot(), () => {
      bootRequest.current++;
      cancelSessionLoads(client);
      setPhase({ name: "failed", error: appError("HR-WEB-013") });
    });
    void boot();
    const unsubscribe = client.onSignedOut((error) => {
      livePinAbort.current.abort();
      cancelSessionLoads(client);
      clearAllPins();
      bootRequest.current++;
      profileSync.current?.stop();
      profileSync.current = null;
      void clearAccountProfileSync().catch(() => undefined);
      modelSync.current?.stop();modelSync.current=null;setModelSyncView(undefined);
      void clearModelPreferences(false).catch(()=>undefined);
      void clearVoiceRecordings().catch(() => undefined);
      discardChatSends();
      discardSendFeedback();
      void clearSendJournal().catch(() => {});
      clearConversationMemory();
      if (signingOut.current) return;
      setPushEnabled(false);
      void resetPushWorker().catch(()=>undefined);
      setPickingDevice(false);
      setAccount(null);
      setDevice(null);
      setSessions(UNLOADED_SESSIONS);
      setPhase({ name: "signed-out", reason: reasonFor(error) });
    });
    const remoteLogout = (event: StorageEvent) => {
      if (event.key !== PROFILE_SYNC_LOGOUT || !event.newValue || event.newValue === event.oldValue) return;
      livePinAbort.current.abort();
      // This signal is shared with the durable queue. Hide private state even if this tab is
      // offline; do not sign the server out again or rebroadcast a new logout generation.
      modelSync.current?.stop();modelSync.current=null;setModelSyncView(undefined);
      void clearModelPreferences(false).catch(()=>undefined);
      bootRequest.current++;
      pickerRequest.current++;
      cancelSessionLoads(client);
      client.stopKeepAlive();
      profileSync.current?.stop();
      profileSync.current = null;
      clearPushTarget();
      void resetPushWorker().catch(() => undefined);
      void clearCaches();
      clearAllPins();
      clearAllDrafts();
      void clearVoiceRecordings().catch(() => undefined);
      discardChatSends();
      discardSendFeedback();
      void clearSendJournal().catch(() => {});
      clearConversationMemory();
      clearPageSnapshots();
      clearPrompts();
      clearLocalPrefs();
      clearBotNotices();
      writeStoredDevice(null);
      setCollapsed(new Set());
      setProjectFilter(null);
      setToast(null);
      setPushEnabled(false);
      setPickingDevice(false);
      setAccount(null);
      setDevice(null);
      setDevices([]);
      setSessions(UNLOADED_SESSIONS);
      intended.current = { name: "list" };
      setPhase({ name: "signed-out", reason: null });
    };
    window.addEventListener("storage", remoteLogout);
    return () => { bootRequest.current++; unbind?.(); unsubscribe(); window.removeEventListener("storage", remoteLogout); };
  }, [boot]);

  useEffect(() => {
    if (["signed-out", "pick-device", "disabled"].includes(phase.name)) reportStartup();
  }, [phase.name, reportStartup]);

  // Route guard: /app/login is only meaningful while signed out; once ready, go where intended.
  useEffect(() => {
    if (phase.name === "signed-out" && route.name !== "login") {
      intended.current = route;
      navigate({ name: "login" }, { replace: true });
    } else if (phase.name === "ready" && route.name === "login") {
      const target = intended.current.name === "login" ? { name: "list" as const } : intended.current;
      navigate(target, { replace: true });
    }
  }, [phase.name, route]);

  // ---- inbox polling (only while visible and signed in with a Mac) ----

  const inboxRef = useRef(inbox);
  inboxRef.current = inbox;
  const currentRef = useRef(currentSessionId);
  currentRef.current = currentSessionId;
  const profileRef = useRef<string | null>(null);
  profileRef.current = route.name === "chat" && route.profile ? route.profile : pushRoute && pushRoute.sessionId === currentSessionId && pushRoute.deviceId === device?.deviceId
    ? pushRoute.profile : explicitProfile(sessions.find((s)=>s.id === currentSessionId));

  useEffect(() => {
    if (phase.name !== "ready" || !device) return;
    const deviceId = device.deviceId;
    let stopped = false;
    let timer: ReturnType<typeof setTimeout> | null = null;
    const apply = (action: InboxAction) => {
      inboxRef.current = reduceInbox(inboxRef.current, action);
      dispatchInbox(action);
    };
    const poll = async () => {
      timer = null;
      if (stopped || document.visibilityState !== "visible") return;
      try {
        for (let guard = 0; guard < 10 && !stopped; guard++) {
          const before = inboxRef.current;
          const page = await client.lifecycleEvents(before.cursor, 200);
          apply({ type: "page", events: page.events, nextCursor: page.nextCursor, deviceId, currentSessionId: currentRef.current ? inboxKey(currentRef.current, profileRef.current) : null });
          if (before.primed) {
            const events = page.events.map((e)=>e.event).filter((e)=>e?.deviceId === deviceId);
            const result = pushEnabled && account ? await messagePushWorker({type:"push-foreground",accountId:account.id,
              currentSessionId:currentRef.current,currentDeviceId:deviceId,currentProfile:profileRef.current,events}).catch(()=>null) : null;
            if (!stopped) announce(result?.eventIds ? events.filter((e)=>result.eventIds!.includes(e.eventId)) : events);
          }
          const ids = undeliveredIds(page.events);
          if (ids.length) void client.ackEvents(ids).catch(() => undefined);
          if (!page.hasMore || page.nextCursor <= before.cursor) break;
        }
        if (!inboxRef.current.primed) apply({ type: "primed" });
      } catch {
        /* the inbox is best-effort; the next tick retries */
      }
      if (!stopped) timer = setTimeout(poll, INBOX_POLL_MS);
    };
    const onVisible = () => {
      if (document.visibilityState === "visible" && !timer) void poll();
    };
    void poll();
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      stopped = true;
      if (timer) clearTimeout(timer);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, [phase.name, device?.deviceId,account?.id,pushEnabled]);

  function announce(events: LifecycleEvent[]) {
    for (const e of events) {
      if (e.storedSessionId === currentRef.current && e.profile === profileRef.current) continue;
      if (!["run.waiting","run.completed","run.interrupted","run.unknown"].includes(e.event)) continue;
      setToast({ id: e.storedSessionId, profile: e.profile ?? null, deviceId: e.deviceId, title: e.title || t("一个会话", "A conversation"), waiting: e.event === "run.waiting",event:e.event });
    }
  }

  useEffect(() => {
    if (!toast) return;
    const timer = setTimeout(() => setToast(null), 8000);
    return () => clearTimeout(timer);
  }, [toast]);

  // ---- foreground notices: title + app badge ----

  const needsYou = useMemo(() => deriveNeedsYou(inbox, live.open, live.settled), [inbox, live]);
  const count = noticeCount(inbox, currentSessionId);
  useEffect(() => {
    document.title = count > 0 ? `(${count}) ${BASE_TITLE}` : BASE_TITLE;
    const nav = navigator as Navigator & { setAppBadge?: (n?: number) => Promise<void>; clearAppBadge?: () => Promise<void> };
    try {
      // The worker owns account-wide unread state when available; selected-Mac polling must not erase it.
      if (pushEnabled) return;
      if (count > 0) void nav.setAppBadge?.(count)?.catch(() => undefined);
      else void nav.clearAppBadge?.()?.catch(() => undefined);
    } catch {
      /* unsupported */
    }
  }, [count,pushEnabled]);

  useEffect(() => {
    if (!account || phase.name !== "ready" || !("serviceWorker" in navigator)) return;
    let active = true;
    void bindPushWorker(client).then((config)=>{if(active)setPushEnabled(Boolean(config.registration));},()=>{if(active)setPushEnabled(false);});
    return () => {active=false;};
  },[account?.id,phase.name]);

  useEffect(() => {
    const changed = (event: Event) => setPushEnabled(Boolean((event as CustomEvent).detail));
    window.addEventListener("hermes-push-state",changed);
    return () => window.removeEventListener("hermes-push-state",changed);
  },[]);

  useEffect(() => {
    if (!profileSyncEnabled || !account?.id || signingOut.current) return;
    const owner = account.id;
    setProfileSyncStatus({ pending: false, error: null });
    setProfileSyncRevisions(undefined);
    const sync = new AccountProfileSyncClient(client, owner, (snapshot) => {
      if (!signingOut.current && snapshot.profile) {
        setAccount((current) => current?.id === owner ? snapshot.profile!.account : current);
        setProfileSyncRevisions({ nameRevision: snapshot.profile.nameRevision, avatarRevision: snapshot.profile.avatarRevision });
      }
    }, setProfileSyncStatus);
    profileSync.current = sync;
    void sync.start();
    return () => { sync.stop(); if (profileSync.current === sync) profileSync.current = null; };
  }, [profileSyncEnabled, account?.id]);

  useEffect(()=>{
    if(!account?.id||signingOut.current)return;
    const owner=account.id;
    setModelSyncView(undefined);setModelSyncLoadedFor(null);
    const sync=new AccountModelPreferences(client,owner,modelSyncEnabled,(view)=>{
      if(!signingOut.current){setModelSyncView(view);setModelSyncLoadedFor(owner);}
    });modelSync.current=sync;void sync.start();
    return()=>{sync.stop();if(modelSync.current===sync)modelSync.current=null;};
  },[account?.id,modelSyncEnabled]);

  // ---- actions ----

  const signOut = useCallback(async () => {
    signingOut.current = true;
    livePinAbort.current.abort();
    cancelSessionLoads(client);
    discardChatSends();
    discardSendFeedback();
    profileSync.current?.stop();
    profileSync.current = null;
    await clearAccountProfileSync().catch(() => undefined);
    modelSync.current?.stop();modelSync.current=null;setModelSyncView(undefined);
    await clearModelPreferences(false).catch(()=>undefined);
    pickerRequest.current++;
    try {
      // Sign-out is a CSRF-checked mutation: make sure the access cookie is fresh first.
      const expires = client.accessExpiresAt;
      if (expires === null || expires - Date.now() < 60_000) {
        await client.refresh().catch(() => undefined);
      }
      await disablePush(client).catch(() => undefined);
      await client.signOut().catch(() => undefined);
    } finally {
      cancelSessionLoads(client);
      clearPushTarget();
      await clearCaches();
      clearAllPins();
      clearAllDrafts();
      void clearVoiceRecordings().catch(() => undefined);
      discardChatSends();
      discardSendFeedback();
      void clearSendJournal().catch(() => {});
      clearConversationMemory();
      clearPageSnapshots();
      clearPrompts();
      clearLocalPrefs();
      clearBotNotices();
      setCollapsed(new Set());
      setProjectFilter(null);
      writeStoredDevice(null);
      setPickingDevice(false);
      setAccount(null);
      setDevice(null);
      setDevices([]);
      setSessions(UNLOADED_SESSIONS);
      intended.current = { name: "list" };
      setPhase({ name: "signed-out", reason: null });
      signingOut.current = false;
    }
  }, []);

  const authLost = useCallback(() => {
    // The signed-out listener moves to the login page when the refresh is refused.
    client.refresh().catch(() => undefined);
  }, []);

  // A chat that saw its question settle knows better than the inbox entry it has already outlived.
  const reportLiveQuestion = useCallback((id: string, report: LiveQuestionReport) => {
    setLive((prev) => applyLiveReport(prev, id, report, settledMark(inboxRef.current, id)));
  }, []);

  const markSeen = useCallback((id: string, profile: string | null = null) => {
    dispatchInbox({ type: "seen", storedSessionId: inboxKey(id, profile) });
    if (device) void messagePushWorker({type:"push-read",deviceId:device.deviceId,sessionId:id,profile:profile ?? "default"}).catch(()=>undefined);
  },[device?.deviceId]);

  function onSignedIn(result: WebSignInResponse) {
    setAccount(result.account);
    void loadDevices();
  }

  async function refreshPicker() {
    const request = ++pickerRequest.current;
    try {
      const { items } = await client.devices();
      if (request !== pickerRequest.current) return;
      setDevices(items);
      setPickerError(null);
      if (device && !items.some((item) => item.deviceId === device.deviceId)) {
        discardChatSends();
        discardSendFeedback();
        setDevice(null);
        writeStoredDevice(null);
        setPickingDevice(false);
        setPhase({ name: "pick-device", error: null });
      }
    } catch (error) { if (request === pickerRequest.current) setPickerError(toAppError(error, "account")); }
  }

  function selectDevice(chosen: AccountDevice) {
    pickerRequest.current++;
    setPickingDevice(false);
    if (device?.deviceId === chosen.deviceId) return;
    livePinAbort.current.abort();
    cancelSessionLoads(client);
    discardChatSends(account?.id, chosen.deviceId);
    discardSendFeedback(account?.id, chosen.deviceId);
    setPushRoute(null);
    writeStoredDevice(chosen.deviceId);
    setDevice(chosen);
    setSessions(UNLOADED_SESSIONS);
    setProjectFilter(null);
    if (device && (route.name === "chat" || route.name === "new")) navigate({name:"list"});
    setPhase({ name: "ready" });
  }

  const deviceId = device?.deviceId ?? null;
  const pinCache = useMemo(() => ({ last: new Set<string>() }), [sessionListScope]);
  const pinnedTokens = useMemo(() => displayedPins(sessions, pinCache.last), [sessions, pinCache]);
  useEffect(() => { pinCache.last = pinnedTokens; }, [pinCache, pinnedTokens]);
  const isPinned = useCallback((row: SessionListItem) => pinnedTokens.has(pinToken(row)), [pinnedTokens]);
  const pinScopeActive = () => !pinAbort.signal.aborted && currentSessionListScope.current === sessionListScope;
  async function applyPins(rows: SessionListItem[], selected?: Set<string>) {
    if (!deviceId || !pinScopeActive() || pinLock.current === pinAbort) return;
    pinLock.current = pinAbort;
    setPinBusy(true);
    // Capture the requested direction from the visible menu before any asynchronous resolution.
    const target = selected !== undefined || !rows.some(isPinned);
    let failed = false;
    let revealToken: string | undefined;
    let storageFailed = false;
    let attempted = false;
    try {
      const expected = new Map<string, boolean>();
      for (let row of rows) {
        if (!pinScopeActive()) return;
        if (!selected && row.pinned === undefined) {
          const lookup = await loadSessions(client, deviceId, { afterMutation: true });
          if (!pinScopeActive()) return;
          setSessions(lookup);
          currentRows.current = lookup;
          // An unknown flag may still have a warm marker. Never invert a fresh status.
          const found = lookup.find(s => pinToken(s) === pinToken(row));
          if ((!row.profile && !row.is_default_profile) || typeof found?.pinned !== "boolean") throw new Error("pin status unknown");
          if (found.pinned === target) continue;
          row = found;
        }
        const token = pinToken(row);
        const matches = () => pinScopeActive() && currentRows.current.some(current =>
          pinToken(current) === token && pinRoot(current) === pinRoot(row) && current.pinned === row.pinned &&
          (!selected || (current.title === row.title && current.runtime_revision === row.runtime_revision)));
        try {
          if (!selected || (selected.has(token) && row.pinned === false)) {
            attempted = true;
            await writePin(client, deviceId, row, target, pinAbort.signal, matches);
            expected.set(JSON.stringify([row.is_default_profile ? "default" : row.profile, pinRoot(row)]), target);
          }
          if (pinScopeActive() && !retirePin(deviceId, token)) storageFailed = true;
        } catch {
          failed = true;
        }
      }
      if (attempted && pinScopeActive()) {
        const fresh = await loadSessions(client, deviceId, { afterMutation: true });
        if (pinScopeActive()) {
          setSessions(fresh);
          for (const row of fresh) {
            const key = JSON.stringify([row.is_default_profile ? "default" : row.profile, pinRoot(row)]);
            if (expected.has(key) && expected.get(key) === row.pinned) {
              if (target) revealToken ??= pinToken(row);
              expected.delete(key);
            }
          }
          if (expected.size) failed = true;
        }
      }
    } catch {
      failed = true;
    } finally {
      if (pinScopeActive()) {
        pinLock.current = null;
        setPinBusy(false);
        setPinFailed(failed);
        if (storageFailed) flash(appError("HR-SESS-033"));
        if (attempted && !failed && !storageFailed) {
          if (revealToken) setPinReveal({ token: revealToken });
          flash(target ? t("已置顶", "Pinned") : t("已取消置顶", "Unpinned"));
        }
      }
    }
  }
  async function refreshPins() {
    if (!deviceId) return;
    try {
      const fresh = await loadSessions(client, deviceId, { afterMutation: true });
      if (pinScopeActive()) { setSessions(fresh); setPinFailed(false); }
    } catch { if (pinScopeActive()) setPinFailed(true); }
  }
  const toggleGroup = useCallback((id: GroupId) => {
    setCollapsed((prev) => {
      const next = new Set(prev);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  }, []);
  const flashSeq = useRef(0);
  const flash = useCallback((message: string | AppError) => {
    const id = ++flashSeq.current;
    setFlashMessage(typeof message === "string" ? { id, text: message, error: false } : { id, text: display(message, language), error: true });
  }, [language]);
  useEffect(() => {
    if (!flashMessage) return;
    const timer = setTimeout(() => setFlashMessage((m) => (m?.id === flashMessage.id ? null : m)), flashMessage.error ? 4000 : 1600);
    return () => clearTimeout(timer);
  }, [flashMessage]);

  const value: AppContextValue = {
    profileCatalog,
    client,
    language,
    languagePreference,
    setLanguagePreference: chooseLanguage,
    themeMode,
    setThemeMode: chooseTheme,
    fontSize,
    setFontSize: chooseFontSize,
    voiceFeedback,
    setVoiceFeedback: chooseVoiceFeedback,
    t,
    account,
    updateAccount: (next) => setAccount((current) => current?.id === next.id && !signingOut.current ? next : current),
    profileSyncStatus: profileSyncEnabled ? profileSyncStatus : undefined,
    profileSyncRevisions: profileSyncEnabled ? profileSyncRevisions : undefined,
    modelSync: account && modelSyncLoadedFor!==account.id
      ? {view:{owner:account.id,enabled:false,ready:false,rows:[],pending:[],error:null},client:null}
      : modelSyncView?.owner===account?.id && modelSyncView
        ? {view:{...modelSyncView,enabled:modelSyncEnabled && modelSyncView.enabled},client:modelSync.current}:undefined,
    saveAccountProfile: async (displayName, avatar, baseRevision) => {
      if (profileSyncEnabled) {
        if (!profileSync.current) throw appError("HR-SYNC-007");
        return profileSync.current.save(displayName, avatar, baseRevision ?? "0");
      }
      const next = avatar ? await client.uploadAccountAvatar(avatar) : await client.updateAccountProfile(displayName ?? "");
      if (!signingOut.current) setAccount((current) => current?.id === next.account.id ? next.account : current);
      return true;
    },
    devices,
    device,
    chooseDevice: () => {
      setPickerError(null);
      setPickingDevice(true);
      void refreshPicker();
    },
    inbox,
    needsYou,
    reportLiveQuestion,
    markSeen,
    sessions,
    hasSessionListResult: sessions !== UNLOADED_SESSIONS,
    setSessions: (rows) => {
      if (currentSessionListScope.current === sessionListScope) setSessions(rows);
    },
    isPinned,
    togglePin: row => void applyPins([row]),
    importPins: (rows, selected) => void applyPins(rows, selected),
    pinBusy: pinBusy || pinFailed,
    ...(pinReveal ? {pinReveal} : {}),
    collapsed,
    toggleGroup,
    projectFilter,
    setProjectFilter,
    listSearchSeed,
    setListSearchSeed,
    chatSearchSeed,
    setChatSearchSeed,
    listSegment,
    setListSegment,
    features,
    flash,
    signOut,
    authLost,
  };

  return <AppContext.Provider value={value}><StartupContext.Provider value={starting ? startup : null}>{renderPhase()}</StartupContext.Provider></AppContext.Provider>;

  function renderPhase() {
    switch (phase.name) {
      case "boot":
        if (window.hermesStartup) return null;
        return (
          <div class="full-center">
            <span class="spinner" aria-label={t("正在加载", "Loading")} />
          </div>
        );
      case "disabled":
        return (
          <div class="full-center notice-page">
            <h1 class="notice-title">Hermes GO</h1>
            <p class="notice-body">
              {t("这个 Relay 还没有开启网页版。请使用 Hermes GO Android 应用。", "The web app is not enabled on this Relay yet. Use the Hermes GO Android app.")}
            </p>
            <ErrorNotice error={appError("HR-WEB-001", "capabilities: accountAuth.webDeviceAccess is not enabled")} language={language} />
          </div>
        );
      case "failed":
        if (window.hermesStartup) return null;
        return (
          <div class="full-center notice-page">
            <h1 class="notice-title">Hermes GO</h1>
            <ErrorNotice error={phase.error} language={language} onRetry={() => void boot()} />
          </div>
        );
      case "signed-out":
        return <Login client={client} language={language} t={t} reason={phase.reason} onSignedIn={onSignedIn} />;
      case "pick-device":
        return (
          <DevicePicker
            devices={devices}
            selectedId={device?.deviceId ?? readStoredDevice()}
            language={language}
            t={t}
            error={phase.error}
            onRetry={() => void loadDevices(true)}
            onSelect={selectDevice}
            onSignOut={() => void signOut()}
          />
        );
      case "ready":
        return (
          <>
            {pickingDevice ? <div class="device-picker-overlay" role="dialog" aria-modal="true" aria-label={t("选择 Mac","Choose a Mac")}><DevicePicker devices={devices} selectedId={device?.deviceId ?? null}
              language={language} t={t} error={pickerError} onRetry={() => void refreshPicker()}
              onSelect={selectDevice} onSignOut={() => void signOut()} onBack={() => {pickerRequest.current++;setPickingDevice(false);}} /></div> : null}
            <div style={{display:"contents"}} inert={pickingDevice}>
            {toast && toast.deviceId === device?.deviceId && !(toast.profile ? profileDisplay.hidden(toast.profile) : profileDisplay.hasHidden) ? (
              <SessionToast
                title={toast.title}
                waiting={toast.waiting}
                event={toast.event}
                t={t}
                onOpen={() => {
                  setToast(null);
                  navigate({ name: "chat", sessionId: toast.id, profile: toast.profile ?? undefined });
                }}
                onClose={() => setToast(null)}
              />
            ) : null}
            {pinFailed ? <Sheet title={t("会话操作", "Session operation")} closeLabel={t("关闭", "Close")} onClose={() => setPinFailed(false)}>
              <ErrorNotice error={appError("HR-SESS-032")} language={language} onRetry={() => void refreshPins()} />
              <SheetAction label={t("刷新状态", "Refresh state")} onClick={() => void refreshPins()} />
            </Sheet> : null}
            {flashMessage ? (
              <div class={`flash${flashMessage.error ? " error" : ""}`} role="status" key={flashMessage.id}>
                {flashMessage.text}
              </div>
            ) : null}
            {route.name === "archived" ? (
              <ArchivedPage />
            ) : route.name === "account" ? (
              <AccountPage />
            ) : (
              <ConversationWorkspace key={`${account?.id}:${device?.deviceId}`} route={route}>
                {route.name === "chat" || route.name === "new" ? <ChatPage key={device?.deviceId} sessionId={route.name === "chat" ? route.sessionId : null} profileHint={route.profile ? route.profile : pushRoute && pushRoute.deviceId === device?.deviceId && route.name === "chat" && pushRoute.sessionId === route.sessionId ? pushRoute.profile : undefined} /> : null}
              </ConversationWorkspace>
            )}
            </div>
          </>
        );
    }
  }
}

/** Why the session ended, for the sign-in banner (DESIGN §5.19). */
function reasonFor(error: GatewayHttpError): AppError {
  const code = error.code;
  if (code === "HR-AUTH-004" || code === "HR-AUTH-005") return appError(code, `refresh ${error.status}`);
  return appError("HR-AUTH-003", `refresh ${error.status}${code ? ` ${code}` : ""}`);
}
