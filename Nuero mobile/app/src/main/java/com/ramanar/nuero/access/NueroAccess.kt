package com.ramanar.nuero.access

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.ramanar.nuero.NueroLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Nuero's hands inside other apps (switched on by the owner in Settings -> Accessibility).
 * It only ever presses one Send button, in one app, right after the owner said "yes" ([openAndPressSend]),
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
        if (event.packageName?.toString() == job.app) tryPress(job)
    }

    /** Presses Send if [job]'s app is on screen and shows it; at most once per job. */
    @Synchronized
    private fun tryPress(job: Armed) {
        if (armed !== job) return
        if (System.currentTimeMillis() > job.until) {
            armed = null
            return
        }
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != job.app) return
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

        /**
         * Gets ready to press Send in [app], runs [open] (which shows the app's screen), then keeps
         * looking for Send until it's pressed or [waitMs] passes. Ready *before* opening, and looking
         * every 0.3 s, because Gmail opened without another screen event and Send was missed (real test).
         */
        fun openAndPressSend(app: String, buttonIds: List<String>, waitMs: Long = 10_000, open: () -> Unit): Boolean {
            val service = instance
            if (service == null) {
                open()
                return false
            }
            val job = Armed(app, buttonIds, System.currentTimeMillis() + waitMs, CountDownLatch(1))
            armed = job
            open()
            while (System.currentTimeMillis() < job.until) {
                if (job.done.await(300, TimeUnit.MILLISECONDS)) return true
                runCatching { service.tryPress(job) }
            }
            if (armed === job) armed = null
            NueroLog.info("Couldn't find Send in $app")
            return job.done.count == 0L
        }

        fun home() = instance?.performGlobalAction(GLOBAL_ACTION_HOME) == true

        fun lockScreen() = instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
    }
}
