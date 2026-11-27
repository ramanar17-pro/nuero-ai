package com.ramanar.nuero.health

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.settings.Settings
import java.time.LocalTime

private val Grey = Color(0xFF9999BB)
private val Picked = Color(0xFF8AE6FF)

/** Nuero Health's "When do you eat?", opened only from the small "Nuero Health" link in Settings. */
@Composable
fun MealSetupScreen(settings: Settings, onDone: () -> Unit) {
    var healthOn by remember { mutableStateOf(settings.mealsSetUp) }
    val context = LocalContext.current
    var meals by remember { mutableStateOf(settings.mealTimes) }
    var foodType by remember { mutableStateOf(settings.foodType) }
    var allergies by remember { mutableStateOf(settings.allergies) }
    var goal by remember { mutableStateOf(settings.goal) }

    fun change(name: String, edit: (Meal) -> Meal) {
        meals = meals.map { if (it.name == name) edit(it) else it }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Nuero Health", color = Color.White, fontSize = 26.sp, modifier = Modifier.weight(1f))
            Switch(checked = healthOn, onCheckedChange = { healthOn = it })
        }
        Spacer(Modifier.height(4.dp))
        Text(if (healthOn) "On: Nuero asks about your food at meal times." else "Off: no meal reminders.",
            color = Grey, fontSize = 14.sp)
        Spacer(Modifier.height(16.dp))
        Text("When do you eat?", color = Color.White, fontSize = 20.sp)
        Spacer(Modifier.height(6.dp))
        Text("At these times Nuero asks what you're eating. Tap a time to change it.", color = Grey, fontSize = 14.sp)
        Spacer(Modifier.height(12.dp))
        for (meal in meals) {
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(meal.label, color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                Text(
                    MealTimes.shown(meal.time),
                    color = if (meal.on) Picked else Color(0xFF555566),
                    fontSize = 17.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clickable {
                        TimePickerDialog(context, { _, h, m -> change(meal.name) { it.copy(time = LocalTime.of(h, m)) } },
                            meal.time.hour, meal.time.minute, false).show()
                    },
                )
                Switch(checked = meal.on, onCheckedChange = { on -> change(meal.name) { it.copy(on = on) } })
            }
        }

        Spacer(Modifier.height(20.dp))
        Text("About you (optional, for better plans)", color = Grey, fontSize = 14.sp)
        Choices(listOf("vegetarian", "eggetarian", "non-vegetarian"), foodType) { foodType = it }
        OutlinedTextField(value = allergies, onValueChange = { allergies = it },
            label = { Text("Allergies or foods to avoid") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        Choices(listOf("stay healthy", "lose weight", "gain weight", "control sugar"), goal) { goal = it }

        Spacer(Modifier.height(16.dp))
        Text("Health scores and meal plans are guidance, not medical advice. Nuero can't see every ingredient, so it " +
            "never says a meal is safe for an allergy: always check the ingredients yourself. For a medical condition, " +
            "ask your doctor.", color = Grey, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        Text("Realme phones can delay alarms: set Nuero's battery to \"No restrictions\".  (tap)",
            color = Grey, fontSize = 13.sp,
            modifier = Modifier.clickable {
                runCatching {
                    context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.parse("package:${context.packageName}")))
                }
            })
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                settings.mealTimes = meals
                settings.foodType = foodType
                settings.allergies = allergies
                settings.goal = goal
                settings.mealsSetUp = healthOn
                runCatching { MealAlarm.schedule(context) }
                NueroLog.info("Nuero Health ${if (healthOn) "on" else "off"}; meal times: ${MealTimes.encode(meals)}")
                onDone()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Save") }
        Spacer(Modifier.height(24.dp))
    }
}

/** One-of choices; tapping the chosen one again clears it (they're optional). */
@Composable
private fun Choices(options: List<String>, chosen: String, onPick: (String) -> Unit) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        for (option in options) {
            val on = option == chosen
            Text(
                (if (on) "● " else "○ ") + option,
                color = if (on) Picked else Color.White,
                fontSize = 15.sp,
                modifier = Modifier.fillMaxWidth().clickable { onPick(if (on) "" else option) }.padding(vertical = 5.dp),
            )
        }
    }
}
