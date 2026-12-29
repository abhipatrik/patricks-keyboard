package com.aurelia.keyboard.intelligence

import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * High-accuracy SHARK2-inspired geometric glide (swipe) decoder:
 * - Instant 26x26 (startKey, endKey) spatial bucket pruning
 * - 32-point resampled Location error + Aspect-preserving Shape error
 * - Strict monotonic progressive Waypoint coverage (prevents out-of-order matches like "form" vs "from")
 * - Unit-tangent Direction Cosine error (nails horizontal/vertical/diagonal curves & reversals)
 * - Calibrated quadratic frequency prior + bigram context + personal word boost
 */
class GlideEngine(private val predictionEngine: PredictionEngine) {

    private companion object {
        const val SAMPLES = 32
        const val WAYPOINT_WINDOW = 6
        const val START_END_RADIUS = 1.42f
        const val MAX_ANCHOR_KEYS = 4
    }

    fun matchGlide(
        trail: List<PointF>,
        keyCenters: Map<String, PointF>,
        keyUnitWidth: Float,
        personalWords: Map<String, Int> = emptyMap(),
        previousWord: String = ""
    ): List<String> {
        if (trail.size < 2 || keyCenters.isEmpty()) return emptyList()
        val unit = keyUnitWidth.coerceAtLeast(1f)

        // 1. De-jitter input swipe trail while ALWAYS preserving exact start & end points
        val clean = ArrayList<PointF>(trail.size)
        clean.add(trail.first())
        val minStep = unit * 0.045f
        for (i in 1 until trail.size - 1) {
            val prev = clean.last()
            val cur = trail[i]
            if (hypot(cur.x - prev.x, cur.y - prev.y) >= minStep) {
                clean.add(cur)
            }
        }
        val lastRaw = trail.last()
        if (clean.size == 1 || hypot(lastRaw.x - clean.last().x, lastRaw.y - clean.last().y) > 0.5f) {
            clean.add(lastRaw)
        }
        if (clean.size < 2) return emptyList()

        val start = clean.first()
        val end = clean.last()
        val trailLen = polylineLength(clean) / unit
        if (trailLen < 0.42f) return emptyList()

        val resampled = resample(clean, SAMPLES)
        val normTrail = normalizeShape(resampled)
        val trailDirs = unitDirections(resampled)

        // 2. Find closest start & end keys (instant spatial bucket pruning)
        val startKeys = nearestKeys(start, keyCenters, unit, START_END_RADIUS, MAX_ANCHOR_KEYS)
        val endKeys = nearestKeys(end, keyCenters, unit, START_END_RADIUS, MAX_ANCHOR_KEYS)
        if (startKeys.isEmpty() || endKeys.isEmpty()) return emptyList()

        val contextWords = if (previousWord.isNotBlank()) {
            predictionEngine.getBigramPredictions(previousWord)
        } else {
            emptySet()
        }

        // 3. Collect & score candidates from nearby (start, end) buckets
        val scored = ArrayList<Pair<String, Float>>(64)
        val seen = HashSet<String>(256)
        val keyPts = Array<PointF?>(26) { idx -> keyCenters[('a' + idx).toString()] }

        for ((sIdx, startDist) in startKeys) {
            for ((eIdx, endDist) in endKeys) {
                val bucket = predictionEngine.getGlideCandidates(sIdx, eIdx)
                for (entry in bucket) {
                    val word = entry.word
                    if (!seen.add(word)) continue
                    val personalBonus = ((personalWords[word] ?: 0).coerceAtMost(8)) * 0.055f
                    val score = scoreCandidate(
                        word = word,
                        freq = entry.score,
                        personalBonus = personalBonus,
                        isContextHit = word in contextWords,
                        startDist = startDist,
                        endDist = endDist,
                        trailLen = trailLen,
                        resampled = resampled,
                        normTrail = normTrail,
                        trailDirs = trailDirs,
                        keyPts = keyPts,
                        unit = unit
                    )
                    if (score != null) scored.add(word to score)
                }
            }
        }

        // 4. Also consider user's personal words not already in core dictionary
        if (personalWords.isNotEmpty()) {
            val sSet = startKeys.map { it.first }.toSet()
            val eSet = endKeys.map { it.first }.toSet()
            for ((raw, count) in personalWords) {
                val word = raw.lowercase()
                if (word.length < 2 || word in seen || !word.all { it in 'a'..'z' }) continue
                val sIdx = word.first() - 'a'
                val eIdx = word.last() - 'a'
                if (sIdx !in sSet || eIdx !in eSet) continue
                val sp = keyPts[sIdx] ?: continue
                val ep = keyPts[eIdx] ?: continue
                val sDist = hypot(start.x - sp.x, start.y - sp.y) / unit
                val eDist = hypot(end.x - ep.x, end.y - ep.y) / unit
                val score = scoreCandidate(
                    word = word,
                    freq = 720,
                    personalBonus = count.coerceAtMost(8) * 0.065f,
                    isContextHit = word in contextWords,
                    startDist = sDist,
                    endDist = eDist,
                    trailLen = trailLen,
                    resampled = resampled,
                    normTrail = normTrail,
                    trailDirs = trailDirs,
                    keyPts = keyPts,
                    unit = unit
                )
                if (score != null) scored.add(word to score)
            }
        }

        return scored
            .sortedBy { it.second }
            .map { it.first }
            .distinct()
            .take(3)
    }

    private fun scoreCandidate(
        word: String,
        freq: Int,
        personalBonus: Float,
        isContextHit: Boolean,
        startDist: Float,
        endDist: Float,
        trailLen: Float,
        resampled: List<PointF>,
        normTrail: List<PointF>,
        trailDirs: List<PointF>,
        keyPts: Array<PointF?>,
        unit: Float
    ): Float? {
        if (word.length < 2) return null

        // Tight guard so tiny 2-letter words don't hijack real long swipes
        if (word.length == 2 && (startDist > 0.80f || endDist > 0.80f || trailLen > 3.1f)) {
            return null
        }

        // Deduplicate consecutive identical letters for ideal swipe geometry
        val ideal = ArrayList<PointF>(word.length)
        for (ch in word) {
            val idx = ch - 'a'
            val pt = if (idx in 0..25) keyPts[idx] else null
            if (pt == null) return null
            if (ideal.isEmpty() || ideal.last().x != pt.x || ideal.last().y != pt.y) {
                ideal.add(pt)
            }
        }
        if (ideal.size < 2) {
            val p0 = ideal.first()
            ideal.add(PointF(p0.x + unit * 0.12f, p0.y))
        }

        val idealLen = polylineLength(ideal) / unit
        if (idealLen < 0.35f) return null

        // Arc-length ratio guard
        val ratio = trailLen / idealLen
        if (ratio < 0.45f || ratio > 2.25f) return null
        val lenPenalty = abs(ln(ratio)) * 0.50f

        val resampledIdeal = resample(ideal, SAMPLES)

        // 1. Absolute location error across 32 resampled points
        var locSum = 0f
        for (i in 0 until SAMPLES) {
            val a = resampled[i]
            val b = resampledIdeal[i]
            locSum += hypot(a.x - b.x, a.y - b.y) / unit
        }
        val locErr = locSum / SAMPLES
        if (locErr > 1.65f) return null

        // 2. Centroid/aspect-preserving shape error
        val normIdeal = normalizeShape(resampledIdeal)
        var shapeSum = 0f
        for (i in 0 until SAMPLES) {
            val a = normTrail[i]
            val b = normIdeal[i]
            shapeSum += hypot(a.x - b.x, a.y - b.y)
        }
        val shapeErr = shapeSum / SAMPLES

        // 3. STRICT MONOTONIC ordered waypoint coverage (guarantees letters visited in exact order!)
        var accLen = 0f
        var wpSum = 0f
        var maxWpMiss = 0f
        var prevBestIdx = 0
        for (k in ideal.indices) {
            val target = ideal[k]
            if (k > 0) {
                val prev = ideal[k - 1]
                accLen += hypot(target.x - prev.x, target.y - prev.y) / unit
            }
            val expIdx = ((accLen / idealLen) * (SAMPLES - 1)).toInt().coerceIn(0, SAMPLES - 1)
            val lo = max(prevBestIdx, (expIdx - WAYPOINT_WINDOW).coerceAtLeast(0))
            val hi = (expIdx + WAYPOINT_WINDOW).coerceAtMost(SAMPLES - 1)
            var bestDist = Float.MAX_VALUE
            var bestIdx = lo
            if (lo <= hi) {
                for (i in lo..hi) {
                    val d = hypot(resampled[i].x - target.x, resampled[i].y - target.y) / unit
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
            } else {
                val i = lo.coerceIn(0, SAMPLES - 1)
                bestDist = hypot(resampled[i].x - target.x, resampled[i].y - target.y) / unit
                bestIdx = i
            }
            if (bestDist > 1.95f) return null
            prevBestIdx = bestIdx
            wpSum += bestDist
            if (bestDist > maxWpMiss) maxWpMiss = bestDist
        }
        val wpErr = wpSum / ideal.size

        // 4. Unit-tangent direction cosine error (catches exact horizontal/diagonal curves & reversals)
        val idealDirs = unitDirections(resampledIdeal)
        var dirSum = 0f
        var dirCount = 0
        for (i in trailDirs.indices) {
            val td = trailDirs[i]
            val id = idealDirs[i]
            if ((td.x != 0f || td.y != 0f) && (id.x != 0f || id.y != 0f)) {
                val dot = (td.x * id.x + td.y * id.y).coerceIn(-1f, 1f)
                dirSum += (1f - dot)
                dirCount++
            }
        }
        val dirErr = if (dirCount > 0) dirSum / dirCount else 0f

        // 5. Quadratic frequency calibration so everyday English/Hinglish words cleanly beat obscure noise
        val fn = (freq.coerceIn(0, 1000)) / 1000f
        val freqBonus = fn * fn * 0.62f + fn * 0.24f
        val ctxBonus = if (isContextHit) 0.28f else 0f
        val shortLenBias = if (word.length == 2) 0.14f else 0f

        val cost = locErr * 0.88f +
            shapeErr * 0.56f +
            wpErr * 0.92f +
            maxWpMiss * 0.28f +
            dirErr * 0.42f +
            startDist * 0.92f +
            endDist * 0.92f +
            lenPenalty +
            shortLenBias -
            freqBonus -
            ctxBonus -
            personalBonus

        return if (cost <= 2.90f) cost else null
    }

    private fun unitDirections(pts: List<PointF>): List<PointF> {
        val out = ArrayList<PointF>(max(0, pts.size - 1))
        for (i in 0 until pts.size - 1) {
            val dx = pts[i + 1].x - pts[i].x
            val dy = pts[i + 1].y - pts[i].y
            val len = hypot(dx, dy)
            if (len < 0.001f) {
                out.add(PointF(0f, 0f))
            } else {
                out.add(PointF(dx / len, dy / len))
            }
        }
        return out
    }

    private fun nearestKeys(
        pt: PointF,
        keyCenters: Map<String, PointF>,
        unit: Float,
        maxRadius: Float,
        limit: Int
    ): List<Pair<Int, Float>> {
        val list = ArrayList<Pair<Int, Float>>(26)
        for (i in 0..25) {
            val center = keyCenters[('a' + i).toString()] ?: continue
            val d = hypot(pt.x - center.x, pt.y - center.y) / unit
            list.add(i to d)
        }
        list.sortBy { it.second }
        val filtered = list.filter { it.second <= maxRadius }.take(limit)
        return if (filtered.isNotEmpty()) filtered else list.take(1)
    }

    private fun polylineLength(pts: List<PointF>): Float {
        var total = 0f
        for (i in 0 until pts.size - 1) {
            total += hypot(pts[i + 1].x - pts[i].x, pts[i + 1].y - pts[i].y)
        }
        return total
    }

    private fun normalizeShape(pts: List<PointF>): List<PointF> {
        var cx = 0f
        var cy = 0f
        for (p in pts) {
            cx += p.x
            cy += p.y
        }
        cx /= pts.size
        cy /= pts.size
        var maxExtent = 0.001f
        for (p in pts) {
            val dx = abs(p.x - cx)
            val dy = abs(p.y - cy)
            maxExtent = max(maxExtent, max(dx, dy))
        }
        val inv = 1f / maxExtent
        return pts.map { PointF((it.x - cx) * inv, (it.y - cy) * inv) }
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
