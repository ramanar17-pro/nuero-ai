// Nuero's token server (launch plan #6 and #7), a free Cloudflare Worker.
//
// The Gemini key lives only here, as a Cloudflare secret (GEMINI_API_KEY), never in the app.
// Each phone asks POST /token and gets a short-lived, single-use Gemini Live token that is locked to
// Nuero's model and voice. Checked against the real API from the laptop on 27 Nov 2026.
//
// Limits (KV counters per day, UTC): per install, per network address, and for everyone together, so
// one user can't run up the bill. Set the billing alert in Google Cloud as well (see README.md).

const MODEL = "models/gemini-3.1-flash-live-preview";
const VOICE = "Charon";
const TOKEN_URL = "https://generativelanguage.googleapis.com/v1alpha/auth_tokens";
const INSTALL_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

const json = (status, body) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

const limit = (env, name, fallback) => {
  const n = parseInt(env[name] ?? "", 10);
  return Number.isFinite(n) && n > 0 ? n : fallback;
};

/** Adds one to each counter, unless one is already at its limit; returns the full one's name or null. */
export async function count(kv, counters) {
  const now = await Promise.all(counters.map(([key]) => kv.get(key).then((v) => parseInt(v ?? "0", 10))));
  const full = counters.findIndex(([, max], i) => now[i] >= max);
  if (full >= 0) return counters[full][2];
  // A day and a bit, so yesterday's counters clean themselves up.
  await Promise.all(counters.map(([key], i) => kv.put(key, String(now[i] + 1), { expirationTtl: 90000 })));
  return null;
}

/** The body Google needs for one locked, single-use Live token. */
export function tokenRequest(now = new Date()) {
  const later = (minutes) => new Date(now.getTime() + minutes * 60000).toISOString();
  return {
    uses: 1,
    expireTime: later(30),           // a conversation can last up to 30 minutes
    newSessionExpireTime: later(1),  // and must start within a minute
    bidiGenerateContentSetup: {
      model: MODEL,
      generationConfig: {
        responseModalities: ["AUDIO"],
        speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName: VOICE } } },
      },
    },
    // Only these are locked; Nuero's instructions and actions still come from the app.
    fieldMask: "model,generationConfig.responseModalities,generationConfig.speechConfig",
  };
}

export async function handle(request, env, fetcher = fetch, now = new Date()) {
  const url = new URL(request.url);
  if (url.pathname !== "/token") return json(404, { error: "not found" });
  if (request.method !== "POST") return json(405, { error: "use POST" });
  if (!env.GEMINI_API_KEY) return json(500, { error: "server not set up" });

  let install = "";
  try {
    install = String((await request.json()).install ?? "").toLowerCase();
  } catch {
    return json(400, { error: "bad request" });
  }
  if (!INSTALL_ID.test(install)) return json(400, { error: "bad install id" });

  const day = now.toISOString().slice(0, 10);
  const ip = request.headers.get("CF-Connecting-IP") ?? "unknown";
  const full = await count(env.LIMITS, [
    [`${day}:install:${install}`, limit(env, "PER_INSTALL_DAILY", 40), "install"],
    [`${day}:ip:${ip}`, limit(env, "PER_IP_DAILY", 80), "ip"],
    [`${day}:all`, limit(env, "ALL_DAILY", 3000), "all"],
  ]);
  if (full) {
    return json(429, {
      error: "daily limit",
      who: full,
      say: full === "all"
        ? "Nuero is very busy today. Please try again tomorrow."
        : "You've reached today's limit for Nuero. It starts again tomorrow.",
    });
  }

  const reply = await fetcher(TOKEN_URL, {
    method: "POST",
    headers: { "Content-Type": "application/json", "x-goog-api-key": env.GEMINI_API_KEY },
    body: JSON.stringify(tokenRequest(now)),
  });
  if (!reply.ok) return json(502, { error: "gemini refused", status: reply.status });
  const token = (await reply.json()).name;
  if (!token) return json(502, { error: "no token" });
  return json(200, { token, model: MODEL });
}

export default { fetch: (request, env) => handle(request, env) };
