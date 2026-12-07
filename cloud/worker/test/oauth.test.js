import { test, after } from "node:test";
import assert from "node:assert/strict";
import { start, oauthLogin, getTokens, SECRETS, REDIRECT } from "./helpers.js";

const mf = await start();
after(() => mf.dispose());

test("regression: GET login page then POST finds the session (no expired_session)", async () => {
  const { page, nonce, post } = await oauthLogin(mf);
  assert.equal(page.status, 200);
  assert.ok(nonce && nonce.length > 20, "nonce is rendered into the form");
  assert.equal(post.status, 302);
  const loc = new URL(post.headers.get("location"));
  assert.equal(loc.origin + loc.pathname, REDIRECT);
  assert.equal(loc.searchParams.get("state"), "st-state-1");
  assert.ok(loc.searchParams.get("code"));
});

test("immediate post after GET works repeatedly", async () => {
  for (let i = 0; i < 5; i++) {
    const { post } = await oauthLogin(mf);
    assert.equal(post.status, 302);
  }
});

test("authorization code exchange and refresh", async () => {
  const { res, json } = await getTokens(mf);
  assert.equal(res.status, 200);
  assert.equal(json.token_type, "Bearer");
  assert.ok(json.access_token && json.refresh_token);
  assert.equal(json.expires_in, 86400);
  const body = new URLSearchParams({ grant_type: "refresh_token", refresh_token: json.refresh_token, client_id: "salos-smartthings", client_secret: SECRETS.OAUTH_CLIENT_SECRET });
  const r2 = await mf.dispatchFetch("https://w.test/oauth/token", { method: "POST", body });
  const j2 = await r2.json();
  assert.equal(r2.status, 200);
  assert.ok(j2.access_token && j2.access_token !== json.access_token);
});

test("code is single use", async () => {
  const { post } = await oauthLogin(mf);
  const code = new URL(post.headers.get("location")).searchParams.get("code");
  const body = () => new URLSearchParams({ grant_type: "authorization_code", code, redirect_uri: REDIRECT, client_id: "salos-smartthings", client_secret: SECRETS.OAUTH_CLIENT_SECRET });
  assert.equal((await mf.dispatchFetch("https://w.test/oauth/token", { method: "POST", body: body() })).status, 200);
  assert.equal((await mf.dispatchFetch("https://w.test/oauth/token", { method: "POST", body: body() })).status, 400);
});

test("a login nonce is single use and the retry page offers a restart link", async () => {
  const { form } = await oauthLogin(mf);
  const again = await mf.dispatchFetch("https://w.test/oauth/authorize", { method: "POST", body: form, redirect: "manual" });
  assert.equal(again.status, 400);
  const t = await again.text();
  assert.match(t, /Start again/);
  assert.match(t, /href="\/oauth\/authorize\?[^"]*client_id=salos-smartthings/);
  assert.ok(!t.includes("expired_session"));
});

test("wrong password keeps the session so a typo does not force a restart", async () => {
  const bad = await oauthLogin(mf, { password: "nope" });
  assert.equal(bad.post.status, 401);
  const form = new URLSearchParams(bad.form); form.set("password", SECRETS.OWNER_PASSWORD);
  const ok = await mf.dispatchFetch("https://w.test/oauth/authorize", { method: "POST", body: form, redirect: "manual" });
  assert.equal(ok.status, 302);
});

test("redirect_uri is strictly checked", async () => {
  const q = new URLSearchParams({ client_id: "salos-smartthings", redirect_uri: "https://evil.example/cb", response_type: "code", state: "s" });
  const r = await mf.dispatchFetch(`https://w.test/oauth/authorize?${q}`);
  assert.equal(r.status, 400);
  const q2 = new URLSearchParams({ client_id: "other", redirect_uri: REDIRECT, response_type: "code", state: "s" });
  assert.equal((await mf.dispatchFetch(`https://w.test/oauth/authorize?${q2}`)).status, 400);
  const q3 = new URLSearchParams({ client_id: "salos-smartthings", redirect_uri: REDIRECT, response_type: "code" });
  assert.equal((await mf.dispatchFetch(`https://w.test/oauth/authorize?${q3}`)).status, 400);
});

test("token endpoint rejects wrong client secret", async () => {
  const body = new URLSearchParams({ grant_type: "authorization_code", code: "x", client_id: "salos-smartthings", client_secret: "wrong" });
  assert.equal((await mf.dispatchFetch("https://w.test/oauth/token", { method: "POST", body })).status, 401);
});

test("login attempts are rate limited", async () => {
  const mf2 = await start();
  let last;
  for (let i = 0; i < 12; i++) last = (await oauthLogin(mf2, { password: "bad" })).post.status;
  assert.equal(last, 429);
  await mf2.dispose();
});

test("logs never contain secrets", async () => {
  const lines = [];
  const orig = console.log;
  // Worker logs go to the Miniflare process console; here we check the redaction helper directly.
  const { log } = await import("../src/util.js");
  console.log = (s) => lines.push(s);
  log("x", { password: "hunter2", authorization: "Bearer abc", note: "ok" });
  console.log = orig;
  assert.ok(!lines[0].includes("hunter2") && !lines[0].includes("abc"));
  assert.match(lines[0], /"note":"ok"/);
});
