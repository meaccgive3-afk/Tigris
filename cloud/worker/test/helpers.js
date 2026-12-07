import { Miniflare } from "miniflare";
import { readFileSync } from "node:fs";
import { build } from "esbuild";

export const SECRETS = { TV_SECRET: "test-pepper", OAUTH_CLIENT_SECRET: "test-client-secret", OWNER_PASSWORD: "test-owner-pw" };
export const REDIRECT = "https://c2c-us.smartthings.com/oauth/callback";

export async function start(extra = {}) {
  const out = await build({ entryPoints: ["src/index.js"], bundle: true, format: "esm", write: false, platform: "neutral", target: "es2022" });
  const mf = new Miniflare({
    modules: true,
    script: out.outputFiles[0].text,
    compatibilityDate: "2024-11-01",
    durableObjects: { TV_CONNECTION: { className: "TVConnection", useSQLite: true } },
    bindings: {
      ...SECRETS,
      OAUTH_CLIENT_ID: "salos-smartthings", DEVICE_ID: "salos-tv",
      DEVICE_PROFILE_ID: "9b5b5759-d68e-4b2a-a3ba-173690a579a6", ...extra,
    },
  });
  await mf.ready;
  return mf;
}

export async function oauthLogin(mf, { password = SECRETS.OWNER_PASSWORD } = {}) {
  const q = new URLSearchParams({ client_id: "salos-smartthings", redirect_uri: REDIRECT, response_type: "code", state: "st-state-1", scope: "devices:read devices:control" });
  const page = await mf.dispatchFetch(`https://w.test/oauth/authorize?${q}`);
  const text = await page.text();
  const nonce = /name="nonce" value="([^"]+)"/.exec(text)?.[1];
  const form = new URLSearchParams({ nonce, password, client_id: "salos-smartthings", redirect_uri: REDIRECT, state: "st-state-1", scope: "devices:read devices:control" });
  const post = await mf.dispatchFetch("https://w.test/oauth/authorize", { method: "POST", body: form, redirect: "manual" });
  return { page, text, nonce, post, form };
}

export async function getTokens(mf) {
  const { post } = await oauthLogin(mf);
  const loc = new URL(post.headers.get("location"));
  const body = new URLSearchParams({ grant_type: "authorization_code", code: loc.searchParams.get("code"), redirect_uri: REDIRECT, client_id: "salos-smartthings", client_secret: SECRETS.OAUTH_CLIENT_SECRET });
  const r = await mf.dispatchFetch("https://w.test/oauth/token", { method: "POST", body });
  return { res: r, json: await r.json(), loc };
}

export async function pairTv(mf) {
  const s = await (await mf.dispatchFetch("https://w.test/tv/pair/start", { method: "POST", body: "{}" })).json();
  const form = new URLSearchParams({ code: s.code, password: SECRETS.OWNER_PASSWORD });
  await mf.dispatchFetch("https://w.test/pair", { method: "POST", body: form });
  const st = await (await mf.dispatchFetch("https://w.test/tv/pair/status", { method: "POST", body: JSON.stringify({ code: s.code, pairSecret: s.pairSecret }) })).json();
  return st.deviceToken;
}

export async function connectTv(mf, token, onCmd) {
  const res = await mf.dispatchFetch("https://w.test/tv/connect", { headers: { upgrade: "websocket", authorization: `Bearer ${token}` } });
  const ws = res.webSocket;
  ws.accept();
  ws.addEventListener("message", (ev) => {
    const m = JSON.parse(ev.data);
    if (m.t === "cmd") onCmd(m, ws);
  });
  return { res, ws };
}

export const wait = (ms) => new Promise((r) => setTimeout(r, ms));
