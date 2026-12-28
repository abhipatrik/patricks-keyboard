package com.aurelia.keyboard.intelligence

import android.graphics.PointF
import kotlin.math.hypot
import kotlin.math.min

/**
 * High-accuracy geometric glide (swipe) typing decoder inspired by Gboard.
 * Uses equidistant polyline resampling + start/end key proximity + waypoint cost.
 */
class GlideEngine(private val predictionEngine: PredictionEngine) {

    fun matchGlide(
        trail: List<PointF>,
        keyCenters: Map<String, PointF>,
        keyUnitWidth: Float,
        personalWords: Map<String, Int> = emptyMap()
    ): List<String> {
        if (trail.size < 2 || keyCenters.isEmpty()) return emptyList()

        val start = trail.first()
        val end = trail.last()
        val resampled = resample(trail, targetCount = 24)
        val unit = keyUnitWidth.coerceAtLeast(1f)

        return predictionEngine.getAllWords(personalWords)
            .asSequence()
            .filter { (word, _) -> word.length >= 2 && word.all { it in 'a'..'z' } }
            .mapNotNull { (word, freq) ->
                val startKey = keyCenters[word.first().toString()] ?: return@mapNotNull null
                val endKey = keyCenters[word.last().toString()] ?: return@mapNotNull null

                val startDist = hypot(start.x - startKey.x, start.y - startKey.y) / unit
                val endDist = hypot(end.x - endKey.x, end.y - endKey.y) / unit
                if (startDist > 2.1f || endDist > 2.1f) return@mapNotNull null

                val ideal = ArrayList<PointF>(word.length)
                for (ch in word) {
                    val pt = keyCenters[ch.toString()] ?: return@mapNotNull null
                    if (ideal.isEmpty() || ideal.last().x != pt.x || ideal.last().y != pt.y) {
                        ideal.add(pt)
                    }
                }
                if (ideal.size < 2) {
                    ideal.add(PointF(startKey.x + 1f, startKey.y))
                }
                val resampledIdeal = resample(ideal, targetCount = 24)

                var totalErr = 0f
                for (i in 0 until 24) {
                    val a = resampled[i]
                    val b = resampledIdeal[i]
                    totalErr += hypot(a.x - b.x, a.y - b.y) / unit
                }
                val avgErr = totalErr / 24f
                if (avgErr > 1.85f) return@mapNotNull null

                val freqBonus = (freq / 1000f) * 0.42f
                val cost = avgErr * 1.1f + startDist * 0.52f + endDist * 0.52f - freqBonus
                word to cost
            }
            .sortedBy { it.second }
            .map { it.first }
            .distinct()
            .take(3)
            .toList()
    }

    private fun resample(points: List<PointF>, targetCount: Int): List<PointF> {
        if (points.size <= 1) {
            return List(targetCount) { points.firstOrNull() ?: PointF(0f, 0f) }
        }
        val segLengths = FloatArray(points.size - 1)
        var totalLength = 0f
        for (i in 0 until points.size - 1) {
            val d = hypot(points[i + 1].x - points[i].x, points[i + 1].y - points[i].y)
            segLengths[i] = d
            totalLength += d
        }
        if (totalLength < 0.01f) {
            return List(targetCount) { PointF(points[0].x, points[0].y) }
        }

        val out = ArrayList<PointF>(targetCount)
        val step = totalLength / (targetCount - 1)
        var segIdx = 0
        var accumulated = 0f
        out.add(PointF(points[0].x, points[0].y))

        for (i in 1 until targetCount - 1) {
            val targetDist = i * step
            while (segIdx < segLengths.size - 1 && accumulated + segLengths[segIdx] < targetDist) {
                accumulated += segLengths[segIdx]
                segIdx++
            }
            val segLen = segLengths[segIdx].coerceAtLeast(0.0001f)
            val t = ((targetDist - accumulated) / segLen).coerceIn(0f, 1f)
            val p1 = points[segIdx]
            val p2 = points[min(segIdx + 1, points.size - 1)]
            out.add(PointF(p1.x + (p2.x - p1.x) * t, p1.y + (p2.y - p1.y) * t))
        }
        out.add(PointF(points.last().x, points.last().y))
        return out
    }
}
