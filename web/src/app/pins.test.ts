import { vi, beforeEach, describe, expect, it } from "vitest";
import { clearAllPins, loadPins, pinToken, profileKeyOf, savePins, retirePin, importCandidates, displayedPins } from "./pins";
import { writePin } from "./writePin";

describe("official pins and per-Mac migration", () => {
  beforeEach(() => localStorage.clear());

  it("keys a pin by the session's own profile, default normalized", () => {
    expect(pinToken({ id: "s1" })).toBe("default/s1");
    expect(pinToken({ id: "s1", profile: "  " })).toBe("default/s1");
    expect(pinToken({ id: "s1", profile: "work" })).toBe("work/s1");
    expect(profileKeyOf({ profile: "main", is_default_profile: true })).toBe("default");
  });

  it("only offers explicitly owned, known, matching candidates", () => {
    const row = { id:"chat", profile:"work", pinned:false };
    savePins("mac-1", new Set([pinToken(row)]));
    expect(importCandidates([row, {...row, pinned:undefined}, {...row, profile:"home"}], loadPins("mac-1"))).toEqual([row]);
    expect(importCandidates([row], loadPins("mac-2"))).toEqual([]);
  });

  it("uses a fresh root snapshot and rejects conflicting, missing or stale responses", async () => {
    const row = { id:"tip", profile:"work", pinned:true, _lineage_root_id:"root" };
    const snapshot = {session_id:"root", exists:true, runtime_revision:3, runtime_generation:0};
    const ack = {session_id:"root", ok:true, pinned:false};
    const run = (snap:unknown, receipt:unknown, active = () => true) => {
      const deviceApi = vi.fn().mockResolvedValueOnce(snap).mockResolvedValueOnce(receipt);
      const promise = writePin({deviceApi} as any, "mac", row, false, new AbortController().signal, active);
      return {deviceApi, promise};
    };
    const ok = run(snapshot, ack);
    await ok.promise;
    expect(ok.deviceApi.mock.calls[0]![2]).toBe("sessions/root/mutation-snapshot?profile=work");
    expect(ok.deviceApi.mock.calls[1]).toMatchObject(["mac", "PATCH", "sessions/root",
      {body:{profile:"work", pinned:false, expected_revision:3, expected_generation:0}}]);
    for (const bad of [{exists:false}, {session_id:"tip"}, {runtime_revision:"0"}, {runtime_generation:-1}]) {
      const attempt = run({...snapshot, ...bad}, ack);
      await expect(attempt.promise).rejects.toThrow();
      expect(attempt.deviceApi).toHaveBeenCalledTimes(1);
    }
    let current = true;
    const switched = run(snapshot, ack, () => current);
    current = false;
    await expect(switched.promise).rejects.toThrow();
    expect(switched.deviceApi).toHaveBeenCalledTimes(1);
    for (const bad of [{ok:false}, {pinned:true}, {session_id:"other"}]) {
      await expect(run(snapshot, {...ack,...bad}).promise).rejects.toThrow();
    }
  });

  it("distinguishes an omitted flag from an explicit unpin", () => {
    const before = displayedPins([{ id:"s", pinned:true }], new Set());
    expect(displayedPins([{id:"s"}], before)).toEqual(before);
    expect(displayedPins([{id:"s", pinned:false}], before).size).toBe(0);
  });

  it("keeps colon ids literal for the Gateway allowlist", async () => {
    const row = {id:"a:b", profile:"work", pinned:false};
    const deviceApi = vi.fn().mockResolvedValueOnce({session_id:"a:b", exists:true, runtime_revision:2, runtime_generation:0})
      .mockResolvedValueOnce({session_id:"a:b", ok:true, pinned:true});
    await writePin({deviceApi} as any, "mac", row, true, new AbortController().signal, () => true);
    expect(deviceApi.mock.calls.map(args => args[2])).toEqual(["sessions/a:b/mutation-snapshot?profile=work","sessions/a:b"]);
  });

  it("unpins only after a matching archived row has been confirmed", async () => {
    const row = {id:"s", profile:"work", pinned:true};
    const deviceApi = vi.fn().mockResolvedValueOnce({session_id:"s", exists:true, runtime_revision:2, runtime_generation:0})
      .mockResolvedValueOnce({sessions:[{...row,archived:true}]})
      .mockResolvedValueOnce({ok:true,session_id:"s",pinned:false});
    await writePin({deviceApi} as any, "mac", row, false, new AbortController().signal, () => true, true);
    expect(deviceApi.mock.calls.map(args => args[1])).toEqual(["GET","GET","PATCH"]);
  });

  it("checks archive state after the snapshot and before clearing a pin", async () => {
    const row = {id:"s", profile:"work", pinned:true};
    const deviceApi = vi.fn().mockResolvedValueOnce({session_id:"s", exists:true, runtime_revision:2, runtime_generation:0})
      .mockResolvedValueOnce({sessions:[{...row, archived:false}]});
    await expect(writePin({deviceApi} as any, "mac", row, false, new AbortController().signal, () => true, true))
      .rejects.toThrow();
    expect(deviceApi).toHaveBeenCalledTimes(2);
  });

  it("suppresses repeated migration prompts even if storage turns read-only", () => {
    savePins("read-only", new Set(["work/a"]));
    const failed = vi.spyOn(Storage.prototype, "removeItem").mockImplementation(() => { throw new Error("read-only"); });
    try {
      expect(retirePin("read-only", "work/a")).toBe(false);
      expect(loadPins("read-only").size).toBe(0);
    } finally { failed.mockRestore(); clearAllPins(); }
  });

  it("reads corrupt storage as no pins", () => {
    localStorage.setItem("hermes-go.pins.mac-1", "{not json");
    expect(loadPins("mac-1").size).toBe(0);
    localStorage.setItem("hermes-go.pins.mac-1", JSON.stringify({ a: 1 }));
    expect(loadPins("mac-1").size).toBe(0);
    localStorage.setItem("hermes-go.pins.mac-1", JSON.stringify(["default/a", 3]));
    expect([...loadPins("mac-1")]).toEqual(["default/a"]);
  });

  it("sign-out clears every Mac's pins and nothing else", () => {
    savePins("mac-1", new Set(["default/a"]));
    savePins("mac-2", new Set(["work/b"]));
    localStorage.setItem("hermes-go.deviceId", "mac-1");
    clearAllPins();
    expect(loadPins("mac-1").size).toBe(0);
    expect(loadPins("mac-2").size).toBe(0);
    expect(localStorage.getItem("hermes-go.deviceId")).toBe("mac-1");
  });
});
