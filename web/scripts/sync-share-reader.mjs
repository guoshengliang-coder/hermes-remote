// Run after the normal Web build. Android must also build on hosts without Node.
import { mkdirSync, readFileSync, writeFileSync, readdirSync } from "node:fs";
const dist = new URL("../dist/", import.meta.url);
const assets = new URL("../../android/app/src/main/assets/share-reader/", import.meta.url);
const html = readFileSync(new URL("share.html", dist), "utf8");
const files = { "share.html": html, "chart-frame.html": readFileSync(new URL("chart-frame.html",dist),"utf8") };
for (const [, name] of html.matchAll(/"\/app\/assets\/((?:share|render)-[\w-]+\.(?:css|js))"/g))
  files[name] = readFileSync(new URL("assets/"+name, dist), "utf8");
if (Object.keys(files).length !== 5) throw Error("Review the reader dependency list before packaging");
files["licenses.txt"] = ["markdown-it","dompurify","mdurl","punycode.js","entities","uc.micro","linkify-it"].map(pkg => {
  const root = new URL("../node_modules/"+pkg+"/",import.meta.url);
  const license = readdirSync(root).find(n=>/^license(-MIT)?(\.txt|\.md)?$/i.test(n));
  if (!license) throw Error(pkg);
  return pkg+"\n"+readFileSync(new URL(license,root),"utf8");
}).join("\n\n").replace(/[ \t]+$/gm,"").trimEnd()+"\n";
mkdirSync(assets,{recursive:true});
for (const [name, data] of Object.entries(files)) {
  const url = new URL(name, assets);
  if (process.argv.includes("--check")) {
    if (readFileSync(url,"utf8") !== data) throw Error("Reader mismatch: "+name);
  } else writeFileSync(url,data);
}
for (const name of readdirSync(assets))
  if (!Object.hasOwn(files,name)) throw Error("Remove stale reader asset: "+name);
