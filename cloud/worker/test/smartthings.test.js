import { test, after } from "node:test";
import assert from "node:assert/strict";
import { start, getTokens, pairTv, connectTv, wait, SECRETS } from "./helpers.js";

const mf = await start();
after(() => mf.dispose());

const stCall = (body) => mf.dispatchFetch("https://w.test/smartthings", { method: "POST", body: JSON.stringify(body) });
const hdr = (t, id) => ({ schema: "st-schema", version: "1.0", interactionType: t, requestId: id });

const { json: tok } = await getTokens(mf);
const auth = { tokenType: "Bearer", token: tok.access_token };

test("discovery returns a Television with the registered profile id", async () => {
  const r = await stCall({ headers: hdr("discoveryRequest", "d1"), authentication: auth });
  const j = await r.json();
  assert.equal(j.headers.interactionType, "discoveryResponse");
  assert.equal(j.headers.requestId, "d1");
  const d = j.devices[0];
  assert.equal(d.externalDeviceId, "salos-tv");
  assert.equal(d.deviceHandlerType, "9b5b5759-d68e-4b2a-a3ba-173690a579a6");
  assert.deepEqual(d.deviceContext.categories, ["Television"]);
  assert.equal(d.manufacturerInfo.modelName, "TIGRIS-TV-01");
  assert.equal(j.requestGrantCallbackAccess, true);
});

test("bad and missing tokens give a global error, not data", async () => {
  const j = await (await stCall({ headers: hdr("discoveryRequest", "d2"), authentication: { tokenType: "Bearer", token: "nope" } })).json();
  assert.equal(j.globalError.errorEnum, "INVALID-TOKEN");
});

test("offline TV: state refresh reports healthCheck offline only; command fails with DEVICE-OFFLINE", async () => {
  const s = await (await stCall({ headers: hdr("stateRefreshRequest", "s1"), authentication: auth, devices: [{ externalDeviceId: "salos-tv" }] })).json();
  assert.deepEqual(s.deviceState[0].states, [{ component: "main", capability: "st.healthCheck", attribute: "healthStatus", value: "offline" }]);
  const c = await (await stCall({ headers: hdr("commandRequest", "c-off"), authentication: auth, devices: [{ externalDeviceId: "salos-tv", commands: [{ component: "main", capability: "st.switch", command: "on", arguments: [] }] }] })).json();
  assert.equal(c.deviceState[0].deviceError[0].errorEnum, "DEVICE-OFFLINE");
});

let deviceToken;
test("TV pairing: approve with owner password, token delivered once, wrong password refused", async () => {
  const s = await (await mf.dispatchFetch("https://w.test/tv/pair/start", { method: "POST", body: "{}" })).json();
  const bad = await mf.dispatchFetch("https://w.test/pair", { method: "POST", body: new URLSearchParams({ code: s.code, password: "x" }) });
  assert.equal(bad.status, 401);
  const pending = await (await mf.dispatchFetch("https://w.test/tv/pair/status", { method: "POST", body: JSON.stringify({ code: s.code, pairSecret: s.pairSecret }) })).json();
  assert.equal(pending.status, "pending");
  const ok = await mf.dispatchFetch("https://w.test/pair", { method: "POST", body: new URLSearchParams({ code: s.code, password: SECRETS.OWNER_PASSWORD }) });
  assert.equal(ok.status, 200);
  const wrongSecret = await mf.dispatchFetch("https://w.test/tv/pair/status", { method: "POST", body: JSON.stringify({ code: s.code, pairSecret: "bad" }) });
  assert.equal(wrongSecret.status, 404);
  const got = await (await mf.dispatchFetch("https://w.test/tv/pair/status", { method: "POST", body: JSON.stringify({ code: s.code, pairSecret: s.pairSecret }) })).json();
  assert.equal(got.status, "approved");
  assert.ok(got.deviceToken.length > 30);
  deviceToken = got.deviceToken;
  const again = await (await mf.dispatchFetch("https://w.test/tv/pair/status", { method: "POST", body: JSON.stringify({ code: s.code, pairSecret: s.pairSecret }) })).json();
  assert.equal(again.status, "already_delivered");
});

test("websocket needs a valid device token", async () => {
  const r = await mf.dispatchFetch("https://w.test/tv/connect", { headers: { upgrade: "websocket", authorization: "Bearer wrong" } });
  assert.equal(r.status, 401);
  const r2 = await mf.dispatchFetch("https://w.test/tv/connect", { headers: { upgrade: "websocket" } });
  assert.equal(r2.status, 401);
});

const cmds = [];
let tv;
test("connected TV: states sync, commands run on the TV and real results come back", async () => {
  tv = await connectTv(mf, deviceToken, (m, ws) => {
    cmds.push(m);
    if (m.capability === "audioVolume" && m.command === "setVolume") {
      ws.send(JSON.stringify({ t: "result", id: m.id, ok: true, states: [{ capability: "audioVolume", attribute: "volume", value: m.args[0] }] }));
    } else if (m.capability === "keypadInput") {
      ws.send(JSON.stringify({ t: "result", id: m.id, ok: false, error: "unsupported", detail: "needs system permission" }));
    } else {
      ws.send(JSON.stringify({ t: "result", id: m.id, ok: true }));
    }
  });
  assert.equal(tv.res.status, 101);
  tv.ws.send(JSON.stringify({ t: "hello", appVersion: "2.3.0", supported: ["switch.on", "audioVolume.setVolume", "audioMute.mute", "keypadInput.sendKey"],
    states: [{ capability: "switch", attribute: "switch", value: "on" }, { capability: "audioVolume", attribute: "volume", value: 20 }] }));
  await wait(200);
  const s = await (await stCall({ headers: hdr("stateRefreshRequest", "s2"), authentication: auth, devices: [{ externalDeviceId: "salos-tv" }] })).json();
  const st = s.deviceState[0].states;
  assert.equal(st[0].value, "online");
  assert.ok(st.find((x) => x.capability === "st.audioVolume" && x.attribute === "volume" && x.value === 20));
  assert.ok(st.find((x) => x.capability === "st.switch" && x.value === "on"));

  const c = await (await stCall({ headers: hdr("commandRequest", "c1"), authentication: auth, devices: [{ externalDeviceId: "salos-tv", commands: [{ component: "main", capability: "st.audioVolume", command: "setVolume", arguments: [35] }] }] })).json();
  assert.equal(c.headers.interactionType, "commandResponse");
  assert.equal(c.deviceState[0].deviceError, undefined);
  assert.ok(c.deviceState[0].states.find((x) => x.capability === "st.audioVolume" && x.value === 35));
  assert.equal(cmds.length, 1);
  assert.deepEqual(cmds[0].args, [35]);
});

test("same requestId is answered from cache and not executed twice", async () => {
  const before = cmds.length;
  const body = { headers: hdr("commandRequest", "c1"), authentication: auth, devices: [{ externalDeviceId: "salos-tv", commands: [{ component: "main", capability: "st.audioVolume", command: "setVolume", arguments: [35] }] }] };
  const r = await (await stCall(body)).json();
  assert.equal(r.headers.requestId, "c1");
  assert.equal(cmds.length, before);
});

test("TV refusal is returned as an error, never a fake success", async () => {
  const c = await (await stCall({ headers: hdr("commandRequest", "c2"), authentication: auth, devices: [{ externalDeviceId: "salos-tv", commands: [{ component: "main", capability: "st.keypadInput", command: "sendKey", arguments: ["UP"] }] }] })).json();
  assert.equal(c.deviceState[0].deviceError[0].errorEnum, "CAPABILITY-NOT-SUPPORTED");
});

test("validation: out of range, unknown command, unsupported by TV", async () => {
  const run = async (id, capability, command, args) => (await (await stCall({ headers: hdr("commandRequest", id), authentication: auth, devices: [{ externalDeviceId: "salos-tv", commands: [{ component: "main", capability, command, arguments: args }] }] })).json()).deviceState[0].deviceError?.[0].errorEnum;
  assert.equal(await run("v1", "st.audioVolume", "setVolume", [500]), "RESOURCE-CONSTRAINT-VIOLATION");
  assert.equal(await run("v2", "st.switch", "explode", []), "CAPABILITY-NOT-SUPPORTED");
  assert.equal(await run("v3", "st.tvChannel", "channelUp", []), "CAPABILITY-NOT-SUPPORTED"); // TV did not list it
  assert.equal(await run("v4", "st.keypadInput", "sendKey", ["FORMAT_DISK"]), "RESOURCE-CONSTRAINT-VIOLATION");
});

test("TV that never answers produces DEVICE-UNAVAILABLE after the timeout", { timeout: 20000 }, async () => {
  const silent = [];
  tv.ws.close();
  await wait(200);
  const t2 = await connectTv(mf, deviceToken, (m) => silent.push(m)); // never replies
  t2.ws.send(JSON.stringify({ t: "hello", appVersion: "2.3.0", supported: ["switch.on"], states: [] }));
  await wait(200);
  const c = await (await stCall({ headers: hdr("commandRequest", "c-slow"), authentication: auth, devices: [{ externalDeviceId: "salos-tv", commands: [{ component: "main", capability: "st.switch", command: "on", arguments: [] }] }] })).json();
  assert.equal(c.deviceState[0].deviceError[0].errorEnum, "DEVICE-UNAVAILABLE");
  assert.equal(silent.length, 1);
  tv = t2;
});

test("disconnect then reconnect: offline while closed, online again after reconnect", async () => {
  tv.ws.close();
  await wait(300);
  const off = await (await stCall({ headers: hdr("stateRefreshRequest", "s3"), authentication: auth, devices: [{ externalDeviceId: "salos-tv" }] })).json();
  assert.equal(off.deviceState[0].states[0].value, "offline");
  assert.equal(off.deviceState[0].states.length, 1);
  const t3 = await connectTv(mf, deviceToken, () => {});
  t3.ws.send(JSON.stringify({ t: "hello", appVersion: "2.3.0", supported: [], states: [] }));
  await wait(300);
  const on = await (await stCall({ headers: hdr("stateRefreshRequest", "s4"), authentication: auth, devices: [{ externalDeviceId: "salos-tv" }] })).json();
  assert.equal(on.deviceState[0].states[0].value, "online");
  t3.ws.close();
});

test("tv/status needs the owner password; /health is public", async () => {
  assert.equal((await mf.dispatchFetch("https://w.test/tv/status")).status, 401);
  const ok = await mf.dispatchFetch("https://w.test/tv/status", { headers: { authorization: `Bearer ${SECRETS.OWNER_PASSWORD}` } });
  assert.equal(ok.status, 200);
  assert.equal((await mf.dispatchFetch("https://w.test/health")).status, 200);
  assert.equal((await mf.dispatchFetch("https://w.test/connection/health")).status, 200);
});

test("interactionResult is accepted and integrationDeleted revokes tokens", async () => {
  const ir = await stCall({ headers: hdr("interactionResult", "i1"), originatingInteractionType: "discoveryResponse", deviceState: [] });
  assert.equal(ir.status, 204);
  const del = await stCall({ headers: hdr("integrationDeleted", "x1"), authentication: auth });
  assert.equal(del.status, 204);
  const j = await (await stCall({ headers: hdr("discoveryRequest", "d9"), authentication: auth })).json();
  assert.equal(j.globalError.errorEnum, "INVALID-TOKEN");
});
