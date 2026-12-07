// Small helpers shared by the Worker. No dependencies.

export const enc = new TextEncoder();

export function json(body, status = 200, extra = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", ...extra },
  });
}

export function html(body, status = 200) {
  return new Response(body, {
    status,
    headers: {
      "content-type": "text/html; charset=utf-8",
      "cache-control": "no-store",
      "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; form-action 'self' https://c2c-us.smartthings.com https://c2c-eu.smartthings.com https://c2c-ap.smartthings.com; frame-ancestors 'none'; base-uri 'none'",
      "x-frame-options": "DENY",
      "referrer-policy": "no-referrer",
    },
  });
}

export function esc(s) {
  return String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

export function b64url(bytes) {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function randomToken(bytes = 32) {
  return b64url(crypto.getRandomValues(new Uint8Array(bytes)));
}

const PAIR_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
export function randomPairCode(len = 8) {
  const r = crypto.getRandomValues(new Uint8Array(len));
  let s = "";
  for (const b of r) s += PAIR_ALPHABET[b % PAIR_ALPHABET.length];
  return s;
}

export async function sha256hex(text) {
  const d = await crypto.subtle.digest("SHA-256", enc.encode(text));
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** Hash a secret value with the server pepper so database rows never hold usable tokens. */
export async function hashSecret(env, value) {
  return sha256hex(`${env.TV_SECRET || ""}|${value}`);
}

/** Constant-time string comparison (compares SHA-256 digests so lengths do not leak). */
export async function safeEqual(a, b) {
  const [x, y] = await Promise.all([sha256hex(String(a ?? "")), sha256hex(String(b ?? ""))]);
  let diff = 0;
  for (let i = 0; i < x.length; i++) diff |= x.charCodeAt(i) ^ y.charCodeAt(i);
  return diff === 0 && typeof a === "string" && typeof b === "string";
}

export function bearer(request) {
  const h = request.headers.get("authorization") || "";
  const m = /^Bearer\s+(\S+)$/i.exec(h);
  return m ? m[1] : null;
}

export function clientIp(request) {
  return request.headers.get("cf-connecting-ip") || "unknown";
}

const SECRET_KEYS = /pass|secret|token|code|authorization|nonce|cookie|key/i;
/** Structured log line. Any field whose name looks sensitive is replaced; values are never printed. */
export function log(event, fields = {}) {
  const safe = {};
  for (const [k, v] of Object.entries(fields)) {
    if (SECRET_KEYS.test(k)) safe[k] = v == null ? null : "[redacted]";
    else if (typeof v === "string") safe[k] = v.slice(0, 120);
    else safe[k] = v;
  }
  console.log(JSON.stringify({ event, at: new Date().toISOString(), ...safe }));
}

export function uuid() {
  return crypto.randomUUID();
}
