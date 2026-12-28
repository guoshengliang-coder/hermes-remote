import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const read = path => readFileSync(new URL(path, import.meta.url), "utf8");
const site = read("../deploy/nginx.conf.example");
const reader = read("../../deploy/transcript-links.nginx.conf.template");
const headers = read("../../deploy/transcript-headers.nginx.conf.template");
const routes = [...reader.matchAll(/location ~ "([^"]+)"/g)].map(match => new RegExp(match[1]));
const token = "a".repeat(64) + "." + "_".repeat(32);

test("reader shares the existing website TLS server without replacing its fallback", () => {
  assert.match(site, /server_name go\.mrlgs\.net;/);
  assert.match(site, /# include \/etc\/nginx\/snippets\/transcript-links\.conf;/);
  assert.match(site, /location \/ \{\s+proxy_pass http:\/\/127\.0\.0\.1:4174;/);
  assert.doesNotMatch(reader, /^\s*(server |listen |ssl_certificate|location \/ )/m);
  for (const path of ["/", "/download/", "/app/", "/app/assets/index-X.js", "/v2/transcript-links", "/s/bad"]) {
    assert.ok(!routes.some(route => route.test(path)), path);
  }
  for (const path of ["/s/"+token, "/app/icon-512.png", "/app/chart-frame.html", "/v2/public-links/"+token+"/c0", "/app/assets/share-A_B.js", "/app/assets/render-A_B.js",
    "/app/assets/share-A_B.css", "/v2/public-links/"+token+"/p0", "/v2/public-links/"+token+"/i1"]) {
    assert.equal(routes.filter(route => route.test(path)).length, 1, path);
  }
});

test("public reads discard incoming credentials and malformed links stay out of the website", () => {
  for (const prefix of ["/s/", "/v2/public-links/"]) {
    assert.ok(reader.includes("location "+prefix+" { access_log off; error_log /dev/null; return 404; }"));
  }
  assert.match(reader, /proxy_pass_request_headers off;/);
  assert.match(reader, /proxy_pass_request_body off;/);
  assert.doesNotMatch(reader, /proxy_set_header (Cookie|Authorization|Referer)/i);
  assert.equal(reader.match(/include .*transcript-headers\.conf;/g)?.length, routes.length);
  assert.match(headers, /Referrer-Policy no-referrer/);
  assert.match(headers, /private, no-store/);
});
