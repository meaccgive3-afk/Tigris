// salOS Cloud: OAuth server, SmartThings Schema webhook and TV WebSocket hub.
// One Durable Object ("TVConnection", id "main") owns every piece of state, so the
// OAuth login page (GET), the form post (POST) and the token endpoint always read and
// write the same storage.

import { json, html, esc, randomToken, randomPairCode, hashSecret, safeEqual, bearer, clientIp, log, uuid } from "./util.js";
import {
  ERR, respHeaders, globalError, discoveryResponse, toStStates, validateCommand,
} from "./schema.js";

export const ST_REDIRECTS = [
  "https://c2c-us.smartthings.com/oauth/callback",
  "https://c2c-eu.smartthings.com/oauth/callback",
  "https://c2c-ap.smartthings.com/oauth/callback",
];

const SESSION_TTL_MS = 10 * 60 * 1000; // login page stays valid 10 minutes
const CODE_TTL_MS = 5 * 60 * 1000;
const ACCESS_TTL_S = 24 * 3600;
const PAIR_TTL_MS = 10 * 60 * 1000;
const COMMAND_TIMEOUT_MS = 8000;
const REQUEST_CACHE_MS = 10 * 60 * 1000;
const MAX_BODY = 64 * 1024;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/health") return json({ ok: true, service: "salos-cloud" });
    const stub = env.TV_CONNECTION.get(env.TV_CONNECTION.idFromName("main"));
    try {
      return await stub.fetch(request);
    } catch (e) {
      log("worker_error", { message: String(e && e.message) });
      return json({ error: "internal_error" }, 500);
    }
  },
};

export class TVConnection {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    this.sql = ctx.storage.sql;
    this.pending = new Map(); // commandId -> {resolve, timer}
    this.#init();
    // Keepalive without waking the object: the runtime answers "ping" with "pong".
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  #init() {
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS oauth_sessions (nonce TEXT PRIMARY KEY, client_id TEXT, redirect_uri TEXT, state TEXT, scope TEXT, expires INTEGER);
      CREATE TABLE IF NOT EXISTS auth_codes (hash TEXT PRIMARY KEY, redirect_uri TEXT, scope TEXT, expires INTEGER);
      CREATE TABLE IF NOT EXISTS tokens (hash TEXT PRIMARY KEY, kind TEXT, expires INTEGER, family TEXT);
      CREATE TABLE IF NOT EXISTS pairings (code TEXT PRIMARY KEY, secret_hash TEXT, status TEXT, expires INTEGER, device_name TEXT, token_hash TEXT, delivered INTEGER DEFAULT 0);
      CREATE TABLE IF NOT EXISTS device_tokens (hash TEXT PRIMARY KEY, created INTEGER, last_seen INTEGER);
      CREATE TABLE IF NOT EXISTS rate (k TEXT PRIMARY KEY, window INTEGER, n INTEGER);
      CREATE TABLE IF NOT EXISTS seen_requests (request_id TEXT PRIMARY KEY, response TEXT, ts INTEGER);
      CREATE TABLE IF NOT EXISTS tv_state (capability TEXT, attribute TEXT, value TEXT, unit TEXT, ts INTEGER, PRIMARY KEY (capability, attribute));
      CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT);
    `);
  }

  // ---------- small storage helpers ----------
  #meta(k) { const r = this.sql.exec("SELECT v FROM meta WHERE k=?", k).toArray()[0]; return r ? r.v : null; }
  #setMeta(k, v) { this.sql.exec("INSERT INTO meta(k,v) VALUES(?,?) ON CONFLICT(k) DO UPDATE SET v=excluded.v", k, v); }
  #delMeta(k) { this.sql.exec("DELETE FROM meta WHERE k=?", k); }

  /** Fixed-window rate limit. Returns true when the call is allowed. */
  #allow(key, max, windowMs) {
    const now = Date.now();
    const w = Math.floor(now / windowMs);
    const r = this.sql.exec("SELECT window, n FROM rate WHERE k=?", key).toArray()[0];
    if (!r || r.window !== w) {
      this.sql.exec("INSERT INTO rate(k,window,n) VALUES(?,?,1) ON CONFLICT(k) DO UPDATE SET window=excluded.window, n=1", key, w);
      return true;
    }
    if (r.n >= max) return false;
    this.sql.exec("UPDATE rate SET n=n+1 WHERE k=?", key);
    return true;
  }

  /** True when `key` already hit `max` in the current window (read only). */
  #blocked(key, max, windowMs) {
    const r = this.sql.exec("SELECT window, n FROM rate WHERE k=?", key).toArray()[0];
    return !!r && r.window === Math.floor(Date.now() / windowMs) && r.n >= max;
  }

  #cleanup() {
    const now = Date.now();
    this.sql.exec("DELETE FROM oauth_sessions WHERE expires<?", now);
    this.sql.exec("DELETE FROM auth_codes WHERE expires<?", now);
    this.sql.exec("DELETE FROM pairings WHERE expires<? AND status!='approved'", now);
    this.sql.exec("DELETE FROM seen_requests WHERE ts<?", now - REQUEST_CACHE_MS);
    this.sql.exec("DELETE FROM rate WHERE window < ?", Math.floor(now / 3600000) - 48);
  }

  // ---------- routing ----------
  async fetch(request) {
    const url = new URL(request.url);
    const p = url.pathname;
    const m = request.method;
    this.#cleanup();
    if (p === "/connection/health" && m === "GET") return this.#connectionHealth();
    if (p === "/tv/status" && m === "GET") return this.#tvStatus(request);
    if (p === "/tv/connect") return this.#tvConnect(request);
    if (p === "/tv/pair/start" && m === "POST") return this.#pairStart(request);
    if (p === "/tv/pair/status" && m === "POST") return this.#pairStatus(request);
    if (p === "/pair" && m === "GET") return this.#pairPage(url);
    if (p === "/pair" && m === "POST") return this.#pairApprove(request);
    if (p === "/oauth/authorize" && m === "GET") return this.#authorizeGet(request, url);
    if (p === "/oauth/authorize" && m === "POST") return this.#authorizePost(request);
    if (p === "/oauth/token" && m === "POST") return this.#token(request);
    if (p === "/smartthings" && m === "POST") return this.#smartthings(request);
    if (p === "/") return json({ service: "salos-cloud", ok: true });
    return json({ error: "not_found" }, 404);
  }

  #connectionHealth() {
    return json({ ok: true, tvOnline: this.#online(), lastSeen: Number(this.#meta("tv_last_seen") || 0) || null,
      linked: this.sql.exec("SELECT COUNT(*) c FROM tokens WHERE kind='refresh'").one().c > 0,
      callbackConfigured: !!this.#meta("cb_refresh") });
  }

  async #ownerOk(request) {
    const ip = clientIp(request);
    if (this.#blocked(`ownerfail:${ip}`, 10, 10 * 60 * 1000)) return "rate";
    const given = bearer(request);
    if (given && (await safeEqual(given, this.env.OWNER_PASSWORD))) return "ok";
    this.#allow(`ownerfail:${ip}`, 1e9, 10 * 60 * 1000);
    return "no";
  }

  async #tvStatus(request) {
    const r = await this.#ownerOk(request);
    if (r === "rate") return json({ error: "rate_limited" }, 429);
    if (r !== "ok") return json({ error: "unauthorized" }, 401);
    return json({
      tvOnline: this.#online(),
      lastSeen: Number(this.#meta("tv_last_seen") || 0) || null,
      appVersion: this.#meta("tv_app_version"),
      state: this.#tvStates(),
      callbackConfigured: !!this.#meta("cb_refresh"),
      supported: JSON.parse(this.#meta("tv_supported") || "[]"),
    });
  }

  // =====================================================================================
  // OAuth 2.0 (authorization code) for SmartThings account linking
  // =====================================================================================

  #validateAuthParams(p) {
    const { client_id, redirect_uri, response_type, state } = p;
    if (client_id !== (this.env.OAUTH_CLIENT_ID || "salos-smartthings")) return "unknown client_id";
    if (!ST_REDIRECTS.includes(redirect_uri)) return "redirect_uri is not allowed";
    if (response_type !== "code") return "response_type must be code";
    if (!state || state.length > 2048) return "state is missing";
    return null;
  }

  #authorizeGet(request, url) {
    const q = Object.fromEntries(url.searchParams);
    const bad = this.#validateAuthParams(q);
    if (bad) {
      log("oauth_authorize_rejected", { reason: bad });
      return html(errorPage("Authorization request is not valid", bad, null), 400);
    }
    const nonce = randomToken(24);
    // Synchronous SQLite write: it is committed before the response below is built.
    this.sql.exec(
      "INSERT INTO oauth_sessions(nonce,client_id,redirect_uri,state,scope,expires) VALUES(?,?,?,?,?,?)",
      nonce, q.client_id, q.redirect_uri, q.state, q.scope || "", Date.now() + SESSION_TTL_MS,
    );
    log("oauth_session_created", { redirect: new URL(q.redirect_uri).host });
    return html(loginPage(nonce, q));
  }

  async #authorizePost(request) {
    const ip = clientIp(request);
    let f;
    try { f = await request.formData(); } catch { return html(errorPage("Bad form", "The form could not be read.", null), 400); }
    const nonce = String(f.get("nonce") || "");
    const restart = restartUrl(f);
    // Only wrong passwords count toward the lockout (8 per 10 minutes); everything else has generous headroom.
    if (!this.#allow(`loginpost:${ip}`, 120, 10 * 60 * 1000) || this.#blocked(`loginfail:${ip}`, 8, 10 * 60 * 1000)) {
      log("oauth_login_rate_limited", {});
      return html(errorPage("Too many attempts", "Wait a few minutes and start again.", restart), 429);
    }
    const sess = nonce ? this.sql.exec("SELECT * FROM oauth_sessions WHERE nonce=?", nonce).toArray()[0] : null;
    if (!sess) {
      log("oauth_session_missing", { hasNonce: nonce.length > 0 });
      return html(errorPage("Session not found", "This login page was opened a while ago or already used. Start the authorization again.", restart), 400);
    }
    if (sess.expires < Date.now()) {
      this.sql.exec("DELETE FROM oauth_sessions WHERE nonce=?", nonce);
      log("oauth_session_expired", {});
      return html(errorPage("Session expired", "The login page is valid for 10 minutes. Start the authorization again.", restart), 400);
    }
    const ok = await safeEqual(String(f.get("password") || ""), this.env.OWNER_PASSWORD);
    if (!ok) {
      // The session stays valid so a typo does not force a restart.
      this.#allow(`loginfail:${ip}`, 1e9, 10 * 60 * 1000);
      log("oauth_login_bad_password", {});
      return html(loginPage(nonce, { client_id: sess.client_id, redirect_uri: sess.redirect_uri, state: sess.state, scope: sess.scope }, "Wrong password."), 401);
    }
    // One use only: delete first, then mint the code.
    this.sql.exec("DELETE FROM oauth_sessions WHERE nonce=?", nonce);
    const code = randomToken(32);
    this.sql.exec("INSERT INTO auth_codes(hash,redirect_uri,scope,expires) VALUES(?,?,?,?)",
      await hashSecret(this.env, code), sess.redirect_uri, sess.scope, Date.now() + CODE_TTL_MS);
    const dest = new URL(sess.redirect_uri);
    dest.searchParams.set("code", code);
    dest.searchParams.set("state", sess.state);
    log("oauth_code_issued", { redirect: dest.host });
    return new Response(null, { status: 302, headers: { location: dest.toString(), "cache-control": "no-store" } });
  }

  async #clientAuth(request, form) {
    let id = form.get("client_id"), secret = form.get("client_secret");
    const h = request.headers.get("authorization") || "";
    const m = /^Basic\s+(\S+)$/i.exec(h);
    if (m) {
      try {
        const [a, ...b] = atob(m[1]).split(":");
        id = decodeURIComponent(a); secret = decodeURIComponent(b.join(":"));
      } catch { return false; }
    }
    const idOk = id === (this.env.OAUTH_CLIENT_ID || "salos-smartthings");
    const secOk = await safeEqual(String(secret || ""), this.env.OAUTH_CLIENT_SECRET);
    return idOk && secOk;
  }

  async #token(request) {
    const ip = clientIp(request);
    if (!this.#allow(`token:${ip}`, 60, 60 * 1000)) return json({ error: "rate_limited" }, 429);
    const ct = request.headers.get("content-type") || "";
    let form;
    try {
      if (ct.includes("application/json")) form = new URLSearchParams(Object.entries(await request.json()).map(([k, v]) => [k, String(v)]));
      else form = await request.formData();
    } catch { return json({ error: "invalid_request" }, 400); }
    const get = (k) => (form.get ? form.get(k) : null);
    if (!(await this.#clientAuth(request, form))) {
      log("oauth_token_bad_client", {});
      return json({ error: "invalid_client" }, 401);
    }
    const grant = get("grant_type");
    if (grant === "authorization_code") {
      const code = String(get("code") || "");
      const h = await hashSecret(this.env, code);
      const row = this.sql.exec("SELECT * FROM auth_codes WHERE hash=?", h).toArray()[0];
      this.sql.exec("DELETE FROM auth_codes WHERE hash=?", h); // single use even if validation fails below
      if (!row || row.expires < Date.now()) { log("oauth_token_bad_code", {}); return json({ error: "invalid_grant" }, 400); }
      if (get("redirect_uri") && get("redirect_uri") !== row.redirect_uri) return json({ error: "invalid_grant", error_description: "redirect_uri mismatch" }, 400);
      return json(await this.#issueTokens(randomToken(12)));
    }
    if (grant === "refresh_token") {
      const rt = String(get("refresh_token") || "");
      const h = await hashSecret(this.env, rt);
      const row = this.sql.exec("SELECT * FROM tokens WHERE hash=? AND kind='refresh'", h).toArray()[0];
      if (!row) return json({ error: "invalid_grant" }, 400);
      // The refresh token stays valid (SmartThings keeps one); only a new access token is minted.
      return json(await this.#issueAccess(row.family, rt));
    }
    return json({ error: "unsupported_grant_type" }, 400);
  }

  async #issueAccess(family, refreshToken) {
    const access = randomToken(32);
    this.sql.exec("INSERT INTO tokens(hash,kind,expires,family) VALUES(?,?,?,?)", await hashSecret(this.env, access), "access", Date.now() + ACCESS_TTL_S * 1000, family);
    const out = { token_type: "Bearer", access_token: access, expires_in: ACCESS_TTL_S };
    if (refreshToken) out.refresh_token = refreshToken;
    return out;
  }

  async #issueTokens(family) {
    const refresh = randomToken(40);
    this.sql.exec("INSERT INTO tokens(hash,kind,expires,family) VALUES(?,?,?,?)", await hashSecret(this.env, refresh), "refresh", Number.MAX_SAFE_INTEGER, family);
    return this.#issueAccess(family, refresh);
  }

  /** "ok", "expired" or "invalid" for an access token from SmartThings. */
  async #checkAccess(token) {
    if (!token) return "invalid";
    const row = this.sql.exec("SELECT expires FROM tokens WHERE hash=? AND kind='access'", await hashSecret(this.env, token)).toArray()[0];
    if (!row) return "invalid";
    return row.expires < Date.now() ? "expired" : "ok";
  }

  async #revokeAccessFamily(token) {
    const h = await hashSecret(this.env, token);
    const row = this.sql.exec("SELECT family FROM tokens WHERE hash=?", h).toArray()[0];
    if (row) this.sql.exec("DELETE FROM tokens WHERE family=?", row.family);
  }

  // =====================================================================================
  // Pairing a TV with a per-device token (no shared secret inside the APK)
  // =====================================================================================

  async #pairStart(request) {
    const ip = clientIp(request);
    if (!this.#allow(`pairstart:${ip}`, 6, 10 * 60 * 1000)) return json({ error: "rate_limited" }, 429);
    let body = {};
    try { body = await request.json(); } catch { /* optional body */ }
    const code = randomPairCode(8);
    const secret = randomToken(24);
    this.sql.exec("INSERT INTO pairings(code,secret_hash,status,expires,device_name) VALUES(?,?,?,?,?)",
      code, await hashSecret(this.env, secret), "pending", Date.now() + PAIR_TTL_MS, String(body.name || "salOS TV").slice(0, 60));
    log("pair_started", {});
    return json({ code, pairSecret: secret, expiresInSeconds: PAIR_TTL_MS / 1000, approveUrl: new URL("/pair", request.url).toString() });
  }

  async #pairStatus(request) {
    const ip = clientIp(request);
    if (!this.#allow(`pairstatus:${ip}`, 120, 10 * 60 * 1000)) return json({ error: "rate_limited" }, 429);
    let b;
    try { b = await request.json(); } catch { return json({ error: "invalid_request" }, 400); }
    const row = this.sql.exec("SELECT * FROM pairings WHERE code=?", String(b.code || "")).toArray()[0];
    if (!row || !(await safeEqual(await hashSecret(this.env, String(b.pairSecret || "")), row.secret_hash))) return json({ status: "unknown" }, 404);
    if (row.expires < Date.now() && row.status !== "approved") return json({ status: "expired" });
    if (row.status === "approved" && !row.delivered) {
      // Hand the device token over exactly once, then keep only its hash.
      const token = randomToken(40);
      const h = await hashSecret(this.env, token);
      this.sql.exec("INSERT INTO device_tokens(hash,created,last_seen) VALUES(?,?,?)", h, Date.now(), Date.now());
      this.sql.exec("UPDATE pairings SET delivered=1, token_hash=? WHERE code=?", h, row.code);
      log("pair_delivered", {});
      return json({ status: "approved", deviceToken: token, deviceId: this.env.DEVICE_ID || "salos-tv" });
    }
    if (row.status === "approved") return json({ status: "already_delivered" });
    return json({ status: row.status });
  }

  #pairPage(url) {
    return html(pairPage(url.searchParams.get("code") || ""));
  }

  async #pairApprove(request) {
    const ip = clientIp(request);
    if (this.#blocked(`pairfail:${ip}`, 8, 10 * 60 * 1000)) return html(errorPage("Too many attempts", "Wait a few minutes.", "/pair"), 429);
    let f;
    try { f = await request.formData(); } catch { return html(errorPage("Bad form", "The form could not be read.", "/pair"), 400); }
    const code = String(f.get("code") || "").trim().toUpperCase();
    if (!(await safeEqual(String(f.get("password") || ""), this.env.OWNER_PASSWORD))) {
      this.#allow(`pairfail:${ip}`, 1e9, 10 * 60 * 1000);
      return html(pairPage(code, "Wrong password."), 401);
    }
    const row = this.sql.exec("SELECT * FROM pairings WHERE code=?", code).toArray()[0];
    if (!row || row.expires < Date.now()) return html(pairPage(code, "Code not found or expired. Open salOS Cloud on the TV for a new code."), 400);
    this.sql.exec("UPDATE pairings SET status='approved' WHERE code=?", code);
    log("pair_approved", {});
    return html(simplePage("TV paired", "Return to the TV. It will connect in a few seconds."));
  }

  // =====================================================================================
  // TV WebSocket (hibernation API)
  // =====================================================================================

  async #tvConnect(request) {
    if ((request.headers.get("upgrade") || "").toLowerCase() !== "websocket") return json({ error: "websocket_required" }, 426);
    const ip = clientIp(request);
    if (!this.#allow(`tvconnect:${ip}`, 30, 60 * 1000)) return json({ error: "rate_limited" }, 429);
    const token = bearer(request);
    const row = token ? this.sql.exec("SELECT hash FROM device_tokens WHERE hash=?", await hashSecret(this.env, token)).toArray()[0] : null;
    if (!row) { log("tv_connect_rejected", {}); return json({ error: "unauthorized" }, 401); }
    // Only one TV: close any older connection.
    for (const ws of this.ctx.getWebSockets()) { try { ws.close(1000, "replaced"); } catch { /* already closed */ } }
    const pair = new WebSocketPair();
    this.ctx.acceptWebSocket(pair[1]);
    pair[1].serializeAttachment({ since: Date.now() });
    this.sql.exec("UPDATE device_tokens SET last_seen=? WHERE hash=?", Date.now(), row.hash);
    this.#setMeta("tv_last_seen", String(Date.now()));
    log("tv_connected", {});
    return new Response(null, { status: 101, webSocket: pair[0] });
  }

  #online() { return this.ctx.getWebSockets().length > 0; }

  #tvStates() {
    return this.sql.exec("SELECT capability, attribute, value, unit FROM tv_state").toArray().map((r) => {
      let v; try { v = JSON.parse(r.value); } catch { v = r.value; }
      return r.unit ? { capability: r.capability, attribute: r.attribute, value: v, unit: r.unit } : { capability: r.capability, attribute: r.attribute, value: v };
    });
  }

  #storeStates(states) {
    const now = Date.now();
    for (const s of states || []) {
      if (!s || typeof s.capability !== "string" || typeof s.attribute !== "string") continue;
      if (s.capability.length > 40 || s.attribute.length > 40) continue;
      const v = JSON.stringify(s.value ?? null);
      if (v.length > 2000) continue;
      this.sql.exec("INSERT INTO tv_state(capability,attribute,value,unit,ts) VALUES(?,?,?,?,?) ON CONFLICT(capability,attribute) DO UPDATE SET value=excluded.value, unit=excluded.unit, ts=excluded.ts",
        s.capability, s.attribute, v, s.unit || null, now);
    }
  }

  async webSocketMessage(ws, message) {
    if (typeof message !== "string" || message.length > MAX_BODY) return;
    let m;
    try { m = JSON.parse(message); } catch { return; }
    this.#setMeta("tv_last_seen", String(Date.now()));
    if (m.t === "hello") {
      if (typeof m.appVersion === "string") this.#setMeta("tv_app_version", m.appVersion.slice(0, 40));
      if (Array.isArray(m.supported)) this.#setMeta("tv_supported", JSON.stringify(m.supported.filter((x) => typeof x === "string").slice(0, 80)));
      this.#storeStates(m.states);
      ws.send(JSON.stringify({ t: "hello_ack", serverTime: Date.now(), stLinked: !!this.#meta("cb_refresh") || this.sql.exec("SELECT COUNT(*) c FROM tokens WHERE kind='refresh'").one().c > 0 }));
      await this.#pushStates([{ capability: "healthCheck", attribute: "healthStatus", value: "online" }, ...(m.states || [])]);
    } else if (m.t === "state") {
      this.#storeStates(m.states);
      await this.#pushStates(m.states || []);
    } else if (m.t === "result" && typeof m.id === "string") {
      const p = this.pending.get(m.id);
      if (p) { clearTimeout(p.timer); this.pending.delete(m.id); p.resolve(m); }
      this.#storeStates(m.states);
    }
  }

  async webSocketClose(ws) {
    log("tv_disconnected", {});
    ws.close();
    await this.#afterDisconnect();
  }

  async webSocketError() { await this.#afterDisconnect(); }

  async #afterDisconnect() {
    // The closing socket can still be listed, so count the others.
    if (this.ctx.getWebSockets().filter((w) => w.readyState === 1).length === 0) {
      await this.#pushStates([{ capability: "healthCheck", attribute: "healthStatus", value: "offline" }], true);
    }
  }

  /** Send a command to the TV and wait for what it really did. */
  #sendToTv(capability, command, args) {
    const sockets = this.ctx.getWebSockets().filter((w) => w.readyState === 1);
    if (!sockets.length) return Promise.resolve({ ok: false, error: "offline" });
    const id = uuid();
    return new Promise((resolve) => {
      const timer = setTimeout(() => { this.pending.delete(id); resolve({ ok: false, error: "timeout" }); }, COMMAND_TIMEOUT_MS);
      this.pending.set(id, { resolve, timer });
      try {
        sockets[0].send(JSON.stringify({ t: "cmd", id, capability, command, args, deadline: Date.now() + COMMAND_TIMEOUT_MS }));
      } catch {
        clearTimeout(timer); this.pending.delete(id); resolve({ ok: false, error: "offline" });
      }
    });
  }

  // =====================================================================================
  // SmartThings Schema webhook
  // =====================================================================================

  async #smartthings(request) {
    const ip = clientIp(request);
    if (!this.#allow(`st:${ip}`, 600, 60 * 1000)) return json({ error: "rate_limited" }, 429);
    const text = await request.text();
    if (text.length > MAX_BODY) return json({ error: "too_large" }, 413);
    let body;
    try { body = JSON.parse(text); } catch { return json(globalError("interactionResult", "unknown", ERR.BAD_REQUEST, "JSON parse of body failed"), 400); }
    const h = body && body.headers;
    if (!h || h.schema !== "st-schema" || typeof h.interactionType !== "string") {
      return json(globalError("interactionResult", (h && h.requestId) || "unknown", ERR.BAD_REQUEST, "missing st-schema headers"), 400);
    }
    const type = h.interactionType;
    const rid = String(h.requestId || "").slice(0, 128);
    const token = body.authentication && body.authentication.token;
    log("st_request", { type, requestId: rid });

    if (type === "interactionResult") {
      // Information from SmartThings about problems with our earlier responses.
      log("st_interaction_result", { origin: body.originatingInteractionType, globalError: body.globalError && body.globalError.errorEnum, devices: (body.deviceState || []).length });
      if (body.deviceState) for (const d of body.deviceState) log("st_device_error", { id: d.externalDeviceId, errors: JSON.stringify(d.deviceError || []).slice(0, 300) });
      return new Response(null, { status: 204 });
    }

    const auth = await this.#checkAccess(token);
    const respType = {
      discoveryRequest: "discoveryResponse", stateRefreshRequest: "stateRefreshResponse", commandRequest: "commandResponse",
      grantCallbackAccess: "grantCallbackAccess", integrationDeleted: "integrationDeleted",
    }[type];
    if (!respType) return json(globalError("interactionResult", rid, ERR.INVALID_INTERACTION, `unsupported interaction ${type}`), 400);
    if (auth !== "ok") {
      log("st_bad_token", { type, kind: auth });
      return json(globalError(respType, rid, auth === "expired" ? ERR.TOKEN_EXPIRED : ERR.INVALID_TOKEN, "access token is not valid"));
    }

    switch (type) {
      case "discoveryRequest": {
        const needGrant = !this.#meta("cb_refresh");
        return json(discoveryResponse(this.env, rid, this.#meta("tv_app_version") || "1.0", needGrant));
      }
      case "grantCallbackAccess":
        return this.#grantCallback(body, rid);
      case "stateRefreshRequest":
        return json(this.#stateResponse("stateRefreshResponse", rid, body.devices));
      case "commandRequest":
        return this.#commandRequest(body, rid);
      case "integrationDeleted":
        await this.#revokeAccessFamily(token);
        this.#delMeta("cb_refresh"); this.#delMeta("cb_access"); this.#delMeta("cb_urls"); this.#delMeta("cb_access_exp");
        log("st_integration_deleted", {});
        return new Response(null, { status: 204 });
    }
  }

  #deviceId() { return this.env.DEVICE_ID || "salos-tv"; }

  #stateResponse(interactionType, rid, devices) {
    const online = this.#online();
    const ids = Array.isArray(devices) && devices.length ? devices.map((d) => d && d.externalDeviceId) : [this.#deviceId()];
    return {
      headers: respHeaders(interactionType, rid),
      deviceState: ids.map((id) => id === this.#deviceId()
        ? { externalDeviceId: id, deviceCookie: {}, states: toStStates(this.#tvStates(), online) }
        : { externalDeviceId: String(id), deviceError: [{ errorEnum: ERR.DEVICE_DELETED, detail: "unknown device" }] }),
    };
  }

  async #commandRequest(body, rid) {
    // The same requestId means SmartThings retried: return the stored answer, never run twice.
    const seen = this.sql.exec("SELECT response FROM seen_requests WHERE request_id=?", rid).toArray()[0];
    if (seen) { log("st_command_replay", { requestId: rid }); return json(JSON.parse(seen.response)); }
    const out = [];
    for (const dev of Array.isArray(body.devices) ? body.devices : []) {
      if (!dev || dev.externalDeviceId !== this.#deviceId()) {
        out.push({ externalDeviceId: String(dev && dev.externalDeviceId), deviceError: [{ errorEnum: ERR.DEVICE_DELETED, detail: "unknown device" }] });
        continue;
      }
      const errors = [];
      let any = false;
      for (const c of Array.isArray(dev.commands) ? dev.commands : []) {
        const v = validateCommand(c);
        if (!v.ok) { errors.push({ errorEnum: v.errorEnum, detail: v.detail }); continue; }
        const supported = JSON.parse(this.#meta("tv_supported") || "[]");
        if (supported.length && !supported.includes(`${v.capability}.${v.command}`)) {
          errors.push({ errorEnum: ERR.NOT_SUPPORTED, detail: `${v.capability}.${v.command} is not available on this TV` });
          continue;
        }
        const r = await this.#sendToTv(v.capability, v.command, v.args);
        log("tv_command", { cap: v.capability, cmd: v.command, ok: r.ok, error: r.error });
        if (r.ok) { any = true; continue; }
        const map = { offline: ERR.DEVICE_OFFLINE, timeout: ERR.DEVICE_UNAVAILABLE, unsupported: ERR.NOT_SUPPORTED, range: ERR.CONSTRAINT };
        errors.push({ errorEnum: map[r.error] || ERR.DEVICE_UNAVAILABLE, detail: String(r.detail || r.error || "failed").slice(0, 200) });
      }
      const online = this.#online();
      const entry = { externalDeviceId: dev.externalDeviceId, deviceCookie: {}, states: toStStates(this.#tvStates(), online) };
      if (errors.length) entry.deviceError = errors;
      out.push(entry);
      void any;
    }
    const resp = { headers: respHeaders("commandResponse", rid), deviceState: out };
    this.sql.exec("INSERT OR REPLACE INTO seen_requests(request_id,response,ts) VALUES(?,?,?)", rid, JSON.stringify(resp), Date.now());
    return json(resp);
  }

  // ---------- callbacks to SmartThings ----------

  async #grantCallback(body, rid) {
    const ca = body.callbackAuthentication || {};
    const urls = body.callbackUrls || {};
    const okUrl = (u) => typeof u === "string" && /^https:\/\/[a-z0-9.-]*smartthings\.com\//i.test(u);
    if (!ca.code || !okUrl(urls.oauthToken) || !okUrl(urls.stateCallback)) {
      return json(globalError("grantCallbackAccess", rid, ERR.BAD_REQUEST, "callback fields are missing"), 400);
    }
    const secret = this.env.ST_CALLBACK_CLIENT_SECRET;
    if (!secret) {
      log("st_callback_secret_missing", {});
      // The grant is acknowledged so linking works; state pushes stay off until the secret is set.
      this.#setMeta("cb_pending_urls", JSON.stringify(urls));
      return new Response(null, { status: 204 });
    }
    const res = await fetch(urls.oauthToken, {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({
        headers: respHeaders("accessTokenRequest", uuid()),
        callbackAuthentication: { grantType: "authorization_code", code: ca.code, clientId: ca.clientId || this.env.OAUTH_CLIENT_ID, clientSecret: secret },
      }),
    });
    const j = await res.json().catch(() => ({}));
    const cb = j.callbackAuthentication;
    if (!res.ok || !cb || !cb.accessToken) {
      log("st_callback_token_failed", { status: res.status });
      return json(globalError("grantCallbackAccess", rid, ERR.BAD_REQUEST, "callback token exchange failed"), 502);
    }
    this.#setMeta("cb_urls", JSON.stringify(urls));
    this.#setMeta("cb_access", cb.accessToken);
    this.#setMeta("cb_refresh", cb.refreshToken || "");
    this.#setMeta("cb_access_exp", String(Date.now() + (Number(cb.expiresIn) || 86400) * 1000 - 60000));
    log("st_callback_granted", {});
    // Push the full current state once so the app does not show stale values.
    this.ctx.waitUntil(this.#pushStates(this.#tvStates(), false, true));
    return new Response(null, { status: 204 });
  }

  async #callbackToken() {
    const urls = JSON.parse(this.#meta("cb_urls") || "null");
    const refresh = this.#meta("cb_refresh");
    if (!urls || !refresh) return null;
    if (Date.now() < Number(this.#meta("cb_access_exp") || 0) && this.#meta("cb_access")) return { urls, token: this.#meta("cb_access") };
    const res = await fetch(urls.oauthToken, {
      method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({
        headers: respHeaders("refreshAccessTokens", uuid()),
        callbackAuthentication: { grantType: "refresh_token", refreshToken: refresh, clientId: this.env.OAUTH_CLIENT_ID, clientSecret: this.env.ST_CALLBACK_CLIENT_SECRET },
      }),
    });
    const j = await res.json().catch(() => ({}));
    const cb = j.callbackAuthentication;
    if (!res.ok || !cb || !cb.accessToken) {
      log("st_callback_refresh_failed", { status: res.status });
      if (res.status >= 400 && res.status < 500) { this.#delMeta("cb_refresh"); } // next discovery asks for a new grant
      return null;
    }
    this.#setMeta("cb_access", cb.accessToken);
    this.#setMeta("cb_access_exp", String(Date.now() + (Number(cb.expiresIn) || 86400) * 1000 - 60000));
    return { urls, token: cb.accessToken };
  }

  /** stateCallback to SmartThings for states that changed on the TV (remote control, offline, ...). */
  async #pushStates(tvStates, forceOffline = false, all = false) {
    try {
      const cb = await this.#callbackToken();
      if (!cb) return;
      const online = forceOffline ? false : this.#online() || tvStates.some((s) => s.capability === "healthCheck" && s.value === "online");
      const states = all ? toStStates(this.#tvStates(), online) : toStStates(tvStates, online);
      const stamped = states.map((s) => ({ ...s, timestamp: Date.now() }));
      const res = await fetch(cb.urls.stateCallback, {
        method: "POST", headers: { "content-type": "application/json" },
        body: JSON.stringify({
          headers: respHeaders("stateCallback", uuid()),
          authentication: { tokenType: "Bearer", token: cb.token },
          deviceState: [{ externalDeviceId: this.#deviceId(), states: stamped }],
        }),
      });
      if (!res.ok) log("st_state_callback_failed", { status: res.status });
    } catch (e) {
      log("st_state_callback_error", { message: String(e && e.message) });
    }
  }
}

// =========================================================================================
// HTML pages (inline, no external assets)
// =========================================================================================

const STYLE = `<style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0b0b0d;color:#f2f2f4;font-family:-apple-system,Segoe UI,Roboto,sans-serif}
main{width:min(92vw,380px);padding:28px;border-radius:22px;background:#1a1a1e}
h1{font-size:22px;margin:0 0 6px}p{color:#a4a4ad;font-size:14px;line-height:1.5}
input{width:100%;box-sizing:border-box;padding:13px;margin:12px 0;border-radius:12px;border:1px solid #33333a;background:#0f0f12;color:#fff;font-size:16px}
button,a.btn{display:block;width:100%;box-sizing:border-box;text-align:center;text-decoration:none;padding:13px;border:0;border-radius:12px;background:#3d7cff;color:#fff;font-size:16px;font-weight:600}
.err{color:#ff6b6b}</style>`;

function shell(title, inner) {
  return `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${esc(title)}</title>${STYLE}</head><body><main>${inner}</main></body></html>`;
}

function hidden(q) {
  return ["client_id", "redirect_uri", "state", "scope"].map((k) => `<input type="hidden" name="${k}" value="${esc(q[k] || "")}">`).join("");
}

function loginPage(nonce, q, error) {
  return shell("salOS authorization", `<h1>salOS</h1><p>SmartThings is asking to link your salOS TV. Enter the owner password and press Authorize.</p>
${error ? `<p class="err">${esc(error)}</p>` : ""}
<form method="post" action="/oauth/authorize"><input type="hidden" name="nonce" value="${esc(nonce)}">${hidden(q)}
<input type="password" name="password" placeholder="Owner password" autocomplete="current-password" required autofocus>
<button type="submit">Authorize</button></form>`);
}

function restartUrl(f) {
  const q = new URLSearchParams();
  for (const k of ["client_id", "redirect_uri", "state", "scope"]) if (f.get(k)) q.set(k, String(f.get(k)));
  q.set("response_type", "code");
  return `/oauth/authorize?${q.toString()}`;
}

function errorPage(title, detail, restart) {
  return shell(title, `<h1>${esc(title)}</h1><p>${esc(detail)}</p>${restart ? `<a class="btn" href="${esc(restart)}">Start again</a>` : ""}`);
}

function simplePage(title, detail) { return shell(title, `<h1>${esc(title)}</h1><p>${esc(detail)}</p>`); }

function pairPage(code, error) {
  return shell("Pair salOS TV", `<h1>Pair TV</h1><p>Enter the code shown in salOS Cloud settings on the TV, and the owner password.</p>
${error ? `<p class="err">${esc(error)}</p>` : ""}
<form method="post" action="/pair"><input name="code" value="${esc(code)}" placeholder="Code" autocapitalize="characters" required>
<input type="password" name="password" placeholder="Owner password" required><button type="submit">Pair</button></form>`);
}
