// Tests for the token server: `node --test` in this folder. No network: Google is faked.
import { test } from "node:test";
import assert from "node:assert/strict";
import { handle, tokenRequest } from "./worker.js";

const ID = "123e4567-e89b-42d3-a456-426614174000";
const kv = () => {
  const store = new Map();
  return { get: async (k) => store.get(k) ?? null, put: async (k, v) => void store.set(k, v), store };
};
const env = (extra = {}) => ({ GEMINI_API_KEY: "test-key", LIMITS: kv(), ...extra });
const ask = (body, ip = "1.2.3.4") => new Request("https://nuero.example/token", {
  method: "POST", body: JSON.stringify(body), headers: { "CF-Connecting-IP": ip },
});
const google = (calls) => async (url, init) => {
  calls.push({ url, init });
  return new Response(JSON.stringify({ name: "auth_tokens/abc" }), { status: 200 });
};

test("a phone gets a locked single-use token, and the key stays on the server", async () => {
  const calls = [];
  const res = await handle(ask({ install: ID }), env(), google(calls));
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.token, "auth_tokens/abc");
  assert.ok(!JSON.stringify(body).includes("test-key"));
  assert.equal(calls[0].init.headers["x-goog-api-key"], "test-key");
  const sent = JSON.parse(calls[0].init.body);
  assert.equal(sent.uses, 1);
  assert.equal(sent.bidiGenerateContentSetup.model, "models/gemini-3.1-flash-live-preview");
  assert.equal(sent.bidiGenerateContentSetup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName, "Charon");
});

test("each phone has a daily limit", async () => {
  const e = env({ PER_INSTALL_DAILY: "2" });
  for (let i = 0; i < 2; i++) assert.equal((await handle(ask({ install: ID }), e, google([]))).status, 200);
  const res = await handle(ask({ install: ID }), e, google([]));
  assert.equal(res.status, 429);
  assert.equal((await res.json()).who, "install");
  // another phone is still fine
  assert.equal((await handle(ask({ install: ID.slice(0, -1) + "1" }), e, google([]))).status, 200);
});

test("new install ids from one network can't get round the limit", async () => {
  const e = env({ PER_IP_DAILY: "2" });
  const ids = ["a", "b", "c"].map((c) => ID.slice(0, -1) + c);
  assert.equal((await handle(ask({ install: ids[0] }), e, google([]))).status, 200);
  assert.equal((await handle(ask({ install: ids[1] }), e, google([]))).status, 200);
  assert.equal((await handle(ask({ install: ids[2] }), e, google([]))).status, 429);
});

test("everyone together has a daily limit too", async () => {
  const e = env({ ALL_DAILY: "1" });
  assert.equal((await handle(ask({ install: ID }, "1.1.1.1"), e, google([]))).status, 200);
  const res = await handle(ask({ install: ID.slice(0, -1) + "9" }, "2.2.2.2"), e, google([]));
  assert.equal(res.status, 429);
  assert.equal((await res.json()).who, "all");
});

test("bad requests are refused before Google is asked", async () => {
  const calls = [];
  assert.equal((await handle(ask({ install: "not-an-id" }), env(), google(calls))).status, 400);
  assert.equal((await handle(new Request("https://nuero.example/token"), env(), google(calls))).status, 405);
  assert.equal((await handle(new Request("https://nuero.example/other"), env(), google(calls))).status, 404);
  assert.equal((await handle(ask({ install: ID }), { LIMITS: kv() }, google(calls))).status, 500);
  assert.equal(calls.length, 0);
});

test("tokens must be used within a minute and last at most 30 minutes", () => {
  const now = new Date("2026-11-27T10:00:00Z");
  const t = tokenRequest(now);
  assert.equal(t.newSessionExpireTime, "2026-11-27T10:01:00.000Z");
  assert.equal(t.expireTime, "2026-11-27T10:30:00.000Z");
});
