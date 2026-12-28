// Real Chromium/production-component QA with an isolated fake transport; no account or service access.
// node web/scripts/check-pin-import.mjs <chrome executable> <output directory>
import assert from 'node:assert/strict';
import { mkdtemp, writeFile, readFile, mkdir, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { spawn } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createServer, mergeConfig } from 'vite';
import base from '../vite.config.ts';
const [chrome, outputDirectory] = process.argv.slice(2);
if (!chrome || !outputDirectory) throw Error('Pass Chrome executable and output directory');
const root = fileURLToPath(new URL('../', import.meta.url));
const fixture = await mkdtemp(path.join(root, '.pin-import-'));
const profile = await mkdtemp(path.join(tmpdir(), 'hg296-chrome-'));
const output = path.resolve(outputDirectory);
let browser, server, socket;
try {
  await mkdir(output, {recursive:true});
  await writeFile(path.join(fixture,'index.html'), '<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><div id="root"></div><script type="module" src="./fixture.tsx"></script>');
  await writeFile(path.join(fixture,'fixture.tsx'), `
import {render} from 'preact';
import {AppContext} from '../src/app/store';
import {LegacyPinImport} from '../src/ui/LegacyPinImport'; import '../src/styles.css';
const device={deviceId:'qa', desktopDisplayName:'Mac mini'};
const app={t:zh=>zh, language:'zh', device};
localStorage.setItem('hermes-go.pins.qa',JSON.stringify(['default/a','work/b']));
const rows=[{id:'a',profile:'default',title:'测试会话',pinned:false},{id:'b',profile:'work',title:'跨端会话置顶交互与迁移检查',pinned:false}];
function Fixture(){return <AppContext.Provider value={app}><LegacyPinImport device={device} rows={rows} apply={(rows,set)=>window.selection=[...set]}/></AppContext.Provider>}
render(<Fixture/>, document.getElementById('root'));`);
  server = await createServer(mergeConfig(base, {root, configFile:false, server:{host:'127.0.0.1',port:0}}));
  await server.listen();
  browser = spawn(chrome, ['--headless','--no-first-run','--no-default-browser-check','--remote-debugging-port=0',`--user-data-dir=${profile}`,'about:blank'], {stdio:'ignore'});
  let port;
  for(let i=0;i<100;i++){try{port=(await readFile(path.join(profile,'DevToolsActivePort'),'utf8')).split('\n')[0];break;}catch{await new Promise(r=>setTimeout(r,100));}}
  assert(port,'Chrome did not start');
  const target = await (await fetch(`http://127.0.0.1:${port}/json/new?about:blank`,{method:'PUT'})).json();
  socket = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve,reject)=>{socket.onopen=resolve;socket.onerror=reject});
  let sequence=0; const pending=new Map();
  socket.onmessage=event=>{const m=JSON.parse(event.data);if(m.id){const p=pending.get(m.id);pending.delete(m.id);m.error?p.reject(Error(JSON.stringify(m.error))):p.resolve(m.result);}};
  const call=(method,params={})=>new Promise((resolve,reject)=>{const id=++sequence;pending.set(id,{resolve,reject});socket.send(JSON.stringify({id,method,params}));});
  const evaluate=async expression=>{const r=await call('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true});if(r.exceptionDetails)throw Error(JSON.stringify(r.exceptionDetails));return r.result.value;};
  await call('Page.enable'); await call('Runtime.enable');

  for(const width of [320,390]) {
    await call('Emulation.setDeviceMetricsOverride',{width,height:750,deviceScaleFactor:1,mobile:true});
    await call('Page.navigate',{url:`http://127.0.0.1:${server.httpServer.address().port}/app/${path.basename(fixture)}/index.html?w=${width}`});
    for(let i=0;i<100;i++){if(await evaluate('!!document.querySelector(".pin-import")'))break;await new Promise(r=>setTimeout(r,50));}
    assert(await evaluate('document.querySelector("button.sheet-action").disabled'));
    await evaluate(`document.documentElement.dataset.theme='${width===320?'dark':'light'}';document.querySelector('input').click()`);
    await new Promise(r=>setTimeout(r,400));
    await writeFile(path.join(output,width+'.png'),Buffer.from((await call('Page.captureScreenshot',{format:'png'})).data,'base64'));
    await evaluate(`document.querySelector("button.sheet-action").click()`);
    assert.deepEqual(await evaluate('window.selection'),['default/a']);
    await call('Page.navigate',{url:'about:blank'});
    await new Promise(r=>setTimeout(r,100));
  }
  console.log("PIN_UI_OK");
} finally {
  socket?.close(); browser?.kill('SIGTERM'); await server?.close();
  await rm(fixture,{recursive:true,force:true});
  // Chrome may still be flushing its own disposable profile; keep it outside the repository.
}
