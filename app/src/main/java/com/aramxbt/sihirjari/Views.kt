package com.aramxbt.sihirjari

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/** Draws the three spell glyphs (shared by the HUD and the start panel). */
object GlyphDrawer {

    data class Glyph(val raw: List<PointF>, val label: String, val color: Int)

    val glyphs: List<Glyph> by lazy {
        listOf(
            Glyph(Recognizer.rawTriangle(), "Api", Color.rgb(255, 160, 70)),
            Glyph(Recognizer.rawZigzag(), "Petir", Color.rgb(170, 220, 255)),
            Glyph(Recognizer.rawCircle(), "Es", Color.rgb(150, 230, 255))
        )
    }

    fun drawGlyph(
        canvas: Canvas, paint: Paint, raw: List<PointF>,
        gx: Float, gy: Float, r: Float, color: Int
    ) {
        // backdrop chip
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(120, 10, 10, 26)
        canvas.drawRoundRect(
            RectF(gx - r * 1.25f, gy - r * 1.25f, gx + r * 1.25f, gy + r * 1.25f),
            r * 0.35f, r * 0.35f, paint
        )
        val path = Path()
        for ((j, p) in raw.withIndex()) {
            val px = gx + (p.x - 0.5f) * r * 1.7f
            val py = gy + (p.y - 0.5f) * r * 1.7f
            if (j == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.11f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = color
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
    }
}

/** Standalone glyph row used inside the start panel. */
class GlyphView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(210, 215, 235)
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, dp(96f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = dp(24f)
        val gap = r * 2.9f
        val cx = width / 2f
        val gy = r * 1.45f
        for ((i, g) in GlyphDrawer.glyphs.withIndex()) {
            val gx = cx + (i - 1) * gap
            GlyphDrawer.drawGlyph(canvas, paint, g.raw, gx, gy, r, g.color)
            textPaint.textSize = dp(12f)
            canvas.drawText(g.label, gx, gy + r * 1.25f + dp(16f), textPaint)
        }
    }
}

/** Top HUD: HP / mana bars, score, wave, freeze timer, glyph guide. */
class HudView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD
        )
    }

    private var snap: Game.HudSnap? = null
    private var timeSec = 0f

    fun setSnapshot(s: Game.HudSnap) {
        snap = s
        timeSec += 0.09f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = snap ?: return
        val margin = dp(14f)
        val barW = width * 0.36f

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(11f)
        textPaint.color = Color.rgb(255, 180, 180)
        canvas.drawText("NYAWA", margin, margin + dp(10f), textPaint)
        drawBar(canvas, margin, margin + dp(14f), barW, s.hp / 100f, Color.rgb(90, 200, 110), false)

        textPaint.color = Color.rgb(170, 210, 255)
        canvas.drawText("MANA", margin, margin + dp(40f), textPaint)
        val flashing = s.manaFlash > 0f && (timeSec * 10f).toInt() % 2 == 0
        drawBar(canvas, margin, margin + dp(44f), barW, s.mana / 100f, Color.rgb(80, 150, 255), flashing)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.WHITE
        textPaint.textSize = dp(17f)
        canvas.drawText("Skor: ${s.score}", width - margin, margin + dp(16f), textPaint)
        textPaint.textSize = dp(13f)
        textPaint.color = Color.rgb(200, 200, 230)
        canvas.drawText("Gelombang ${s.wave}", width - margin, margin + dp(36f), textPaint)
        if (s.freezeLeft > 0f) {
            textPaint.color = Color.rgb(160, 235, 255)
            canvas.drawText("BEKU ${s.freezeLeft.toInt() + 1}", width - margin, margin + dp(54f), textPaint)
        }

        // glyph guide (centre)
        val r = dp(14f)
        val gap = r * 2.9f
        val cx = width / 2f
        val gy = margin + dp(58f) + r
        val costs = listOf(20, 40, 30)
        for ((i, g) in GlyphDrawer.glyphs.withIndex()) {
            val gx = cx + (i - 1) * gap
            GlyphDrawer.drawGlyph(canvas, paint, g.raw, gx, gy, r, g.color)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = dp(10f)
            textPaint.color = Color.rgb(210, 215, 235)
            canvas.drawText("${g.label} ${costs[i]}", gx, gy + r * 1.25f + dp(12f), textPaint)
        }
    }

    private fun drawBar(
        canvas: Canvas, x: Float, y: Float, w: Float,
        frac: Float, color: Int, flashRed: Boolean
    ) {
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(160, 8, 8, 20)
        canvas.drawRoundRect(RectF(x, y, x + w, y + dp(13f)), dp(6f), dp(6f), paint)
        val f = frac.coerceIn(0f, 1f)
        if (f > 0f) {
            paint.color = if (flashRed) Color.rgb(255, 60, 60) else color
            canvas.drawRoundRect(
                RectF(
                    x + dp(1.5f), y + dp(1.5f),
                    x + (w - dp(3f)) * f + dp(1.5f), y + dp(11.5f)
                ),
                dp(5f), dp(5f), paint
            )
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = Color.argb(140, 255, 255, 255)
        canvas.drawRoundRect(RectF(x, y, x + w, y + dp(13f)), dp(6f), dp(6f), paint)
        paint.style = Paint.Style.FILL
    }
}

/**
 * Transparent overlay that captures drawing gestures and renders the glowing
 * stroke trail. Sits above the GL view, below the panels.
 */
class OverlayView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = ArrayList<PointF>()
    private var drawing = false

    var inputEnabled = false
    var onStroke: ((List<PointF>) -> Unit)? = null

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!inputEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drawing = true
                stroke.clear()
                stroke.add(PointF(event.x, event.y))
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (drawing) {
                    val last = stroke.lastOrNull()
                    if (last == null || hypot(event.x - last.x, event.y - last.y) > dp(4f)) {
                        stroke.add(PointF(event.x, event.y))
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (drawing) {
                    drawing = false
                    if (stroke.size >= 4) onStroke?.invoke(ArrayList(stroke))
                    stroke.clear()
                    invalidate()
                }
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!drawing || stroke.size < 2) return
        val path = Path()
        path.moveTo(stroke[0].x, stroke[0].y)
        for (i in 1 until stroke.size) path.lineTo(stroke[i].x, stroke[i].y)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = Color.argb(110, 130, 200, 255)
        paint.strokeWidth = dp(9f)
        canvas.drawPath(path, paint)
        paint.color = Color.argb(235, 225, 245, 255)
        paint.strokeWidth = dp(3f)
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
    }
}
