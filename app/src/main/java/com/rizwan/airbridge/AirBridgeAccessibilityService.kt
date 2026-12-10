package com.rizwan.airbridge

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class AirBridgeAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var activeService: AirBridgeAccessibilityService? = null

        private val mainHandler = Handler(Looper.getMainLooper())

        fun requestSystemScreenshot(): Boolean {
            val service = activeService ?: return false
            mainHandler.post {
                service.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
            }
            return true
        }
    }
}
