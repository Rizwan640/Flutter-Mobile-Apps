package com.rizwan.airbridge

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Gesture and directional movement state machine using MediaPipe's 21 normalized landmarks.
 * Coordinates are image-normalized; direction is relative to the camera preview.
 */
class GestureTracker {
    private var pinchStartedAt = 0L
    private var wasPinching = false
    private var previousCenter: Pair<Float, Float>? = null
    private var lastMovement = "No movement yet"
    private var lastDirection = "CENTER"

    @Synchronized
    fun update(handCount: Int, points: List<Pair<Float, Float>>): Triple<String, String, String> {
        if (handCount == 0 || points.size < 21) {
            wasPinching = false
            pinchStartedAt = 0L
            previousCenter = null
            lastMovement = "No movement yet"
            lastDirection = "CENTER"
            return Triple("WAITING FOR HAND", lastMovement, lastDirection)
        }

        val thumbTip = points[4]
        val indexTip = points[8]
        val isPinching = distance(thumbTip, indexTip) < 0.055f

        val wrist = points[0]
        val middleMcp = points[9]
        val center = ((wrist.first + middleMcp.first) / 2f) to
            ((wrist.second + middleMcp.second) / 2f)

        previousCenter?.let { previous ->
            val dx = center.first - previous.first
            val dy = center.second - previous.second
            val delta = hypot(dx, dy)
            lastMovement = if (delta > 0.018f) "Hand moving" else "Hand steady"
            lastDirection = when {
                delta < 0.012f -> "CENTER"
                abs(dx) >= abs(dy) && dx > 0f -> "RIGHT"
                abs(dx) >= abs(dy) -> "LEFT"
                dy > 0f -> "DOWN"
                else -> "UP"
            }
        } ?: run {
            lastMovement = "Tracking movement"
            lastDirection = "CENTER"
        }
        previousCenter = center

        val now = System.nanoTime() / 1_000_000L
        val label = when {
            isPinching && !wasPinching -> {
                pinchStartedAt = now
                "GRAB"
            }
            isPinching && now - pinchStartedAt >= 450L -> "HOLD"
            isPinching -> "GRAB"
            wasPinching -> "RELEASE"
            isOpenPalm(points) -> "OPEN PALM"
            isFist(points) -> "FIST"
            else -> "HAND DETECTED"
        }
        wasPinching = isPinching
        return Triple(label, lastMovement, lastDirection)
    }

    @Synchronized
    fun reset() {
        pinchStartedAt = 0L
        wasPinching = false
        previousCenter = null
        lastMovement = "No movement yet"
        lastDirection = "CENTER"
    }

    private fun isOpenPalm(points: List<Pair<Float, Float>>): Boolean {
        val fingerPairs = listOf(8 to 6, 12 to 10, 16 to 14, 20 to 18)
        val extended = fingerPairs.count { (tip, pip) ->
            points[tip].second < points[pip].second
        }
        return extended >= 3 && distance(points[4], points[3]) > 0.045f
    }

    private fun isFist(points: List<Pair<Float, Float>>): Boolean {
        val fingerPairs = listOf(8 to 6, 12 to 10, 16 to 14, 20 to 18)
        val extended = fingerPairs.count { (tip, pip) -> points[tip].second < points[pip].second }
        return extended <= 1 && distance(points[4], points[5]) < 0.16f
    }

    private fun distance(a: Pair<Float, Float>, b: Pair<Float, Float>): Float =
        hypot(a.first - b.first, a.second - b.second)
}
