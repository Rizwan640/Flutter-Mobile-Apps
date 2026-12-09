package com.rizwan.airbridge

import kotlin.math.hypot

/**
 * Lightweight gesture state machine using MediaPipe's 21 normalized hand landmarks.
 * Landmark indices follow the MediaPipe Hand model.
 */
class GestureTracker {
    private var pinchStartedAt = 0L
    private var wasPinching = false
    private var previousCenter: Pair<Float, Float>? = null
    private var lastMovement = "No movement yet"

    @Synchronized
    fun update(handCount: Int, points: List<Pair<Float, Float>>): Pair<String, String> {
        if (handCount == 0 || points.size < 21) {
            wasPinching = false
            pinchStartedAt = 0L
            previousCenter = null
            lastMovement = "No movement yet"
            return "WAITING FOR HAND" to lastMovement
        }

        val thumbTip = points[4]
        val indexTip = points[8]
        val pinchDistance = distance(thumbTip, indexTip)
        val isPinching = pinchDistance < 0.055f

        val wrist = points[0]
        val middleMcp = points[9]
        val center = ((wrist.first + middleMcp.first) / 2f) to
            ((wrist.second + middleMcp.second) / 2f)
        previousCenter?.let { previous ->
            val delta = distance(center, previous)
            lastMovement = when {
                delta > 0.035f -> "Hand moving"
                else -> "Hand steady"
            }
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
            else -> "HAND DETECTED"
        }
        wasPinching = isPinching
        return label to lastMovement
    }

    @Synchronized
    fun reset() {
        pinchStartedAt = 0L
        wasPinching = false
        previousCenter = null
        lastMovement = "No movement yet"
    }

    private fun isOpenPalm(points: List<Pair<Float, Float>>): Boolean {
        // In image coordinates, an extended fingertip is generally above its PIP joint.
        val fingerPairs = listOf(8 to 6, 12 to 10, 16 to 14, 20 to 18)
        val extended = fingerPairs.count { (tip, pip) ->
            points[tip].second < points[pip].second
        }
        return extended >= 3 && distance(points[4], points[3]) > 0.045f
    }

    private fun distance(a: Pair<Float, Float>, b: Pair<Float, Float>): Float =
        hypot(a.first - b.first, a.second - b.second)
}
