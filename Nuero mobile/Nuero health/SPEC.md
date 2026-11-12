# Nuero Health: design spec

- **Date:** 2026-11-01
- **Status:** Approved by the owner (2026-11-12); being built
- **Owner:** Ramanar
- **Part of:** Nuero for Android (phone only; the laptop never gets this)

## 1. Goal
At the owner's meal times, Nuero asks **"Sir, what are you eating?"** and opens a scanning camera. The owner shows the food. Nuero recognises it and says out loud:
- how healthy the meal is, as a **percentage**
- **what to eat tomorrow**, as an "order": a short menu for each meal

If the owner eats at another time, or skipped the reminder, he can just say **"see my food"** (or similar) and the scanner opens.

## 2. Rules
- **Phone only.** The laptop's Nuero and the shared brain file don't change, except for the phone's own action list.
- **Owner only.** The voice rules from Step 3 apply. Another voice is asked for the passkey before scanning, and their meal is never logged as the owner's.
- **Same Nuero:** Charon's voice, "sir", short spoken answers, Tamil or English (whichever the owner speaks).
- **One reminder per meal**, no nagging. If he doesn't answer, it's quietly marked "not scanned".
- **Not medical advice.** Health scores and plans are guidance. Nuero says so once, during setup.

## 3. Setup: "When do you eat?"
Shown once after voice setup, and changeable later from **Settings → Meal times**.
- **Meal times:** Breakfast, Lunch and Dinner, each with a time picker and an on/off switch (defaults 8:00 AM, 1:00 PM, 8:30 PM). The owner can add a snack time. Every day.
- **About you** (optional, for better plans):
  - food type: vegetarian / eggetarian / non-vegetarian
  - allergies or foods to avoid
  - goal: stay healthy / lose weight / gain weight / control sugar
- Saved only on the phone.

## 4. At meal time
1. An exact Android alarm fires at the meal time, even when the phone is asleep.
2. Nuero's screen opens (it already has "Display over other apps") and the drop appears.
3. Nuero says, in Charon's voice: **"Sir, it's lunch time. What are you eating? Show me your food."**
4. The **scan camera** opens (section 6).
5. A notification is shown too ("Lunch time: show Nuero your food"). Tapping it opens the scanner.
6. **If the owner doesn't scan within 45 minutes**, the meal is marked "not scanned" with no second reminder. He can still say "see my food" any time that day.
7. **If a conversation is already going on**, the reminder waits until it ends (same rule as the laptop's reminders).

## 5. Asking for it by voice
- New phone action **`scan_food`**. Gemini calls it for things like:
  - "see my food", "scan my food", "check my food", "is this healthy?"
  - "Nuero, look at what I'm eating"
  - Tamil: "en saapadu paaru", "idhu healthy-aa?"
- New action **`food_plan`**: "what should I eat tomorrow?", "what's my plan for dinner?". Nuero reads the saved plan.
- New action **`food_summary`**: "how healthy did I eat this week?". Nuero says the average and the best and worst meals.

## 6. The scan camera
- **Full-screen camera** (CameraX, back camera) with a glowing **scanning line** moving over the picture and a frame in the middle: "Show me your food, sir".
- **While scanning**, Nuero sends **one picture per second** (small JPEG, about 640 px) to the open Gemini Live conversation, so Gemini sees the plate as the owner moves the phone. Nuero can talk during it: "Bring it a bit closer, sir."
- **When Gemini is sure** (or after 8 seconds), it calls **`report_meal`** with:
  - `foods`: list of items with portion guesses, e.g. "2 idli", "sambar (1 bowl)", "coconut chutney"
  - `health_percent`: 0–100
  - `good`: what's healthy about it (short)
  - `improve`: what to change (short)
  - `calories`: rough estimate
  - `tomorrow`: the menu for tomorrow, as `{meal: [items]}`
- **The camera closes** and a **result card** appears:
  - the foods
  - a ring showing the health %, green above 70, amber 40–70, red below 40
  - one line on what's good and one on what to change
  - **Tomorrow's order** as a list: Breakfast / Lunch / Dinner
  - buttons: **Done** · **Scan again** · **That's wrong** (lets the owner say what it really was, and Gemini re-scores)
- **Nuero says it out loud**, short, for example: *"Sir, idli and sambar, 78 percent healthy. Good protein from the sambar; add some vegetables. Tomorrow: ragi dosa for breakfast, brown rice with dal and salad for lunch, chapati with paneer for dinner."*
- **No food in view**, or a blurry picture: "I can't see the food clearly, sir. Hold it a little closer."

## 7. How the health percentage is decided
Gemini scores with a fixed rubric given in its instructions, so scores are steady from day to day:
- vegetables / fruit / fibre: more is better
- protein (dal, eggs, paneer, fish, chicken, sprouts): more is better
- whole grains (millets, brown rice, chapati) score better than refined ones (maida, white rice in large amounts)
- deep-fried food, sugar, sweets, bakery items and sugary drinks: less is better
- portion size compared with a normal plate
- the owner's goal and food type (section 3), for example rice and sweets count harder for "control sugar"

Indian and Tamil meals are named properly: idli, dosa, pongal, sambar, rasam, kootu, poriyal, biryani, parotta.

## 8. Tomorrow's "order"
- Based on today's meals, the last 7 days, the owner's food type, allergies and goal, and what is easy to get at home in Tamil Nadu.
- One short list per meal, with simple portions ("2 ragi dosa + 1 cup sambar").
- It **fills gaps:** if today had no vegetables, tomorrow has more; if it was fried, tomorrow is lighter.
- **Saved.** At the next day's meal reminder Nuero adds: *"Sir, the plan for lunch was brown rice with dal and salad."*
- A new scan updates tomorrow's plan, so the latest meal counts.

## 9. Data and privacy
- **Kept only on the phone**, in Nuero's own storage (folder `nuero_health/`):
  - meal log: date, meal, foods, health %, calories, plan
  - settings: meal times, food type, allergies, goal
- **Pictures:** sent to Google Gemini only while scanning, to recognise the food. They are **not saved** on the phone (an option "keep meal photos" can be added later).
- Meal logs are kept for **90 days**, then removed. The 4-day memory clear does **not** touch health logs.
- "Share log" never includes meal photos.

## 10. Permissions
- **Camera:** asked the first time the scanner opens, with one sentence explaining why.
- **Alarms and reminders** (exact alarms): for meal times. Android 11 needs nothing extra; newer Android asks once.
- **Notifications:** already used.
- **Display over other apps:** already allowed, used to open the scanner at meal time.

## 11. What changes in the app
| Part | Change |
|---|---|
| `health/MealTimes` | Saves meal times and schedules the next exact alarm; reschedules after a phone restart or time change |
| `health/MealLog` | Saves meals, plans and settings; computes 7-day averages; removes logs older than 90 days |
| `health/ScanScreen` | Camera preview, scanning line, 1 frame/s to Live, result card |
| `live/LiveProtocol` | Sends a picture frame (`realtimeInput.video`, image/jpeg) |
| `actions/Tools` | New actions: `scan_food`, `report_meal`, `food_plan`, `food_summary`, plus the scoring rubric in the phone's instructions |
| Setup | New "When do you eat?" screen after voice setup |
| Settings | "Meal times" and "About you" |

## 12. Testing
- **Unit tests** (run by GitHub before every `.apk`):
  - next meal time, and the 45-minute "not scanned" window
  - rescheduling after a restart or a time change
  - `report_meal` parsing: health % kept to 0–100, missing fields handled
  - meal log saving, 7-day average, 90-day clean-up
  - the voice rules: another voice can't scan, and its meal isn't logged
  - phrases like "see my food" reaching `scan_food`, checked against the real Live API from the laptop
- **Real checks before release:** about 10 real Indian meals photographed (idli, dosa, biryani, parotta, fruit, a sweet). Check that the foods are named right and the scores order sensibly (fruit and dal higher than parotta and sweets).
- **On the phone:** a meal reminder set 2 minutes ahead fires with the screen off, opens the scanner, speaks the result and saves it.

## 13. Known limits
- It needs internet. Gemini sees the pictures.
- Portions and calories are estimates, and a mixed plate or poor light makes them rougher.
- The health % is guidance, not a medical measurement. People with medical conditions should follow their doctor.
- Some phone brands (Realme included) can delay alarms unless Nuero's battery setting is "No restrictions". Setup reminds about this.

## 14. Where it fits in the plan
After **Step 4 (memory and reminders)**, because it reuses the exact-alarm reminder clock, and before **Step 5 (hands-free "Hey Nuero")**. Suggested name: **Step 4b: Nuero Health**.
