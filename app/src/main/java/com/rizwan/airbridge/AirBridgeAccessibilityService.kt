package com.rizwan.airbridge

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.net.Uri
import android.provider.MediaStore

class AirBridgeAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (!pkg.contains("gallery", ignoreCase = true) &&
            !pkg.contains("photos", ignoreCase = true)
        ) {
            selectedVideoUri = null
            return
        }
        val root = rootInActiveWindow ?: return
        try {
            val labels = LinkedHashSet<String>()
            collectVisibleLabels(root, labels, 0)
            selectedVideoUri = findUniqueVideoForVisibleTitle(labels)
        } catch (_: Exception) {
            selectedVideoUri = null
        } finally {
            root.recycle()
        }
    }

    private fun collectVisibleLabels(node: AccessibilityNodeInfo, labels: MutableSet<String>, depth: Int) {
        if (depth > 16 || labels.size >= 100) return
        node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let(labels::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let(labels::add)
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try { collectVisibleLabels(child, labels, depth + 1) } finally { child.recycle() }
        }
    }

    private fun findUniqueVideoForVisibleTitle(labels: Set<String>): Uri? {
        val prefixes = labels.map { it.trim().substringAfterLast('/').trim().trimEnd('…', '.', ' ') }
            .filter { it.length >= 8 && !it.contains('\n') && !it.contains(':') && !it.contains('/') }
            .distinct()
        val matches = LinkedHashSet<Uri>()
        for (prefix in prefixes) {
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME),
                "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?",
                arrayOf(prefix.replace("%", "\\%").replace("_", "\\_") + "%"),
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)) ?: continue
                    if (!name.startsWith(prefix, ignoreCase = true)) continue
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                    matches.add(Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id.toString()))
                    if (matches.size > 1) return null
                }
            }
        }
        return matches.singleOrNull()
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var activeService: AirBridgeAccessibilityService? = null
        @Volatile private var selectedVideoUri: Uri? = null
        fun getSelectedVideoUri(): Uri? = selectedVideoUri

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
