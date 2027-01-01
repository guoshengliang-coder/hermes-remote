import { escapeUTF8 as escape } from "entities";
import { createHash, randomBytes, randomUUID } from "node:crypto";
import { accessSync, constants, statSync } from "node:fs";
import { mkdir, readFile, readdir, rename, rm, statfs, writeFile } from "node:fs/promises";
import { isAbsolute, join } from "node:path";
import type { IncomingMessage, ServerResponse } from "node:http";
import { AccountModeError } from "./model.js";
import type { Pool } from "pg";
import { readRequestBody, sendJson } from "../http-utils.js";

const MiB = 1024 ** 2;
const MAX = 16 * MiB;
const hash = (s: string | Buffer) => createHash("sha256").update(s).digest("hex");
const idPattern = /^[a-f0-9]{64}$/;
const errors = {
  1: [503, "无法完成分享操作，请重试。", "Sharing failed. Please retry."],
  4: [413, "分享容量不足，请减少图片或清理分享。", "Reduce images or remove old shares."],
  5: [404, "分享不存在或无权访问。", "Share unavailable or access denied."],
  6: [400, "内容敏感或格式不支持，请检查后再分享。", "Review sensitive or unsupported content."],
} as const;
class Failure extends Error {
  constructor(readonly kind: keyof typeof errors) { super("transcript_link"); }
}
function requireValid(test: unknown): asserts test {
  if (!test) throw new Failure(6);
}
function requireAccess(test: unknown): asserts test {
  if (!test) throw new Failure(5);
}
function text(value: unknown, max: number): string {
  requireValid(typeof value === "string" && value.length <= max &&
    !/-----BEGIN [^\n]*PRIVATE KEY-----|\b(?:bearer|basic)\s+[\w.+/=-]{8,}|\bsk-[\w-]{12,}|\b(?:password|api[_-]?key|token|secret)\s*[:=]\s*["']?[\w.+/-]{4,}|(?:file:\/\/|\/Users\/|\/home\/)|https?:\/\/(?:localhost|127\.|10\.|192\.168\.|172\.(?:1[6-9]|2\d|3[01])\.)/i.test(value));
  requireValid(!/\b(?:gh[pousr]_|github_pat_|xox[baprs]-)[\w-]{10,}|https?:\/\/[^/\s]+@[^\s]+|<think>|(?:[\w.-]{0,64}token|cookie|authorization|password|api[_-]?key|secret|密码|密钥)["']?\s*[:=]\s*["']?(?!<redacted>)[^\s,;]{3,}|[?&](?:signature|ticket|key)=(?!<redacted>)[^\s&]+/i.test(value));
  return value;
}

// Accept only the bounded baseline JPEG emitted by the phone. No EXIF, comments or embedded profiles.
function photo(value: unknown): Buffer {
  requireValid(typeof value === "string" && value.length <= 4 * MiB && /^[A-Za-z0-9+/]+={0,2}$/.test(value));
  const b = Buffer.from(value, "base64");
  requireValid(b.length > 20 && b.readUInt16BE(0) === 0xffd8 && b.readUInt16BE(b.length - 2) === 0xffd9);
  const parts = [b.subarray(0,2)];
  let frame = false;
  for (let pos = 2; pos + 4 < b.length;) {
    const marker = b.readUInt16BE(pos);
    const size = b.readUInt16BE(pos + 2);
    requireValid(size >= 2 && pos + 2 + size < b.length);
    if (marker === 0xffda && frame) {
      // Only one baseline scan. Reject trailing payloads and extra metadata after the scan.
      for (let i = pos + 2 + size; i < b.length - 2; i++) {
        if (b[i] !== 255) continue;
        const code = b[++i];
        requireValid(code === 0 || (code >= 0xd0 && code <= 0xd7));
      }
      return Buffer.concat([...parts, b.subarray(pos)]);
    }
    if (marker >= 0xffe0 && marker <= 0xffef) {
      pos += size + 2;
      continue;
    }
    requireValid(parts.length < 64);
    parts.push(b.subarray(pos,pos+2+size));
    requireValid([0xffdb, 0xffc0, 0xffc4, 0xffdd].includes(marker));
    if (marker === 0xffc0) {
      requireValid(!frame && size >= 8 && b.readUInt16BE(pos + 5) <= 2048 && b.readUInt16BE(pos + 7) <= 2048);
      frame = true;
    }
    pos += size + 2;
  }
  throw new Failure(6);
}

export function parseTranscript(raw: Buffer) {
  let body;
  try { body = JSON.parse(raw.toString("utf8")); } catch { throw new Failure(6); }
  requireValid(body && typeof body.deviceId === "string" && body.deviceId.length <= 200 &&
    Array.isArray(body.messages) && body.messages.length && body.messages.length <= 100000);
  const images: Buffer[] = [];
  const charts = new Map<number,string>();
  const messages = body.messages.map((m: Record<string, unknown>) => {
    requireValid(m && (m.role === "user" || m.role === "assistant") && Array.isArray(m.images));
    const pictures = m.images.map((image) => images.push(photo(image)) - 1);
    const content = text(m.text, MAX);
    const offsets = m.chartOffsets;
    if (offsets !== undefined) {
      requireValid(Array.isArray(offsets) && offsets.length <= pictures.length && offsets.length <= 32);
      let previous = 0;
      for (const offset of offsets) {
        requireValid(Number.isSafeInteger(offset) && offset >= previous && offset <= content.length);
        previous = offset;
      }
    }
    const embedded: number[] = [];
    if (m.chartHtml !== undefined) {
      requireValid(m.role === "assistant" && Array.isArray(m.chartHtml) && Array.isArray(offsets)
        && m.chartHtml.length === offsets.length);
      for (const [position, html] of m.chartHtml.entries()) {
        if (html === null) continue;
        const source = text(html, 1024 * 1024);
        requireValid(charts.size < 32 && Buffer.byteLength(source) <= MiB && source.trim() && !source.includes("\0"));
        charts.set(pictures[position],source);
        embedded.push(pictures[position]);
      }
    }
    const ts = m.timestampMs;
    requireValid(ts === undefined || (typeof ts === "number" && Number.isSafeInteger(ts) && ts >= 0 && ts < 253402300800000));
    return { role: m.role, text: content, images: pictures,
      ...(typeof ts === "number" ? {timestampMs: Math.floor(ts / 60000) * 60000} : {}), ...(embedded.length ? {embedded} : {}), ...(offsets ? {chartOffsets: offsets} : {}) };
  });
  return { agent: body.agent === undefined ? undefined : text(body.agent, 100), deviceId: body.deviceId as string, title: text(body.title, 300), messages, images, charts };
}

interface Meta {
  embedded?: number[]; agent?: string; owner: string; title: string; created: number; bytes: number; digest: string;
  nonce: string; count: number; pictures: number; pages: number;
}
export interface ShareGuard {
  active(owner: string): Promise<boolean>;
  deleted?(owner: string): Promise<boolean>;
  exclusive<T>(operation: () => Promise<T>): Promise<T>;
}
const missing = (e: unknown) => (e as NodeJS.ErrnoException)?.code === "ENOENT";

export class TranscriptLinks {
  constructor(private dir: string, readonly origin: string, private guard: ShareGuard, private webDir?: string) {}
  private async revoked(id: string) {
    try { await readFile(join(this.dir, "revoked-" + id)); return true; }
    catch (e) { if (missing(e)) return false; throw e; }
  }
  private async meta(id: string): Promise<Meta | undefined> {
    if (!idPattern.test(id) || await this.revoked(id)) return;
    try { return JSON.parse(await readFile(join(this.dir, id, "meta"), "utf8")); }
    catch (e) { if (!missing(e)) throw e; }
  }
  private async entries() {
    const entries = new Map<string, Meta>();
    for (const id of await readdir(this.dir)) {
      if (!idPattern.test(id)) continue;
      const meta = await this.meta(id);
      if (meta) entries.set(id, meta);
    }
    return entries;
  }
  private record(id: string, m: Meta) {
    return { id, title: m.title, created: m.created, count: m.count, url: this.origin + "/s/" + id + "." + m.nonce };
  }
  async list(owner: string) {
    const items = [...await this.entries()].filter(([, m]) => m.owner === owner)
      .map(([id, m]) => this.record(id, m)).sort((a,b) => b.created - a.created);
    return { items };
  }
  async publish(owner: string, operation: string, raw: Buffer, owns: (device: string) => Promise<boolean>) {
    requireValid(/^[a-f0-9-]{36}$/.test(operation));
    if (raw.length > MAX) throw new Failure(4);
    const snapshot = parseTranscript(raw);
    requireAccess(await owns(snapshot.deviceId));
    const id = hash(owner + ":" + operation);
    const digest = hash(raw);
    return this.guard.exclusive(async () => {
      requireAccess(await this.guard.active(owner) && !await this.revoked(id));
      const all = await this.entries();
      const existing = all.get(id);
      if (existing) {
        requireValid(existing.digest === digest);
        return this.record(id, existing);
      }
      let total = raw.length, mine = total, count = 0;
      for (const m of all.values()) {
        total += m.bytes;
        if (m.owner === owner) { mine += m.bytes; count++; }
      }
      const fs = await statfs(this.dir);
      if (count >= 100 || all.size >= 5000 || mine > 256 * MiB || total > 4096 * MiB ||
        fs.bavail * fs.bsize < 512 * MiB + raw.length) throw new Failure(4);

      const stage = join(this.dir, ".upload-" + randomUUID());
      await mkdir(stage, {mode: 0o700});
      const put = (file: string, bytes: Buffer | string) => writeFile(join(stage, file), bytes, {mode: 0o600, flush: true});
      try {
        const { title, messages, images } = snapshot;
        const pages = Math.ceil(messages.length / 50);
        const meta: Meta = { embedded: [...snapshot.charts.keys()], agent: snapshot.agent, owner, title, digest, count: messages.length, pictures: images.length,
          created: Date.now(), pages, bytes: raw.length, nonce: randomBytes(24).toString("base64url") };
        for (let i = 0; i < pages; i++) await put("p"+i, JSON.stringify(messages.slice(i*50, i*50+50)));
        for (const [i, image] of images.entries()) await put("i"+i, image);
        for (const [i, html] of snapshot.charts) await put("c"+i, html);
        await put("meta", JSON.stringify(meta));
        requireAccess(await owns(snapshot.deviceId));
        await rename(stage, join(this.dir, id));
        return this.record(id, meta);
      } finally { await rm(stage, {recursive:true, force:true}); }
    });
  }
  private async erase(id: string) {
    await writeFile(join(this.dir, "revoked-" + id), "", { mode: 0o600, flush:true });
    await rm(join(this.dir, id), {recursive:true, force:true});
  }
  async revoke(owner: string, id: string) {
    await this.guard.exclusive(async () => {
      requireAccess((await this.meta(id))?.owner === owner);
      await this.erase(id);
    });
  }
  async cleanup() {
    await this.guard.exclusive(async () => {
      const active = new Map<string,boolean>();
      for (const id of await readdir(this.dir)) {
        if (/^\.upload-[a-f0-9-]{36}$/.test(id)) {
          await rm(join(this.dir,id), {recursive:true, force:true});
          continue;
        }
        if (!idPattern.test(id)) continue;
        const m = await this.meta(id);
        if (m && !active.has(m.owner)) active.set(m.owner, this.guard.deleted
          ? !await this.guard.deleted(m.owner) : await this.guard.active(m.owner));
        if (!m || !active.get(m.owner)) await this.erase(id);
      }
    });
  }
  async card(token: string) {
    const [id, nonce] = token.split(".");
    const m = await this.meta(id);
    requireAccess(this.webDir && m && m.nonce === nonce && await this.guard.active(m.owner));
    const template = await readFile(join(this.webDir, "share.html"), "utf8");
    const title = m.title.trim() || "对话分享";
    const description = (m.agent || "Agent") + " · " + m.count + " 条消息";
    const image = this.origin + (m.pictures ? "/v2/public-links/" + token + "/i0" : "/app/icon-512.png");
    const tags = Object.entries({"og:title":title,"og:description":description,"og:type":"article",
      "og:image":image,"og:url":this.origin+"/s/"+token}).map(([key,value]) =>
        `<meta property="${key}" content="${escape(value)}">`).join("\n");
    requireAccess(!await this.revoked(id));
    return template.replace(/<title>[^<]*<\/title>/, () =>
      `<title>${escape(title)}</title>\n<meta name="description" content="${escape(description)}">\n${tags}`);
  }

  async read(token: string, part: string) {
    const [id, nonce] = token.split(".");
    const m = await this.meta(id);
    requireAccess(m && m.nonce === nonce && await this.guard.active(m.owner));
    requireAccess(/^[icp]\d{1,5}$/.test(part));
    const index = Number(part.slice(1));
    const image = part.startsWith("i");
    const chart = part.startsWith("c");
    requireAccess(chart ? m.embedded?.includes(index) : index < (image ? m.pictures : m.pages));
    const data = await readFile(join(this.dir,id,part));
    requireAccess(!await this.revoked(id));
    return image || chart ? data : { agent: m.agent, title:m.title, count:m.count, pages:m.pages, messages:JSON.parse(data.toString()) };
  }
}

export function configuredLinks(env: NodeJS.ProcessEnv, pool: Pool) {
  const origin = env.TRANSCRIPT_LINK_ORIGIN;
  if (!origin) return;
  const dir = env.TRANSCRIPT_LINK_DIR;
  if (Number(env.ACCOUNT_DATABASE_POOL_SIZE ?? 10) < 2 || !dir || !isAbsolute(dir) || !statSync(dir).isDirectory() || (statSync(dir).mode & 0o077) ||
    !/^https:\/\/[a-z0-9.-]+$/.test(origin) || new URL(origin).origin !== origin ||
    origin === env.ACCOUNT_WEB_ORIGIN || env.WEB_APP_ENABLED !== "1" || !env.WEB_APP_DIR)
    throw new Error("Invalid transcript link storage or origin");
  // Never write to a slot-local fallback if the encrypted bind mount was lost.
  if (dir === "/var/lib/hermes-go/transcripts/data" &&
      statSync(dir).dev === statSync("/var/lib/hermes-go").dev)
    throw new Error("Transcript volume is not mounted");
  accessSync(dir, constants.R_OK | constants.W_OK | constants.X_OK);
  accessSync(join(env.WEB_APP_DIR, "share.html"), constants.R_OK);
  return new TranscriptLinks(dir, origin, {
    async active(owner) {
      return (await pool.query("SELECT 1 FROM accounts WHERE id=$1 AND status='active'", [owner])).rowCount === 1;
    },
    async deleted(owner) {
      return (await pool.query("SELECT 1 FROM accounts WHERE id=$1 AND status IN ('pending_deletion','deleted')", [owner])).rowCount === 1;
    },
    async exclusive(operation) {
      const client = await pool.connect();
      try {
        await client.query("BEGIN");
        const lock = await client.query("SELECT pg_try_advisory_xact_lock(292,1) AS acquired");
        if (!lock.rows[0].acquired) throw new Failure(1);
        const result = await operation();
        await client.query("COMMIT");
        return result;
      } catch (e) {
        await client.query("ROLLBACK");
        throw e;
      } finally { client.release(); }
    },
  }, env.WEB_APP_DIR);
}

export async function linkRequest(links: TranscriptLinks, req: IncomingMessage, res: ServerResponse, path: string,
  authenticate: () => Promise<{ owner:string; owns:(device: string) => Promise<boolean> }>) {
  try {
    const pub = /^\/v2\/public-links\/([a-f0-9]{64}\.[A-Za-z0-9_-]{32})\/(card|[icp]\d{1,5})$/.exec(path);
    if (pub && (req.method === "GET" || req.method === "HEAD")) {
      if (pub[2] === "card") {
        const html = await links.card(pub[1]);
        res.writeHead(200, {"content-type":"text/html; charset=utf-8","cache-control":"private, no-store",
          "referrer-policy":"no-referrer","x-content-type-options":"nosniff"});
        res.end(html);
        return;
      }
      const result = await links.read(pub[1], pub[2]);
      if (pub[2].startsWith("c") && Buffer.isBuffer(result)) {
        res.writeHead(200, {"content-type":"text/plain; charset=utf-8","cache-control":"private, no-store",
          "referrer-policy":"no-referrer","x-content-type-options":"nosniff",
          "content-security-policy":"sandbox; default-src 'none'; frame-ancestors 'none'"});
        res.end(result);
        return;
      }
      if (Buffer.isBuffer(result)) {
        res.writeHead(200, {"content-type":"image/jpeg", "cache-control":"private, no-store", "x-content-type-options":"nosniff",
          "content-security-policy":"default-src 'none'; sandbox"});
        res.end(result);
      } else sendJson(res, 200, result);
      return;
    }
    const route = /^\/v2\/transcript-links(?:\/([a-f0-9]{64}))?$/.exec(path);
    requireAccess(route && !req.headers.cookie);
    requireAccess(req.headers.authorization);
    const { owner, owns } = await authenticate();
    if (req.method === "GET" && !route[1]) sendJson(res, 200, await links.list(owner));
    else if (req.method === "DELETE" && route[1]) {
      await links.revoke(owner, route[1]);
      res.writeHead(204).end();
    } else if (req.method === "POST" && !route[1]) {
      if (!(Number(req.headers["content-length"]) <= MAX)) throw new Failure(4);
      const result = await links.publish(owner, String(req.headers["idempotency-key"]), await readRequestBody(req, MAX), owns);
      sendJson(res, 200, result);
    } else throw new Failure(5);
  } catch (e) {
    if (e instanceof AccountModeError) throw e;
    const code = e instanceof Failure ? e.kind : 1;
    const [status, zh, en] = errors[code];
    if (path.endsWith("/card")) {
      res.writeHead(status, {"content-type":"text/html; charset=utf-8","cache-control":"private, no-store",
        "referrer-policy":"no-referrer","content-security-policy":"default-src 'none'; frame-ancestors 'none'"});
      res.end(`<!doctype html><meta name="viewport" content="width=device-width"><title>对话分享</title><p>HR-SNAPSHOT-00${code} ${zh} ${en}</p>`);
      return;
    }
    sendJson(res, status, {error:{code:"HR-SNAPSHOT-00"+code, message:zh, english:en, retryable:code === 1,
      recoveryAction:code === 1 ? "retry" : "none"}});
  }
}
