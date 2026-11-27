# Nuero on Google Play

This covers launch plan #1, #5 and #16: the store listing, the forms Google asks for, and what only you can do. The code changes for #2–#4, #6–#11, #14 and #15 are in the app already, and so is the token server.

Each GitHub build makes two files:
- `Nuero.apk`: your own phone, unchanged.
- `Nuero-play.aab`: upload this one to Play Console.

## Your steps, in order

1. **Today:** in Play Console → Settings → Developer account, check the account type and the date it was made. If it's a personal account from after November 2023, the 12-tester, 14-day closed test applies, and it must start on Day 1–2.
2. **App ID:** the Play build is `com.ramanar.nuero.play`. It can't change after the first upload. To use something else (for example `com.nuero.app`), tell me before uploading.
3. **Create the app:**
   - Play Console → Create app → name "Nuero", App, Free.
   - Fill the listing from "Store listing" below.
   - Add 2–8 phone screenshots and the 512×512 icon.
4. **Privacy policy:**
   - Put `privacy-policy.html` on a public web page. Free options: GitHub Pages from a separate public repo, Cloudflare Pages, or Google Sites.
   - First replace `SUPPORT_EMAIL` with the email you want users to write to.
   - Then paste the page's address into Play Console → App content → Privacy policy.
5. **Forms:** fill App content → Data safety, Health apps, Foreground service and Ads with the answers below.
6. **Closed test:**
   - Testing → Closed testing → create a track.
   - Add at least 12 testers' Gmail addresses.
   - Upload `Nuero-play.aab` from the latest GitHub release, and send the testers the opt-in link.
   - Keep it running for 14 days in a row.
7. **Token server:** deploy it with `server/README.md` (about 15 minutes), set the `NUERO_TOKEN_URL` variable in GitHub, and turn on billing with a budget alert. Until then, testers type their own key using the guide on the setup screen.
8. **Demo video** for the microphone declaration: about 30 seconds, recorded on the phone. Show tapping the orb, talking, Nuero answering, the "Nuero is listening" notification, and stopping it.
9. **Day 13–14:** apply for production (Testing → Closed testing → Promote, or Production → Create release).

## Store listing

**App name (max 30):** `Nuero - Tamil voice assistant`

**Short description (max 80):** `Talk in Tamil or English. Calls, messages, reminders and a healthy food coach.`

**Full description:**

> Nuero is a voice assistant that understands Tamil, English and a mix of both, and answers out loud.
>
> • Talk naturally: ask questions, get the weather, play songs on YouTube, open apps, set alarms and timers, change the volume or brightness, and switch on the torch.
> • People: "Call Amma", "Send a WhatsApp to Karthik saying I'm on the way", "Email my teacher". Nuero finds the contact, reads it back, and opens your app with everything ready. You tap Send or Call.
> • Memory and reminders: "Remember my locker code is in the blue book", "Remind me at 7 to call the bank". Nuero says your reminders out loud at the right time.
> • Nuero Health (optional): show your plate to the camera and get a health score in seconds, one tip to improve it, and tomorrow's menu. The menu mixes raw food, no-oil no-boil dishes and light home food. It also gives meal ideas from the web, a weekly summary and meal-time reminders.
> • "Hey Nuero" hands-free (optional), Personal mode (only your voice), and Bluetooth headsets.
>
> Your notes, reminders and meal history stay on your phone. Health scores are guidance, not medical advice.

**Category:** Productivity. **Tags:** voice assistant, Tamil.
**Contact email:** your support email. **Website:** the privacy policy page, or none.

## Data safety form

Answer **Yes**, the app collects data, and **all data is encrypted in transit**. Users can't ask for server-side deletion because nothing personal is stored on a server; the counters delete themselves.

| Data type | Collected | Shared | Optional? | Purpose | Processed ephemerally? |
|---|---|---|---|---|---|
| Audio → Voice or sound recordings | Yes | No (Google is a service provider) | Required | App functionality | Yes |
| Photos and videos → Photos | Yes | No | Optional (food scanner) | App functionality | Yes |
| Contacts | Yes (only the chosen contact) | No | Optional | App functionality | Yes |
| Health and fitness → Health info (meals) | No: meal history stays on the phone | No | — | — | — |
| App info and performance → Other (log) | Only if the user taps Send feedback | No | Optional | Analytics / support | No |
| Device or other IDs (random install ID) | Yes | No | Required with the token server | App functionality, fraud prevention | No (about 1 day) |

"Shared" means given to a third party for its own use. Sending data to a service provider that processes it for Nuero (Google Gemini, Cloudflare) counts as **collected**, not **shared**.

## Declarations

**Foreground service: microphone** (App content → Foreground service permissions)
- Task: "Live voice conversation with the assistant after the user taps the orb or says 'Hey Nuero'. Optional hands-free listening for the wake phrase, which the user switches on in Settings."
- User impact if deferred: the assistant couldn't hear the user and the conversation would stop.
- Video: step 8 above.

**Foreground service: media playback**
- "Speaking a reminder or meal-time greeting out loud at the time the user set."

**Health apps** (App content → Health apps)
- Tick **Nutrition and weight management** only.
- Not a medical device, and it gives no diagnosis. The disclaimer is in the app and in the privacy policy.

**Ads:** No ads.

**Target audience:** 18 and over (or 13 and over). Not designed for children.

**Accessibility API:** not used by the Play build. It isn't in that build's manifest; only your own build has it.

**SMS and call log permissions:** none in the Play build. SEND_SMS and CALL_PHONE are only in your build.

## #16: exact alarms

- The Play build asks for `SCHEDULE_EXACT_ALARM`, not `USE_EXACT_ALARM`.
- `SCHEDULE_EXACT_ALARM` needs no Play declaration. It's the permission meant for apps whose users set their own reminders.
- On Android 14 and later, new installs start with it denied. Nuero then falls back to a normal alarm, so reminders can arrive a few minutes late, and the user can allow "Alarms & reminders" in Settings.
- `USE_EXACT_ALARM` is only allowed for alarm-clock and calendar apps, so Nuero must not use it.

## Not done yet (needs you, or comes later)

- Crashlytics (#12) needs a Firebase project in your Google account. Until then, testers use "Send feedback", which sends the log.
- Testing on Samsung, Xiaomi and Vivo phones (#13): ask 3–4 of your testers with those phones to try everything on the test list.
- Later items #17–#21.
