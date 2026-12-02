package com.autoclick.app

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class AutoClickService : AccessibilityService() {

    // Jin buttons par click karna hai (lowercase me likho)
    private val targets = listOf("claim", "get", "back")
    private var lastClick = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val now = System.currentTimeMillis()
        if (now - lastClick < 1500) return // spam click se bachne ke liye delay
        val root = rootInActiveWindow ?: return

        for (t in targets) {
            val nodes = root.findAccessibilityNodeInfosByText(t)
            for (n in nodes) {
                val txt = (n.text ?: n.contentDescription)
                    ?.toString()?.trim()?.lowercase()
                if (txt == t) { // exact match
                    if (clickNode(n)) {
                        lastClick = now
                        return
                    }
                }
            }
        }
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
        }
        return false
    }

    override fun onInterrupt() {}
}
