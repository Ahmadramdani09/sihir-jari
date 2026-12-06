package com.aramxbt.sihirjari

import android.graphics.PointF
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

enum class Spell { FIRE, LIGHTNING, FREEZE }

/**
 * Simplified $1 recognizer.
 *
 * Pipeline (applied IDENTICALLY to the player's stroke and to every template):
 *  1. Resample the polyline to [N] points, evenly spaced by arc length.
 *  2. Scale into a unit square using the bounding box (non-uniform, like $1).
 *  3. Translate so the centroid sits at the origin.
 *
 * Score = average Euclidean distance between corresponding points.
 * For closed shapes (triangle, circle) we also try every cyclic shift of the
 * candidate (the player may start drawing at any corner) and the reversed
 * stroke (either drawing direction). For the open zigzag we try the reversed
 * stroke as well.
 */
object Recognizer {

    private const val N = 32
    private const val THRESHOLD = 0.30f

    private class Template(val spell: Spell, val closed: Boolean, val points: List<PointF>)

    private val templates: List<Template> by lazy {
        listOf(
            Template(Spell.FIRE, true, normalize(rawTriangle())),
            Template(Spell.FREEZE, true, normalize(rawCircle())),
            Template(Spell.LIGHTNING, false, normalize(rawZigzag()))
        )
    }

    /** Raw template polylines, in a 0..1 box, drawn densely along each edge. */
    fun rawTriangle(): List<PointF> {
        val corners = listOf(
            PointF(0.5f, 0.04f),
            PointF(0.96f, 0.96f),
            PointF(0.04f, 0.96f),
            PointF(0.5f, 0.04f)
        )
        return densify(corners, 14)
    }

    fun rawCircle(): List<PointF> {
        val pts = ArrayList<PointF>()
        val steps = 48
        for (i in 0..steps) {
            val a = (i.toDouble() / steps) * Math.PI * 2.0 - Math.PI / 2.0
            pts.add(
                PointF(
                    0.5f + 0.46f * Math.cos(a).toFloat(),
                    0.5f + 0.46f * Math.sin(a).toFloat()
                )
            )
        }
        return pts
    }

    fun rawZigzag(): List<PointF> {
        val corners = listOf(
            PointF(0.58f, 0.02f),
            PointF(0.24f, 0.46f),
            PointF(0.48f, 0.46f),
            PointF(0.34f, 0.98f)
        )
        return densify(corners, 14)
    }

    private fun densify(corners: List<PointF>, perEdge: Int): List<PointF> {
        val out = ArrayList<PointF>()
        for (i in 0 until corners.size - 1) {
            val a = corners[i]
            val b = corners[i + 1]
            for (j in 0 until perEdge) {
                val t = j.toFloat() / perEdge
                out.add(PointF(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
            }
        }
        out.add(corners.last())
        return out
    }

    /** Full normalization pipeline shared by strokes and templates. */
    fun normalize(raw: List<PointF>): List<PointF> {
        if (raw.size < 2) return List(N) { PointF(0f, 0f) }
        val resampled = resample(raw, N)

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in resampled) {
            minX = min(minX, p.x); maxX = max(maxX, p.x)
            minY = min(minY, p.y); maxY = max(maxY, p.y)
        }
        val w = max(1e-6f, maxX - minX)
        val h = max(1e-6f, maxY - minY)

        var cx = 0f
        var cy = 0f
        val scaled = resampled.map { p ->
            val np = PointF((p.x - minX) / w, (p.y - minY) / h)
            cx += np.x; cy += np.y
            np
        }
        cx /= scaled.size; cy /= scaled.size
        return scaled.map { p -> PointF(p.x - cx, p.y - cy) }
    }

    private fun resample(points: List<PointF>, n: Int): List<PointF> {
        val total = pathLength(points)
        if (total <= 0f) return List(n) { PointF(points.first().x, points.first().y) }
        val step = total / (n - 1)
        val out = ArrayList<PointF>(n)
        out.add(PointF(points.first().x, points.first().y))
        var accumulated = 0f
        var prev = points.first()
        var i = 1
        while (i < points.size && out.size < n) {
            val cur = points[i]
            val d = hypot(cur.x - prev.x, cur.y - prev.y)
            if (d > 0f && accumulated + d >= step) {
                val t = (step - accumulated) / d
                val q = PointF(prev.x + t * (cur.x - prev.x), prev.y + t * (cur.y - prev.y))
                out.add(q)
                prev = q
                accumulated = 0f
                // do not advance i: keep walking the same segment
            } else {
                accumulated += d
                prev = cur
                i++
            }
        }
        while (out.size < n) out.add(PointF(points.last().x, points.last().y))
        return out
    }

    private fun pathLength(points: List<PointF>): Float {
        var len = 0f
        for (i in 1 until points.size) {
            len += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        return len
    }

    private fun avgDistance(a: List<PointF>, b: List<PointF>): Float {
        var sum = 0f
        for (i in a.indices) {
            sum += hypot(a[i].x - b[i].x, a[i].y - b[i].y)
        }
        return sum / a.size
    }

    private fun bestScore(candidate: List<PointF>, template: Template): Float {
        var best = avgDistance(candidate, template.points)
        val reversed = candidate.reversed()
        best = min(best, avgDistance(reversed, template.points))
        if (template.closed) {
            // Player may start a closed shape at any point: try cyclic shifts.
            for (shift in 1 until N) {
                val shifted = List(N) { idx -> candidate[(idx + shift) % N] }
                best = min(best, avgDistance(shifted, template.points))
                val shiftedRev = List(N) { idx -> reversed[(idx + shift) % N] }
                best = min(best, avgDistance(shiftedRev, template.points))
                if (best < 0.05f) break
            }
        }
        return best
    }

    /** Returns the best-matching spell, or null if nothing is close enough. */
    fun recognize(rawStroke: List<PointF>): Spell? {
        if (rawStroke.size < 4) return null
        if (pathLength(rawStroke) < 40f) return null // a tap, not a drawing
        val candidate = normalize(rawStroke)
        var bestSpell: Spell? = null
        var bestScore = Float.MAX_VALUE
        for (t in templates) {
            val s = bestScore(candidate, t)
            if (s < bestScore) {
                bestScore = s
                bestSpell = t.spell
            }
        }
        return if (bestScore <= THRESHOLD) bestSpell else null
    }

    /** Sanity helper used while developing: score of a perfect template against itself (should be ~0). */
    fun selfTest(): Float {
        val tri = normalize(rawTriangle())
        return bestScore(tri, templates[0])
    }
}
