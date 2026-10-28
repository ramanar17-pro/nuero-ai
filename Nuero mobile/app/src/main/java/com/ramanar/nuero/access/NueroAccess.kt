package com.ramanar.nuero.access

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.ramanar.nuero.NueroLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Nuero's hands inside other apps (switched on by the owner in Settings -> Accessibility).
 * It only ever presses one Send button, in one app, right after the owner said "yes" ([pressSend]),
 * and goes home or locks the screen when asked. It doesn't read or keep anything else.
 */
class NueroAccess : AccessibilityService() {
    private class Armed(val app: String, val buttonIds: List<String>, val until: Long, val done: CountDownLatch)

    override fun onServiceConnected() {
        instance = this
        NueroLog.info("Accessibility on")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val job = armed ?: return
        if (System.currentTimeMillis() > job.until) {
            armed = null
            return
        }
        if (event.packageName?.toString() != job.app) return
        val root = rootInActiveWindow ?: return
        val button = findSend(root, job.buttonIds) ?: return
        if (clickable(button)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            armed = null
            NueroLog.info("Pressed Send in ${job.app}")
            job.done.countDown()
        }
    }

    private fun findSend(root: AccessibilityNodeInfo, ids: List<String>): AccessibilityNodeInfo? {
        for (id in ids) root.findAccessibilityNodeInfosByViewId(id)?.firstOrNull { it.isVisibleToUser }?.let { return it }
        return root.findAccessibilityNodeInfosByText("Send")?.firstOrNull {
            it.isVisibleToUser && (it.contentDescription?.toString().equals("Send", true) || it.text?.toString().equals("Send", true))
        }
    }

    private fun clickable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        while (current != null && !current.isClickable) current = current.parent
        return current
    }

    companion object {
        @Volatile var instance: NueroAccess? = null
            private set
        @Volatile private var armed: Armed? = null

        val isOn get() = instance != null

        /** Press Send in [app] once it shows its screen; true if it was pressed within [waitMs]. */
        fun pressSend(app: String, buttonIds: List<String>, waitMs: Long = 8_000): Boolean {
            if (instance == null) return false
            val done = CountDownLatch(1)
            armed = Armed(app, buttonIds, System.currentTimeMillis() + waitMs, done)
            val pressed = done.await(waitMs, TimeUnit.MILLISECONDS)
            if (!pressed) armed = null
            return pressed
        }

        fun home() = instance?.performGlobalAction(GLOBAL_ACTION_HOME) == true

        fun lockScreen() = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
    }
}
