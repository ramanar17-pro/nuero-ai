# Nuero Health: build plan

- **Spec:** [SPEC.md](SPEC.md)
- **Date:** 2026-11-01
- **Where it fits:** Step 4b of the phone plan ([../PLAN.md](../PLAN.md)), after Step 4 (memory and reminders) and before Step 5 (hands-free "Hey Nuero").
- **Needs first:**
  - Step 3 (voice lock and passkey) working on the phone, because only the owner's meals are logged.
  - Step 4's exact-alarm reminder clock.
- **How we work:** the same as the main plan. Tests before code, GitHub builds the `.apk`, and the owner tries each part on the phone before it counts as done.

---

## Part 1: Meal times and the alarm

**Goal:** the phone knows when the owner eats and wakes Nuero at those times.

### Tasks
1. **`health/MealTimes.kt` (plain logic, tested):**
   - Meal list: breakfast 8:00, lunch 13:00, dinner 20:30, an optional snack, each with on/off.
   - `nextMeal(now)`: the next meal that's on, rolling over to tomorrow.
   - `isScanWindowOpen(meal, now)`: true for 45 minutes after the meal time.
   - Tests: next meal across midnight, meals switched off, the 45-minute window, a time-zone or clock change.
2. **Saving:** meal times and "About you" (food type, allergies, goal) go in the app's encrypted settings.
3. **Exact alarm** (Android `AlarmManager.setExactAndAllowWhileIdle`):
   - When it fires, schedule the next meal.
   - Re-schedule after the phone restarts (`BOOT_COMPLETED`), and after a time or time-zone change.
   - Manifest: `SCHEDULE_EXACT_ALARM` (newer Android), `RECEIVE_BOOT_COMPLETED`.
4. **Setup screen "When do you eat?":**
   - After voice setup: three time pickers, a snack option, and "About you" (optional).
   - One line: "Health scores are guidance, not medical advice."
   - A reminder to set Nuero's battery to "No restrictions" (Realme can delay alarms otherwise).
   - Settings gets **"Meal times"** to change them later.

**Done when:** a meal set 2 minutes ahead fires on the real phone with the screen off and locked, and fires again after a phone restart.

---

## Part 2: The scan camera

**Goal:** a full-screen scanner that shows the food to Gemini.

### Tasks
1. **CameraX** (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`). The camera permission is asked the first time it opens, with one sentence explaining why.
2. **`health/ScanScreen.kt`:**
   - Back-camera preview, a frame in the middle, and a glowing scanning line moving top to bottom.
   - The text "Show me your food, sir".
   - A close (✕) button.
3. **Frames:** about one picture per second, shrunk to roughly 640 px, JPEG quality around 70, kept in memory only and never written to storage.
4. **`live/LiveProtocol.kt`:** a new message `video(jpeg)` = `realtimeInput.video {data, mimeType: "image/jpeg"}`.
   - Test: the exact JSON.
   - Check from the laptop that the real Live API accepts a food photo this way and answers about it (the same check as Step 1's audio).
5. **Opening it:**
   - From the meal alarm: Nuero's screen comes forward (it already has "Display over other apps").
   - From the notification tap.
   - From the `scan_food` action during a conversation.

**Done when:** on the phone the scanner opens three ways (alarm, notification, voice), the scanning line moves, and Gemini can say what's on the plate.

---

## Part 3: Nuero judges the meal

**Goal:** Gemini recognises the food, scores it and plans tomorrow, in Charon's voice.

### Tasks
1. **New phone actions in `actions/Tools.kt`:**
   - `scan_food()`: opens the scanner. Its description lists "see my food", "scan my food", "check my food", "is this healthy?", "en saapadu paaru".
   - `report_meal(foods, health_percent, good, improve, calories, tomorrow)`: Gemini calls this when it's sure.
   - `food_plan(meal?)`: reads the saved plan.
   - `food_summary(days?)`: average score and the best and worst meals.
2. **Instructions for the phone** (added to `PHONE_RULES` only while scanning):
   - The scoring rubric from SPEC section 7 (vegetables and fibre, protein, whole grains, fried food and sugar, portion size, the owner's goal and food type).
   - Name Indian and Tamil dishes properly.
   - If the food isn't visible, say "Hold it a little closer, sir."
   - Speak the result in one or two short sentences, then the tomorrow menu.
3. **`health/MealReport.kt` (plain logic, tested):**
   - Turns `report_meal` into a meal entry.
   - Health % kept to 0–100, missing fields handled, empty food list refused ("I couldn't see any food").
4. **Starting a scan:**
   - **From a meal alarm**, when no conversation is running: start one with the first instruction "(Nuero system: it's lunch time; ask the owner what he's eating and look at the pictures.)", so Nuero speaks first.
   - **From voice**, during a conversation: the camera opens and frames start flowing into the same conversation.
5. **Result card:**
   - The foods.
   - A health ring: green above 70, amber 40–70, red below 40.
   - "Good" and "Change" lines.
   - Tomorrow's order: Breakfast / Lunch / Dinner.
   - Buttons: Done · Scan again · That's wrong. "That's wrong" lets the owner say what it was, and Gemini re-scores with `report_meal`.
6. **Voice rules:**
   - The scan and `report_meal` go through the same voice guard as everything else.
   - Another voice gets the passkey bar first, and a passkey-verified guest's meal is **not** logged (test).

**Done when:** on the phone, about 10 real meals (idli, dosa, biryani, parotta, fruit, a sweet, a home lunch plate) are named correctly. The scores order sensibly (fruit and dal-and-vegetable plates higher than parotta and sweets). Nuero says the result and tomorrow's order out loud.

---

## Part 4: Log, plan and summary

**Goal:** Nuero remembers what was eaten and uses it.

### Tasks
1. **`health/MealLog.kt` (plain logic, tested)**, a JSON file in `nuero_health/`:
   - Saves each meal: date, meal, foods, health %, calories.
   - Keeps the latest tomorrow plan, which a newer scan replaces.
   - 7-day average, best and worst meals.
   - Removes entries older than 90 days.
   - The 4-day memory clear never touches it (test).
2. **Missed meals:** when the 45-minute window ends without a scan, the meal is marked "not scanned". No second reminder.
3. **Plan at the next meal:** the meal reminder adds "Sir, the plan for lunch was brown rice with dal and salad."
4. **Plan inputs:** `food_plan` and the tomorrow menu use today's meals, the last 7 days, food type, allergies and goal (all given to Gemini in the `report_meal` instructions).
5. **`food_summary`:** "Sir, this week you averaged 64 percent. Best: Tuesday's lunch; lowest: Saturday's parotta."
6. **Share log** never includes photos (there are none saved) or the full meal history.

**Done when:** after two days of real use, the meal reminder reads yesterday's plan, "how healthy did I eat this week?" gives the right average, and "what should I eat tomorrow?" reads the saved menu.

---

## Part 5: Polish

### Tasks
1. Tamil phrases for the scan and plan actions, checked against the real Live API ("en saapadu paaru", "naalaikku enna saapidalam?").
2. Low light: suggest turning on the torch, using the existing torch action.
3. Large plates or several dishes: allow 2–3 slow passes before reporting.
4. Settings: "Meal times", "About you", and "Keep meal photos" (off by default; for later).
5. Battery: check that the alarms are on time over 3 days on the Realme C21.

**Done when:** a week of daily use on the phone with no missed reminders and no wrong owner logs.

---

## After this plan
- Water reminders and step counts, if the owner wants them later.
- Sharing meal history with the laptop's Nuero (a separate project, like memory sharing).
