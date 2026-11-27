# Nuero's token server

Launch plan #6 and #7. The Play build never has a Gemini key inside it. Instead, each phone asks this small server for a **short-lived, single-use token**:
- A token must be used within 1 minute.
- A conversation can last at most 30 minutes.
- The token is locked to Nuero's model and Charon's voice.

The key stays here as a Cloudflare secret.

The whole path (server code, Google, then a Live conversation) was tested from the laptop on 27 Nov 2026 against the real API.

## Limits

| Limit | Default | Why |
|---|---|---|
| Per phone (install id) | 40 conversations a day | One user can't run up the bill |
| Per network address | 80 a day | Making new install ids doesn't get round it |
| Everyone together | 3000 a day | A ceiling on the whole bill |

You can change these in `wrangler.toml` without touching the code. When a limit is reached, the phone hears: "You've reached today's limit for Nuero. It starts again tomorrow."

## Deploy (owner, about 15 minutes)

You need a free Cloudflare account (cloudflare.com) and Node.js, which is already on the laptop.

```
cd "Nuero mobile/server"
npx wrangler login                         # opens the browser once
npx wrangler kv namespace create LIMITS    # paste the printed id into wrangler.toml
npx wrangler secret put GEMINI_API_KEY     # paste the key when it asks; it is never shown or saved in a file
npx wrangler deploy                        # prints the address, e.g. https://nuero-token.<you>.workers.dev
```

Then give the address to the Play build. In GitHub, go to the repo → Settings → Secrets and variables → Actions → **Variables** → New variable:
- Name: `NUERO_TOKEN_URL`
- Value: the address printed by `wrangler deploy`

The next build's `Nuero-play.aab` uses the server. Until then, Play users type their own key, with the step-by-step guide on the setup screen (the plan's fallback).

## Billing (do this before testers start)

1. Use a Gemini key from a Google Cloud project with **billing on**. On the paid tier Google doesn't use the conversations to improve its products, which the privacy policy relies on.
2. In Google Cloud → Billing → Budgets & alerts, set a monthly budget (for example ₹2,000) with alerts at 50%, 90% and 100%.
3. Check the current Gemini Live prices on Google's pricing page.

## Free plan limits to watch

Cloudflare's free plan allows about 1,000 KV writes a day. Each conversation writes 3 counters, so the free plan covers about **330 conversations a day**. For 100 active users that may not be enough. Workers Paid ($5 a month) raises it a lot.

## Tests

`node --test` in this folder. These run on every GitHub build too, with no network and with Google faked.

## Later

Play Integrity, so only the real Nuero app can ask for tokens. Until then, the limits above are the protection.
