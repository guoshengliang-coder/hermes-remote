import assert from "node:assert/strict";
import test from "node:test";
import { mkdtemp, rm, readdir } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { randomUUID } from "node:crypto";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { TranscriptLinks, linkRequest, parseTranscript } from "./account/transcript-links.js";

const body = Buffer.from(JSON.stringify({deviceId:"mac", title:"Project", messages:Array.from({length:551}, (_,i) =>
  ({role:i%2 ? "assistant" : "user", text:String(i), images:[], ...(i === 50 ? {timestampMs: 1735689659999} : {}), thinking:"never", tools:["private"]}))}));
const owns = async (id:string) => id === "mac";
const origin = "https://share.example.org";
test("fixed pages survive restart, isolate owners, deny replay after revoke, clean deleted accounts", async t => {
  const dir = await mkdtemp(join(tmpdir(),"share-"));
  t.after(() => rm(dir,{recursive:true,force:true}));
  let active = true;
  const guard = { active:async () => active, exclusive:<T>(op:()=>Promise<T>) => op() };
  const links = new TranscriptLinks(dir,origin,guard);
  const op = randomUUID();
  await assert.rejects(links.publish("owner",op,body,async () => false));
  const record = await links.publish("owner",op,body,owns);
  const token = record.url.split("/").pop()!;
  assert.deepEqual(await links.publish("owner",op,body,owns),record);
  assert.deepEqual(await links.list("guest"),{items:[]});
  await assert.rejects(links.revoke("guest",record.id));
  const restart = new TranscriptLinks(dir,origin,guard);
  const turns = [];
  for (let i=0; i<12; i++) {
    const part = await restart.read(token, "p"+i);
    assert(!Buffer.isBuffer(part));
    turns.push(...part.messages);
  }
  assert.equal(turns.length,551);
  assert.deepEqual(turns[50],{role:"user",text:"50",images:[],timestampMs:1735689600000});
  assert.deepEqual(turns[550],{role:"user",text:"550",images:[]});
  await assert.rejects(restart.read(token+"x","p0"));
  await restart.revoke("owner",record.id);
  await assert.rejects(links.read(token,"p0"));
  await assert.rejects(links.publish("owner",op,body,owns));
  const next = await links.publish("owner",randomUUID(),body,owns);
  active = false;
  await assert.rejects(links.read(next.url.split("/").pop()!,"p0"));
  await links.cleanup();
  assert((await readdir(dir)).every(name=>name.startsWith("revoked-")));
});

test("API never reflects unsafe content or accepts anonymous management",async t => {
  const dir = await mkdtemp(join(tmpdir(),"share-"));
  const links = new TranscriptLinks(dir,origin,{active:async()=>true,exclusive:async op=>op()});
  const server = createServer((req,res) => void linkRequest(links,req,res,req.url!,async()=>{
    if (!req.headers.authorization) throw new Error("no authorization");
    return {owner:"a",owns};
  }));
  await new Promise<void>(resolve=>server.listen(0,"127.0.0.1",resolve));
  t.after(async()=>{server.close(); await rm(dir,{recursive:true,force:true});});
  const root = "http://127.0.0.1:"+(server.address() as AddressInfo).port+"/v2/";
  const url = root+"transcript-links";
  assert(!(await fetch(url)).ok);
  const headers = {"idempotency-key":randomUUID(),authorization:"test"};
  const result = await fetch(url,{method:"POST",headers,body});
  const record = await result.json() as {id:string;url:string};
  const read = root+"public-links/"+record.url.split("/").pop()+"/p0";
  const first = await fetch(read);
  assert.equal(first.headers.get("cache-control"),"no-store");
  assert(!(await first.text()).includes("never"));
  assert.equal((await fetch(url+"/"+record.id,{headers,method:"DELETE"})).status,204);
  assert.equal((await fetch(read)).status,404);
  const invalid = await fetch(url,{headers,method:"POST",body:body.toString().replace("Project","/Users/private")});
  assert.equal(invalid.status,400);
  assert.match(await invalid.text(),/HR-SNAPSHOT-006/);
  for (const value of [body.toString().replace('"user"','"system"'),body.toString().replace('[]','["invalid"]')])
    assert.throws(()=>parseTranscript(Buffer.from(value)));
});

test("preserves the public agent name while rejecting private labels and unbound chart offsets", async t => {
  const dir = await mkdtemp(join(tmpdir(),"agent-"));
  t.after(() => rm(dir,{recursive:true,force:true}));
  const links = new TranscriptLinks(dir,origin,{active:async()=>true,exclusive:async op=>op()});
  const data = {...JSON.parse(body.toString()), agent:"小雪"};
  const record = await links.publish("owner",randomUUID(),Buffer.from(JSON.stringify(data)),owns);
  const page = await links.read(record.url.split("/").pop()!, "p1");
  assert(!Buffer.isBuffer(page) && page.agent === "小雪");
  for (const agent of ["/Users/private", "x".repeat(101), 42])
    assert.throws(()=>parseTranscript(Buffer.from(JSON.stringify({...data,agent}))));
  data.messages[0].chartOffsets = [0];
  assert.throws(()=>parseTranscript(Buffer.from(JSON.stringify(data))));
});

test("cards escape the title and use only published pictures, charts revoke with the page", async t => {
  const dir = await mkdtemp(join(tmpdir(),"share-"));
  t.after(() => rm(dir,{recursive:true,force:true}));
  const {writeFile} = await import("node:fs/promises");
  await writeFile(join(dir,"share.html"),"<title>reader</title>");
  const links = new TranscriptLinks(dir,origin,{active:async()=>true,exclusive:op=>op()},dir);
  const empty = await links.publish("owner",randomUUID(),body,owns);
  assert.match(await links.card(empty.url.split("/").pop()!),/app\/icon-512.png/);
  const jpeg = Buffer.from("ffd8ffc00008080001000100ffda000200000000ffd9","hex").toString("base64");
  const message = {role:"assistant",text:"private prose",images:[jpeg],chartOffsets:[0],chartHtml:["<button>chart</button>"]};
  const serialize = (m:unknown) => Buffer.from(JSON.stringify({deviceId:"mac",title:'</title><script>$&',messages:[m]}));
  for (const bad of [{role:"user"},{chartHtml:[]},{chartHtml:["password=secret123"]},{chartHtml:["图".repeat(400000)]}])
    assert.throws(()=>parseTranscript(serialize({...message,...bad})));
  const record = await links.publish("owner",randomUUID(),serialize(message),owns);
  const token = record.url.split("/").pop()!;
  const server = createServer((req,res) => void linkRequest(links,req,res,req.url!,async()=>{ throw Error(); }));
  await new Promise<void>(resolve=>server.listen(0,"127.0.0.1",resolve));
  t.after(()=>{server.close();});
  const path = "http://127.0.0.1:"+(server.address() as AddressInfo).port+"/v2/public-links/"+token+"/";
  for (const part of ["card","i0","c0"]) {
    const head = await fetch(path+part,{method:"HEAD"});
    assert.equal(head.status,200);
    assert.equal(await head.text(),"");
  }
  const chart = await fetch(path+"c0");
  assert.match(chart.headers.get("content-type")!,/^text\/plain/);
  assert.match(chart.headers.get("content-security-policy")!,/sandbox/);
  const card = await (await fetch(path+"card")).text();
  assert.match(card,/og:title/);
  assert.ok(card.includes("&lt;/title&gt;&lt;script&gt;$&amp;"));
  assert.ok(card.includes(origin+"/v2/public-links/"+token+"/i0"));
  assert.doesNotMatch(card,/private prose|<button>|<script>/);
  assert.equal(String(await links.read(token,"c0")),message.chartHtml[0]);
  const page = await links.read(token,"p0");
  assert(!Buffer.isBuffer(page));
  assert.deepEqual(page.messages[0].embedded,[0]);
  assert(!JSON.stringify(page).includes("<button>"));
  await links.revoke("owner",record.id);
  await assert.rejects(links.read(token,"c0"));
  await assert.rejects(links.card(token));
  for (const part of ["card","i0","c0"])
    assert.equal((await fetch(path+part,{method:"HEAD"})).status,404);
  const denied = await fetch(path+"card");
  assert.equal(denied.status,404);
  assert.doesNotMatch(await denied.text(), /og:image/);
});

test("rejects invalid public message timestamps", () => {
  for (const timestampMs of [-1, 1.5, "123", null, 253402300800000]) {
    assert.throws(() => parseTranscript(Buffer.from(JSON.stringify({
      deviceId:"mac",title:"t",messages:[{role:"user",text:"q",images:[],timestampMs}],
    }))));
  }
});
