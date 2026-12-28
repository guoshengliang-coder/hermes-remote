import type { SessionListItem } from "../hermes/types";
import type { GatewayClient } from "../api/gateway";
import { loadProfileSessionPages } from "./profileSessionPages";
import { explicitProfile } from "./profile";
import { pinRoot } from "./pins";

type Snapshot = { session_id: string; exists: boolean; runtime_revision: number; runtime_generation: number };
type Receipt = { ok: boolean; session_id: string; pinned: boolean };

export async function writePin(client: GatewayClient, deviceId: string, row: SessionListItem, target: boolean,
  signal: AbortSignal, current: () => boolean, afterArchive = false) {
  const id = pinRoot(row);
  const profile = explicitProfile(row);
  if (!profile || row.archived || row.pinned !== !target || typeof id !== "string" ||
      !/^[A-Za-z0-9_.:-]{1,128}$/.test(id) || id === "." || id === ".." || signal.aborted || !current()) {
    throw new Error("pin unavailable");
  }
  const path = "sessions/" + id; // Already restricted to safe path characters. Keep literal colons for the Gateway.
  const snap = await client.deviceApi<Snapshot>(deviceId, "GET",
    path + "/mutation-snapshot?profile=" + encodeURIComponent(profile), { signal });
  if (snap?.session_id !== id || snap.exists !== true || signal.aborted || !current() ||
      ![snap.runtime_revision, snap.runtime_generation].every(n => Number.isSafeInteger(n) && n >= 0)) {
    throw new Error("invalid pin snapshot");
  }
  // Standalone session.archive does not clear the flag. Check the archive AFTER taking
  // the fence so a subsequent restore/edit conflicts instead of losing a newer pin.
  if (afterArchive) {
    if (target) throw new Error("invalid archive pin");
    const archived = (await loadProfileSessionPages(client, deviceId, signal, true))
      .find(s => s.archived && explicitProfile(s) === profile && pinRoot(s) === id);
    if (!archived || signal.aborted || !current() || typeof archived.pinned !== "boolean") throw new Error("archive changed");
    if (!archived.pinned) return;
  }
  const receipt = await client.deviceApi<Receipt>(deviceId, "PATCH", path, { signal, body: {
    profile, pinned: target, request_id: crypto.randomUUID(),
    expected_revision: snap.runtime_revision, expected_generation: snap.runtime_generation,
  } });
  if (receipt?.ok !== true || receipt.session_id !== id || receipt.pinned !== target) throw new Error("pin unconfirmed");
}
