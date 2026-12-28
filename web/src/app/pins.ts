import type { SessionListItem } from "../hermes/types";

import { explicitProfile } from "./profile";

// Browser storage is used only for migration. Successful or declined candidates are retired.
const PREFIX = "hermes-go.pins.";
// If storage is read-only, never trap the user in the import sheet.
const dismissed = new Map<string, Set<string>>();

/** The default profile is normalized to "default", as Android's mappers do. */
export function profileKeyOf(session: Pick<SessionListItem, "profile" | "is_default_profile">): string {
  const profile = session.profile?.trim();
  return profile && !session.is_default_profile ? profile : "default";
}

export function pinToken(session: Pick<SessionListItem, "id" | "profile" | "is_default_profile">): string {
  return `${profileKeyOf(session)}/${session.id}`;
}

function key(deviceId: string): string {
  return `${PREFIX}${deviceId}`;
}

export function loadPins(deviceId: string): Set<string> {
  try {
    const raw = localStorage.getItem(key(deviceId));
    const parsed: unknown = raw ? JSON.parse(raw) : [];
    return new Set(Array.isArray(parsed) ? parsed.filter((v): v is string => typeof v === "string" && !dismissed.get(deviceId)?.has(v)) : []);
  } catch {
    // Unreadable or private mode: no pins rather than a broken list.
    return new Set();
  }
}

export function savePins(deviceId: string, pins: ReadonlySet<string>): boolean {
  try {
    if (pins.size) localStorage.setItem(key(deviceId), JSON.stringify([...pins].sort()));
    else localStorage.removeItem(key(deviceId));
  } catch {
    return false;
  }
  return true;
}

export function retirePin(deviceId: string, token: string) {
  const remaining = loadPins(deviceId);
  if (!remaining.delete(token) || savePins(deviceId, remaining)) return true;
  const skipped = dismissed.get(deviceId) ?? new Set<string>();
  skipped.add(token);
  dismissed.set(deviceId, skipped);
  return false;
}

export function importCandidates(rows: SessionListItem[], local: Set<string>) {
  return rows.filter(s => explicitProfile(s) && !s.archived && typeof s.pinned === "boolean" && local.has(pinToken(s)));
}

export function pinRoot(row: SessionListItem) {
  return row._lineage_root_id ?? row.id;
}

/** Unknown flags preserve a warm marker only within this connection. Never authorize an edit. */
export function displayedPins(rows: SessionListItem[], previous: ReadonlySet<string>) {
  const result = new Set<string>();
  for (const row of rows) {
    if (row.pinned === true || (typeof row.pinned !== "boolean" && previous.has(pinToken(row)))) result.add(pinToken(row));
  }
  return result;
}

/** Sign-out: forget every Mac's pins in this browser. */
export function clearAllPins(): void {
  dismissed.clear();
  try {
    const doomed: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (k?.startsWith(PREFIX)) doomed.push(k);
    }
    for (const k of doomed) localStorage.removeItem(k);
  } catch {
    /* nothing stored */
  }
}
