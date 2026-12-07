// SmartThings Schema (cloud-to-cloud) message building and command validation.
// Format follows https://developer.smartthings.com/docs/devices/cloud-connected/interaction-types

export const ST_HEADERS = { schema: "st-schema", version: "1.0" };

export const ERR = {
  BAD_REQUEST: "BAD-REQUEST",
  INVALID_TOKEN: "INVALID-TOKEN",
  TOKEN_EXPIRED: "TOKEN-EXPIRED",
  INVALID_INTERACTION: "INVALID-INTERACTION-TYPE",
  INTEGRATION_OFFLINE: "INTEGRATION-OFFLINE",
  DEVICE_OFFLINE: "DEVICE-OFFLINE",
  DEVICE_UNAVAILABLE: "DEVICE-UNAVAILABLE",
  NOT_SUPPORTED: "CAPABILITY-NOT-SUPPORTED",
  CONSTRAINT: "RESOURCE-CONSTRAINT-VIOLATION",
  DEVICE_DELETED: "DEVICE-DELETED",
};

export function respHeaders(interactionType, requestId) {
  return { ...ST_HEADERS, interactionType, requestId };
}

export function globalError(interactionType, requestId, errorEnum, detail) {
  return { headers: respHeaders(interactionType, requestId), globalError: { errorEnum, detail } };
}

/** Discovery: one Television device that uses the registered custom Device Profile. */
export function discoveryDevice(env, appVersion = "1.0") {
  return {
    externalDeviceId: env.DEVICE_ID || "salos-tv",
    deviceCookie: {},
    friendlyName: "salOS TV",
    manufacturerInfo: {
      manufacturerName: "salOS",
      modelName: "TIGRIS-TV-01",
      hwVersion: "IMPEX MT5862",
      swVersion: String(appVersion).slice(0, 40),
    },
    deviceContext: { roomName: "Living Room", groups: [], categories: ["Television"] },
    // With a custom device profile this must be the profile ID, not a handler type name.
    deviceHandlerType: env.DEVICE_PROFILE_ID,
    deviceUniqueId: env.DEVICE_ID || "salos-tv",
  };
}

export function discoveryResponse(env, requestId, appVersion, requestGrant = false) {
  const body = {
    headers: respHeaders("discoveryResponse", requestId),
    devices: [discoveryDevice(env, appVersion)],
  };
  if (requestGrant) body.requestGrantCallbackAccess = true;
  return body;
}

const stCap = (c) => (c.startsWith("st.") ? c : `st.${c}`);

/** The TV reports plain {capability, attribute, value}; SmartThings wants the "st." prefix and component. */
export function toStStates(tvStates, online) {
  const out = [
    { component: "main", capability: "st.healthCheck", attribute: "healthStatus", value: online ? "online" : "offline" },
  ];
  if (!online) return out; // an offline device sends at least st.healthCheck, nothing invented
  for (const s of tvStates || []) {
    if (!s || typeof s.capability !== "string" || typeof s.attribute !== "string") continue;
    if (s.capability === "healthCheck") continue;
    const st = { component: "main", capability: stCap(s.capability), attribute: s.attribute, value: s.value };
    if (s.unit) st.unit = s.unit;
    out.push(st);
  }
  return out;
}

// ---- command allowlist -------------------------------------------------------------
const KEYS = new Set([
  "UP", "DOWN", "LEFT", "RIGHT", "SELECT", "BACK", "EXIT", "MENU", "SETTINGS", "HOME", "NUMBER0", "NUMBER1",
  "NUMBER2", "NUMBER3", "NUMBER4", "NUMBER5", "NUMBER6", "NUMBER7", "NUMBER8", "NUMBER9",
]);

const str = (max) => (v) => typeof v === "string" && v.length > 0 && v.length <= max;
const oneOf = (...xs) => (v) => xs.includes(v);
const int = (lo, hi) => (v) => Number.isInteger(v) && v >= lo && v <= hi;
const none = (a) => Array.isArray(a) && a.length === 0;

/** capability -> command -> argument validator (array of args). */
const COMMANDS = {
  switch: { on: none, off: none },
  audioVolume: { setVolume: (a) => a.length === 1 && int(0, 100)(a[0]), volumeUp: none, volumeDown: none },
  audioMute: { setMute: (a) => a.length === 1 && oneOf("muted", "unmuted")(a[0]), mute: none, unmute: none },
  mediaInputSource: { setInputSource: (a) => a.length === 1 && str(64)(a[0]) },
  mediaPlayback: { play: none, pause: none, stop: none, fastForward: none, rewind: none },
  tvChannel: {
    channelUp: none, channelDown: none,
    setTvChannel: (a) => a.length === 1 && str(16)(String(a[0])),
    setTvChannelName: (a) => a.length === 1 && str(64)(a[0]),
  },
  mediaTrackControl: { nextTrack: none, previousTrack: none },
  keypadInput: { sendKey: (a) => a.length === 1 && KEYS.has(a[0]) },
  notification: { deviceNotification: (a) => a.length === 1 && str(200)(a[0]) },
  audioNotification: {
    playTrack: (a) => a.length >= 1 && str(500)(a[0]) && /^https:\/\//.test(a[0]),
    playTrackAndResume: (a) => a.length >= 1 && str(500)(a[0]) && /^https:\/\//.test(a[0]),
    playTrackAndRestore: (a) => a.length >= 1 && str(500)(a[0]) && /^https:\/\//.test(a[0]),
  },
  mediaPlaybackRepeat: { setPlaybackRepeatMode: (a) => a.length === 1 && oneOf("off", "one", "all")(a[0]) },
  mediaPlaybackShuffle: { setPlaybackShuffle: (a) => a.length === 1 && oneOf("enabled", "disabled")(a[0]) },
};

/**
 * Validate one SmartThings command. Returns {ok:true, capability, command, args} with the "st."
 * prefix removed, or {ok:false, errorEnum, detail}.
 */
export function validateCommand(c) {
  if (!c || typeof c !== "object") return { ok: false, errorEnum: ERR.BAD_REQUEST, detail: "command is not an object" };
  if (c.component && c.component !== "main") return { ok: false, errorEnum: ERR.NOT_SUPPORTED, detail: "only the main component exists" };
  const cap = String(c.capability || "").replace(/^st\./, "");
  const cmd = String(c.command || "");
  const table = COMMANDS[cap];
  if (!table || !Object.prototype.hasOwnProperty.call(table, cmd)) {
    return { ok: false, errorEnum: ERR.NOT_SUPPORTED, detail: `${cap}.${cmd} is not supported` };
  }
  const args = Array.isArray(c.arguments) ? c.arguments : [];
  if (!table[cmd](args)) return { ok: false, errorEnum: ERR.CONSTRAINT, detail: `bad arguments for ${cap}.${cmd}` };
  return { ok: true, capability: cap, command: cmd, args };
}

export const KNOWN_CAPABILITIES = Object.keys(COMMANDS);
