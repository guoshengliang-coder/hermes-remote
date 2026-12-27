import { createHash } from "node:crypto";
import { lstat, readFile } from "node:fs/promises";
import path from "node:path";
import { renderDeployGatewayEnvironment } from "./deploy-system.mjs";
import { OpsError } from "./errors.mjs";

const LINK_ORIGIN = "https://go.mrlgs.net";
const LINK_DIR = "/var/lib/hermes-go/transcripts/data";
const LINK_LINES = [`TRANSCRIPT_LINK_ORIGIN=${LINK_ORIGIN}`, `TRANSCRIPT_LINK_DIR=${LINK_DIR}`];
const linkSuffix = inspected => inspected.values?.TRANSCRIPT_LINK_ORIGIN === LINK_ORIGIN
  ? LINK_LINES.join("\n") + "\n" : "";

const VOICE_KEY = "DOUBAO_ASR_API_KEY_FILE";
const VOICE_FILE = "/run/hermes-go/secrets/doubao-asr-api-key";
const VOICE_LINE = `${VOICE_KEY}=${VOICE_FILE}\n`;
const voiceSuffix = (inspected) => inspected?.values?.[VOICE_KEY] === VOICE_FILE ? VOICE_LINE : "";

// Web Push is independent of Android FCM. Preserve an explicitly provisioned suffix through
// routine releases; older environments stay byte-compatible and default off.
const WEB_PUSH_KEYS = ["ACCOUNT_WEB_PUSH_ENABLED", "ACCOUNT_WEB_PUSH_PUBLIC_KEY_FILE", "ACCOUNT_WEB_PUSH_PRIVATE_KEY_FILE", "ACCOUNT_WEB_PUSH_SUBJECT"];
const WEB_PUSH_FILES = ["/run/hermes-go/secrets/web-push-public-key", "/run/hermes-go/secrets/web-push-private-key"];
const webPushSuffix = (inspected) => inspected?.values?.ACCOUNT_WEB_PUSH_ENABLED !== undefined
  ? WEB_PUSH_KEYS.map((key) => `${key}=${inspected.values[key]}\n`).join("") : "";

// HG-216: optional, explicitly provisioned account-profile switch. Absence remains byte-compatible/off.
const PROFILE_SYNC_KEY = "ACCOUNT_DATA_SYNC_ENABLED";
const profileSyncSuffix = (inspected) => {
  const value = inspected?.values?.[PROFILE_SYNC_KEY];
  if (value === undefined) return "";
  if (value !== "0" && value !== "1") fail("production_release_email_environment_invalid");
  return `${PROFILE_SYNC_KEY}=${value}\n`;
};

const MODEL_SYNC_KEY = "ACCOUNT_MODEL_SYNC_ENABLED";
const modelSyncSuffix = (inspected) => {
  const value = inspected?.values?.[MODEL_SYNC_KEY];
  if (value === undefined) return "";
  if (value !== "0" && value !== "1") fail("production_release_email_environment_invalid");
  return `${MODEL_SYNC_KEY}=${value}\n`;
};

const EMAIL_KEYS = Object.freeze([
  "PORT",
  "HOST",
  "APP_TOKEN_FILE",
  "CONNECTOR_TOKEN_FILE",
  "INTERNAL_STATUS_TOKEN_FILE",
  "DEFAULT_DEVICE_ID",
  "LIFECYCLE_EVENT_STORE_FILE",
  "GATEWAY_LOG_LEVEL",
  "ACCOUNT_AUTH_ENABLED",
  "ACCOUNT_BINDING_ENABLED",
  "ACCOUNT_MULTI_DEVICE_ENABLED",
  "ACCOUNT_DEVICE_SHARING_ENABLED",
  "ACCOUNT_EMAIL_OTP_ENABLED",
  "ACCOUNT_RESEND_WEBHOOK_ENABLED",
  "ACCOUNT_GOOGLE_AUTH_ENABLED",
  "ACCOUNT_IDENTITY_MANAGEMENT_ENABLED",
  "ACCOUNT_WEB_ACCOUNT_CENTER_ENABLED",
  "ACCOUNT_WEB_SESSION_ENABLED",
  "ACCOUNT_DELETION_ENABLED",
  "ACCOUNT_DESKTOP_MANAGED_INSTALL_ENABLED",
  "ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED",
  "ACCOUNT_DATABASE_URL_FILE",
  "ACCOUNT_TOKEN_HASH_KEY_FILE",
  "ACCOUNT_EMAIL_OTP_HASH_KEY_FILE",
  "ACCOUNT_RESEND_API_KEY_FILE",
  "ACCOUNT_RESEND_WEBHOOK_SECRET_FILE",
  "ACCOUNT_EMAIL_FROM_FILE",
  "ACCOUNT_EMAIL_OTP_ISSUER",
  "ACCOUNT_DATABASE_SSL",
  "ACCOUNT_DATABASE_POOL_SIZE",
  "ACCOUNT_DATABASE_CONNECT_TIMEOUT_MS",
  "ACCOUNT_TRUST_LOOPBACK_PROXY",
  "ACCOUNT_GATEWAY_ORIGIN",
  "ACCOUNT_WEB_ORIGIN",
  "ACCOUNT_SHARING_ACCOUNT_CENTER_ORIGIN",
  "ACCOUNT_MAX_PENDING_CONNECTOR_PROOFS",
  "ACCOUNT_MAX_UNAUTHENTICATED_CONNECTORS",
  "ACCOUNT_MAX_UNAUTHENTICATED_CONNECTORS_PER_IP",
  "MAX_ACCOUNT_LIFECYCLE_EVENTS",
  "ACCOUNT_LIFECYCLE_RETENTION_DAYS",
  "ACCOUNT_AUDIT_RETENTION_DAYS",
  "MAX_LIFECYCLE_EVENTS",
  "ACCOUNT_WEB_DEVICE_ACCESS_ENABLED",
  "WEB_APP_ENABLED",
  "WEB_APP_DIR",
  "ACCOUNT_PUSH_ENABLED",
  "ACCOUNT_FCM_SERVICE_ACCOUNT_FILE",
]);

// Added for FCM push (HG-94, R5-F9). Environments written before it carry neither key; they read as
// "off" with the pinned key path, so a routine release rewrites them in the current form. The key
// file itself is only read by the Gateway while ACCOUNT_PUSH_ENABLED=1.
const PUSH_KEYS = Object.freeze(["ACCOUNT_PUSH_ENABLED", "ACCOUNT_FCM_SERVICE_ACCOUNT_FILE"]);
const PRE_PUSH_KEYS = Object.freeze(EMAIL_KEYS.filter((key) => !PUSH_KEYS.includes(key)));
export const FCM_SERVICE_ACCOUNT_FILE = "/run/hermes-go/secrets/fcm-service-account";

// Added for the Web app (R5-F7). Environments written before it carry none of the three; they read
// as "off" with the pinned directory, so a routine release rewrites them in the current form.
const WEB_KEYS = Object.freeze(["ACCOUNT_WEB_DEVICE_ACCESS_ENABLED", "WEB_APP_ENABLED", "WEB_APP_DIR"]);
const PRE_WEB_KEYS = Object.freeze(PRE_PUSH_KEYS.filter((key) => !WEB_KEYS.includes(key)));

const ORIGIN_KEYS = Object.freeze([
  "ACCOUNT_WEB_ORIGIN",
  "ACCOUNT_SHARING_ACCOUNT_CENTER_ORIGIN",
]);
const PRE_COMPONENT_KEYS = Object.freeze(PRE_WEB_KEYS.filter((key) => key !== "ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED"));
const PRE_ORIGIN_KEYS = Object.freeze(PRE_WEB_KEYS.filter((key) => !ORIGIN_KEYS.includes(key)));
const LEGACY_EMAIL_KEYS = Object.freeze(PRE_COMPONENT_KEYS.filter((key) => !ORIGIN_KEYS.includes(key)));

const EMAIL_EXACT = Object.freeze({
  HOST: "127.0.0.1",
  APP_TOKEN_FILE: "/run/hermes-go/secrets/app-token",
  CONNECTOR_TOKEN_FILE: "/run/hermes-go/secrets/connector-token",
  INTERNAL_STATUS_TOKEN_FILE: "/run/hermes-go/secrets/internal-status-token",
  LIFECYCLE_EVENT_STORE_FILE: "/var/lib/hermes-go/lifecycle-events.json",
  GATEWAY_LOG_LEVEL: "info",
  ACCOUNT_AUTH_ENABLED: "1",
  ACCOUNT_BINDING_ENABLED: "0",
  ACCOUNT_MULTI_DEVICE_ENABLED: "0",
  ACCOUNT_DEVICE_SHARING_ENABLED: "0",
  ACCOUNT_EMAIL_OTP_ENABLED: "1",
  ACCOUNT_RESEND_WEBHOOK_ENABLED: "1",
  ACCOUNT_GOOGLE_AUTH_ENABLED: "0",
  ACCOUNT_IDENTITY_MANAGEMENT_ENABLED: "0",
  ACCOUNT_WEB_ACCOUNT_CENTER_ENABLED: "0",
  ACCOUNT_WEB_SESSION_ENABLED: "0",
  ACCOUNT_DELETION_ENABLED: "0",
  ACCOUNT_DESKTOP_MANAGED_INSTALL_ENABLED: "0",
  ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED: "0",
  ACCOUNT_DATABASE_URL_FILE: "/run/hermes-go/secrets/account-database-url",
  ACCOUNT_TOKEN_HASH_KEY_FILE: "/run/hermes-go/secrets/account-token-hash-key",
  ACCOUNT_EMAIL_OTP_HASH_KEY_FILE: "/run/hermes-go/secrets/account-email-otp-hash-key",
  ACCOUNT_RESEND_API_KEY_FILE: "/run/hermes-go/secrets/resend-api-key",
  ACCOUNT_RESEND_WEBHOOK_SECRET_FILE: "/run/hermes-go/secrets/resend-webhook-secret",
  ACCOUNT_EMAIL_FROM_FILE: "/run/hermes-go/secrets/account-email-from",
  ACCOUNT_DATABASE_POOL_SIZE: "10",
  ACCOUNT_DATABASE_CONNECT_TIMEOUT_MS: "3000",
  ACCOUNT_TRUST_LOOPBACK_PROXY: "1",
  ACCOUNT_MAX_PENDING_CONNECTOR_PROOFS: "256",
  ACCOUNT_MAX_UNAUTHENTICATED_CONNECTORS: "16",
  ACCOUNT_MAX_UNAUTHENTICATED_CONNECTORS_PER_IP: "4",
  MAX_ACCOUNT_LIFECYCLE_EVENTS: "10000",
  ACCOUNT_LIFECYCLE_RETENTION_DAYS: "30",
  ACCOUNT_AUDIT_RETENTION_DAYS: "180",
  MAX_LIFECYCLE_EVENTS: "10000",
  ACCOUNT_WEB_DEVICE_ACCESS_ENABLED: "0",
  WEB_APP_ENABLED: "0",
  ACCOUNT_FCM_SERVICE_ACCOUNT_FILE: FCM_SERVICE_ACCOUNT_FILE,
});

/**
 * WEB_APP_DIR as the Gateway sees it: the `current` link under the Web app root that deploy
 * bind-mounts read-only at the same path (deploy-system.mjs deployWebAppRoot).
 */
export function productionWebAppDir(config) {
  const installRoot = config?.paths?.installRoot;
  if (typeof installRoot !== "string" || !path.isAbsolute(installRoot)) {
    fail("production_release_install_root_invalid");
  }
  return path.join(installRoot, "web", "current");
}

export async function inspectProductionReleaseEnvironment(config, activeSlot) {
  const selected = config.slots[activeSlot];
  if (!selected) fail("production_release_active_slot_unknown");
  const filePath = path.join(config.paths.configRoot, "slots", activeSlot, "gateway.env");
  const content = await readPrivateEnvironment(filePath);
  const disabled = renderDeployGatewayEnvironment(config, activeSlot);
  if (content === disabled) {
    return Object.freeze({
      mode: "disabled",
      digest: digest(content),
      values: null,
    });
  }
  if (content === disabled + VOICE_LINE) {
    return Object.freeze({
      mode: "disabled", digest: digest(content), values: Object.freeze({ [VOICE_KEY]: VOICE_FILE }),
    });
  }

  const values = parseCanonicalEnvironment(content);
  const origin = publicOrigin(config);
  const bindingEnabled = values.ACCOUNT_BINDING_ENABLED === "1"
    && values.ACCOUNT_DESKTOP_MANAGED_INSTALL_ENABLED === "1";
  const emailOnly = values.ACCOUNT_BINDING_ENABLED === "0"
    && values.ACCOUNT_DESKTOP_MANAGED_INSTALL_ENABLED === "0";
  const multiDeviceEnabled = values.ACCOUNT_MULTI_DEVICE_ENABLED === "1";
  const identityManagementEnabled = values.ACCOUNT_IDENTITY_MANAGEMENT_ENABLED === "1";
  const webAccountCenterEnabled = values.ACCOUNT_WEB_ACCOUNT_CENTER_ENABLED === "1";
  const webSessionEnabled = values.ACCOUNT_WEB_SESSION_ENABLED === "1";
  const identityWebEnabled = identityManagementEnabled && webAccountCenterEnabled && webSessionEnabled;
  const identityWebPartiallyEnabled = identityManagementEnabled || webAccountCenterEnabled || webSessionEnabled;
  const sharingEnabled = values.ACCOUNT_DEVICE_SHARING_ENABLED === "1";
  const desktopComponentInstallEnabled = values.ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED === "1";
  const originKeysMissing = ORIGIN_KEYS.every((key) => values[key] === undefined);
  const originKeysPresent = ORIGIN_KEYS.every((key) => values[key] !== undefined);
  if ((!originKeysMissing && !originKeysPresent) || (originKeysMissing && (identityWebEnabled || sharingEnabled))) {
    fail("production_release_email_environment_invalid");
  }
  if (originKeysMissing) {
    for (const key of ORIGIN_KEYS) values[key] = origin;
  }
  const webAppDir = productionWebAppDir(config);
  if (values.WEB_APP_DIR === undefined) {
    values.ACCOUNT_WEB_DEVICE_ACCESS_ENABLED = "0";
    values.WEB_APP_ENABLED = "0";
    values.WEB_APP_DIR = webAppDir;
  }
  if (values.ACCOUNT_PUSH_ENABLED === undefined) {
    values.ACCOUNT_PUSH_ENABLED = "0";
    values.ACCOUNT_FCM_SERVICE_ACCOUNT_FILE = FCM_SERVICE_ACCOUNT_FILE;
  }
  const webDeviceAccessEnabled = values.ACCOUNT_WEB_DEVICE_ACCESS_ENABLED === "1";
  const webAppEnabled = values.WEB_APP_ENABLED === "1";
  const webEnabled = webDeviceAccessEnabled && webAppEnabled;
  const pushEnabled = values.ACCOUNT_PUSH_ENABLED === "1";
  if ((!bindingEnabled && !emailOnly) || (multiDeviceEnabled && !bindingEnabled)
      || (identityWebPartiallyEnabled && !identityWebEnabled)
      || (identityWebEnabled && !multiDeviceEnabled)
      || (sharingEnabled && !identityWebEnabled)
      || (desktopComponentInstallEnabled && !bindingEnabled)
      || (webDeviceAccessEnabled !== webAppEnabled)
      || (webEnabled && !(sharingEnabled && desktopComponentInstallEnabled))
      || (pushEnabled && !webEnabled)
      || (values.ACCOUNT_WEB_PUSH_ENABLED === "1" && !webEnabled)) {
    fail("production_release_email_environment_invalid");
  }
  const expected = {
    ...EMAIL_EXACT,
    PORT: String(selected.gatewayPort),
    DEFAULT_DEVICE_ID: config.gateway.defaultDeviceId,
    ACCOUNT_EMAIL_OTP_ISSUER: origin,
    ACCOUNT_GATEWAY_ORIGIN: origin,
    ACCOUNT_BINDING_ENABLED: bindingEnabled ? "1" : "0",
    ACCOUNT_MULTI_DEVICE_ENABLED: multiDeviceEnabled ? "1" : "0",
    ACCOUNT_DEVICE_SHARING_ENABLED: sharingEnabled ? "1" : "0",
    ACCOUNT_IDENTITY_MANAGEMENT_ENABLED: identityWebEnabled ? "1" : "0",
    ACCOUNT_WEB_ACCOUNT_CENTER_ENABLED: identityWebEnabled ? "1" : "0",
    ACCOUNT_WEB_SESSION_ENABLED: identityWebEnabled ? "1" : "0",
    ACCOUNT_DESKTOP_MANAGED_INSTALL_ENABLED: bindingEnabled ? "1" : "0",
    ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED: desktopComponentInstallEnabled ? "1" : "0",
    ACCOUNT_WEB_ORIGIN: origin,
    ACCOUNT_SHARING_ACCOUNT_CENTER_ORIGIN: origin,
    ACCOUNT_WEB_DEVICE_ACCESS_ENABLED: webEnabled ? "1" : "0",
    WEB_APP_ENABLED: webEnabled ? "1" : "0",
    WEB_APP_DIR: webAppDir,
    ACCOUNT_PUSH_ENABLED: pushEnabled ? "1" : "0",
  };
  for (const key of EMAIL_KEYS) {
    if (key === "ACCOUNT_DATABASE_SSL") {
      if (!new Set(["0", "1"]).has(values[key])) fail("production_release_email_environment_invalid");
    } else if (values[key] !== expected[key]) {
      fail("production_release_email_environment_invalid");
    }
  }
  return Object.freeze({
    mode: sharingEnabled
      ? (desktopComponentInstallEnabled
        ? (webEnabled
          ? (pushEnabled ? "email_sharing_components_web_push" : "email_sharing_components_web")
          : "email_sharing_components")
        : "email_sharing")
      : identityWebEnabled
        ? "email_identity_web"
        : (multiDeviceEnabled ? "email_multi_device" : (bindingEnabled ? "email_binding" : "email_otp")),
    digest: digest(content),
    values: Object.freeze({ ...values }),
  });
}

export function renderProductionReleaseEnvironment(config, slot, inspected) {
  const selected = config.slots[slot];
  if (!selected) fail("production_release_candidate_slot_unknown");
  if (inspected?.mode === "disabled") return renderDeployGatewayEnvironment(config, slot) + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
  if (!new Set(["email_otp", "email_binding", "email_multi_device", "email_identity_web", "email_sharing", "email_sharing_components", "email_sharing_components_web", "email_sharing_components_web_push"]).has(inspected?.mode)
      || !inspected.values) {
    fail("production_release_environment_mode_invalid");
  }
  return EMAIL_KEYS.map((key) => {
    const value = key === "PORT" ? String(selected.gatewayPort) : inspected.values[key];
    if (typeof value !== "string" || /[\r\n\0]/.test(value)) {
      fail("production_release_email_environment_invalid");
    }
    return `${key}=${value}`;
  }).join("\n") + "\n" + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
}

export function renderBindingRolloutEnvironment(config, slot, inspected) {
  const selected = config.slots[slot];
  if (!selected) fail("production_release_candidate_slot_unknown");
  if (inspected?.mode !== "email_otp" || !inspected.values) {
    fail("production_release_binding_requires_email_environment");
  }
  return EMAIL_KEYS.map((key) => {
    let value = inspected.values[key];
    if (key === "PORT") value = String(selected.gatewayPort);
    if (key === "ACCOUNT_BINDING_ENABLED" || key === "ACCOUNT_DESKTOP_MANAGED_INSTALL_ENABLED") {
      value = "1";
    }
    if (typeof value !== "string" || /[\r\n\0]/.test(value)) {
      fail("production_release_email_environment_invalid");
    }
    return `${key}=${value}`;
  }).join("\n") + "\n" + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
}

export function renderMultiDeviceRolloutEnvironment(config, slot, inspected) {
  const selected = config.slots[slot];
  if (!selected) fail("production_release_candidate_slot_unknown");
  if (inspected?.mode !== "email_binding" || !inspected.values) {
    fail("production_release_multi_device_requires_binding_environment");
  }
  return EMAIL_KEYS.map((key) => {
    let value = inspected.values[key];
    if (key === "PORT") value = String(selected.gatewayPort);
    if (key === "ACCOUNT_MULTI_DEVICE_ENABLED") value = "1";
    if (typeof value !== "string" || /[\r\n\0]/.test(value)) {
      fail("production_release_email_environment_invalid");
    }
    return `${key}=${value}`;
  }).join("\n") + "\n" + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
}

export function renderIdentityWebRolloutEnvironment(config, slot, inspected) {
  const selected = config.slots[slot];
  if (!selected) fail("production_release_candidate_slot_unknown");
  if (inspected?.mode !== "email_multi_device" || !inspected.values) {
    fail("production_release_identity_web_requires_multi_device_environment");
  }
  return EMAIL_KEYS.map((key) => {
    let value = inspected.values[key];
    if (key === "PORT") value = String(selected.gatewayPort);
    if (new Set([
      "ACCOUNT_IDENTITY_MANAGEMENT_ENABLED",
      "ACCOUNT_WEB_ACCOUNT_CENTER_ENABLED",
      "ACCOUNT_WEB_SESSION_ENABLED",
    ]).has(key)) value = "1";
    if (typeof value !== "string" || /[\r\n\0]/.test(value)) {
      fail("production_release_email_environment_invalid");
    }
    return `${key}=${value}`;
  }).join("\n") + "\n" + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
}

export function renderSharingRolloutEnvironment(config, slot, inspected) {
  const selected = config.slots[slot];
  if (!selected) fail("production_release_candidate_slot_unknown");
  if (inspected?.mode !== "email_identity_web" || !inspected.values) {
    fail("production_release_sharing_requires_identity_web_environment");
  }
  return EMAIL_KEYS.map((key) => {
    let value = inspected.values[key];
    if (key === "PORT") value = String(selected.gatewayPort);
    if (key === "ACCOUNT_DEVICE_SHARING_ENABLED") value = "1";
    if (typeof value !== "string" || /[\r\n\0]/.test(value)) {
      fail("production_release_email_environment_invalid");
    }
    return `${key}=${value}`;
  }).join("\n") + "\n" + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
}

export function renderComponentRolloutEnvironment(config, slot, inspected) {
  const selected = config.slots[slot];
  if (!selected) fail("production_release_candidate_slot_unknown");
  if (inspected?.mode !== "email_sharing" || !inspected.values) {
    fail("production_release_components_require_sharing_environment");
  }
  return EMAIL_KEYS.map((key) => {
    let value = inspected.values[key];
    if (key === "PORT") value = String(selected.gatewayPort);
    if (key === "ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED") value = "1";
    if (typeof value !== "string" || /[\r\n\0]/.test(value)) {
      fail("production_release_email_environment_invalid");
    }
    return `${key}=${value}`;
  }).join("\n") + "\n" + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
}

export function renderWebAppRolloutEnvironment(config, slot, inspected) {
  const selected = config.slots[slot];
  if (!selected) fail("production_release_candidate_slot_unknown");
  if (inspected?.mode !== "email_sharing_components" || !inspected.values) {
    fail("production_release_web_app_requires_components_environment");
  }
  const webAppDir = productionWebAppDir(config);
  return EMAIL_KEYS.map((key) => {
    let value = inspected.values[key];
    if (key === "PORT") value = String(selected.gatewayPort);
    if (key === "ACCOUNT_WEB_DEVICE_ACCESS_ENABLED" || key === "WEB_APP_ENABLED") value = "1";
    if (key === "WEB_APP_DIR") value = webAppDir;
    if (typeof value !== "string" || /[\r\n\0]/.test(value)) {
      fail("production_release_email_environment_invalid");
    }
    return `${key}=${value}`;
  }).join("\n") + "\n" + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
}

export function renderPushRolloutEnvironment(config, slot, inspected) {
  const selected = config.slots[slot];
  if (!selected) fail("production_release_candidate_slot_unknown");
  if (inspected?.mode !== "email_sharing_components_web" || !inspected.values) {
    fail("production_release_push_requires_web_environment");
  }
  return EMAIL_KEYS.map((key) => {
    let value = inspected.values[key];
    if (key === "PORT") value = String(selected.gatewayPort);
    if (key === "ACCOUNT_PUSH_ENABLED") value = "1";
    if (key === "ACCOUNT_FCM_SERVICE_ACCOUNT_FILE") value = FCM_SERVICE_ACCOUNT_FILE;
    if (typeof value !== "string" || /[\r\n\0]/.test(value)) {
      fail("production_release_email_environment_invalid");
    }
    return `${key}=${value}`;
  }).join("\n") + "\n" + webPushSuffix(inspected) + profileSyncSuffix(inspected) + modelSyncSuffix(inspected) + voiceSuffix(inspected) + linkSuffix(inspected);
}

export function sameProductionReleaseEnvironment(left, right) {
  return left?.mode === right?.mode && left?.digest === right?.digest;
}

function parseCanonicalEnvironment(content) {
  if (!content.endsWith("\n") || content.includes("\r") || content.includes("\0")) {
    fail("production_release_environment_format_invalid");
  }
  const lines = content.slice(0, -1).split("\n");
  const links = LINK_LINES.every((line, i) => lines.at(i - LINK_LINES.length) === line);
  if (links) lines.splice(-LINK_LINES.length);
  const hasVoice = lines.at(-1) === VOICE_LINE.trimEnd();
  if (hasVoice) lines.pop();
  let modelSync;
  if (lines.at(-1)?.startsWith(`${MODEL_SYNC_KEY}=`)) {
    modelSync = lines.pop().slice(MODEL_SYNC_KEY.length + 1);
    if (modelSync !== "0" && modelSync !== "1") fail("production_release_email_environment_invalid");
  }
  let profileSync;
  if (lines.at(-1)?.startsWith(`${PROFILE_SYNC_KEY}=`)) {
    profileSync = lines.pop().slice(PROFILE_SYNC_KEY.length + 1);
    if (profileSync !== "0" && profileSync !== "1") fail("production_release_email_environment_invalid");
  }
  let webPush = null;
  const suffix = lines.slice(-WEB_PUSH_KEYS.length);
  if (suffix.some((line) => line.startsWith("ACCOUNT_WEB_PUSH_"))) {
    webPush = {};
    suffix.forEach((line,index) => {
      const separator = line.indexOf("=");
      if (line.slice(0,separator) !== WEB_PUSH_KEYS[index]) fail("production_release_environment_fields_invalid");
      webPush[WEB_PUSH_KEYS[index]] = line.slice(separator+1);
    });
    if (!["0","1"].includes(webPush.ACCOUNT_WEB_PUSH_ENABLED)
      || webPush.ACCOUNT_WEB_PUSH_PUBLIC_KEY_FILE !== WEB_PUSH_FILES[0]
      || webPush.ACCOUNT_WEB_PUSH_PRIVATE_KEY_FILE !== WEB_PUSH_FILES[1]
      || !/^mailto:[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$/.test(webPush.ACCOUNT_WEB_PUSH_SUBJECT)) {
      fail("production_release_email_environment_invalid");
    }
    lines.splice(-WEB_PUSH_KEYS.length);
  }
  const keys = lines.length === EMAIL_KEYS.length
    ? EMAIL_KEYS
    : lines.length === PRE_PUSH_KEYS.length
    ? PRE_PUSH_KEYS
    : lines.length === PRE_WEB_KEYS.length
    ? PRE_WEB_KEYS
    : (lines.length === PRE_COMPONENT_KEYS.length
      ? PRE_COMPONENT_KEYS
      : (lines.length === PRE_ORIGIN_KEYS.length
        ? PRE_ORIGIN_KEYS
        : (lines.length === LEGACY_EMAIL_KEYS.length ? LEGACY_EMAIL_KEYS : null)));
  if (!keys) fail("production_release_environment_fields_invalid");
  const values = {};
  lines.forEach((line, index) => {
    const separator = line.indexOf("=");
    const key = line.slice(0, separator);
    const value = line.slice(separator + 1);
    if (separator < 1 || key !== keys[index] || key in values || !value) {
      fail("production_release_environment_fields_invalid");
    }
    values[key] = value;
  });
  if (values.ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED === undefined) {
    values.ACCOUNT_DESKTOP_COMPONENT_INSTALL_ENABLED = "0";
  }
  if (profileSync !== undefined) values[PROFILE_SYNC_KEY] = profileSync;
  if (modelSync !== undefined) values[MODEL_SYNC_KEY] = modelSync;
  if (webPush) Object.assign(values,webPush);
  if (links) {
    if (values.WEB_APP_ENABLED !== "1") fail("production_release_environment_fields_invalid");
    values.TRANSCRIPT_LINK_ORIGIN = LINK_ORIGIN;
    values.TRANSCRIPT_LINK_DIR = LINK_DIR;
  }
  if (hasVoice) values[VOICE_KEY] = VOICE_FILE;
  return values;
}

async function readPrivateEnvironment(filePath) {
  try {
    const info = await lstat(filePath);
    if (info.isSymbolicLink() || !info.isFile() || info.size < 2 || info.size > 64 * 1024
        || (info.mode & 0o077) !== 0) {
      fail("production_release_environment_file_unsafe");
    }
    return await readFile(filePath, "utf8");
  } catch (error) {
    if (error instanceof OpsError) throw error;
    fail("production_release_environment_file_unreadable");
  }
}

function publicOrigin(config) {
  const port = config.nginx.listenPort === 443 ? "" : `:${config.nginx.listenPort}`;
  return `https://${config.nginx.serverName}${port}`;
}

function digest(content) {
  return createHash("sha256").update(content).digest("hex");
}

function fail(cause) {
  throw new OpsError("productionRelease", cause, "production_release_environment");
}
