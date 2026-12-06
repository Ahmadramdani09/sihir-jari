package com.aramxbt.sihirjari

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class GameView(context: Context) : View(context) {

    private enum class State { START, PLAYING, GAMEOVER }
    private enum class Kind(val hp: Int, val speed: Float, val size: Float, val damage: Int, val score: Int) {
        SMALL(1, 0.085f, 0.72f, 8, 10),
        MEDIUM(2, 0.062f, 1.0f, 12, 20),
        BRUTE(3, 0.044f, 1.45f, 20, 30)
    }

    private class Enemy(
        val kind: Kind,
        var xFrac: Float,
        var depth: Float,
        val speedMul: Float,
        val seed: Float
    ) {
        var hpLeft: Int = kind.hp
        var cx: Float = 0f   // screen centre x (recomputed each frame)
        var feetY: Float = 0f
        var bodyH: Float = 0f
    }

    private class Projectile(var x: Float, var y: Float, val target: Enemy) {
        var tx: Float = 0f
        var ty: Float = 0f
        var done: Boolean = false
    }

    private class Particle(
        var x: Float, var y: Float,
        var vx: Float, var vy: Float,
        var life: Float, val maxLife: Float,
        val color: Int, val size: Float
    )

    private class Bolt(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val seed: Int) {
        var ttl: Float = 0.18f
    }

    private class FloatText(var x: Float, var y: Float, val text: String, val color: Int) {
        var ttl: Float = 1.0f
    }

    // ---------- constants ----------
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val costFire = 20f
    private val costLightning = 40f
    private val costFreeze = 30f
    private val freezeDuration = 3f

    // ---------- state ----------
    private var state = State.START
    private var running = false
    private var lastFrameNanos = 0L

    private var viewW = 0f
    private var viewH = 0f
    private var horizonY = 0f
    private var groundY = 0f

    private var hp = 100f
    private var mana = 100f
    private var score = 0
    private var kills = 0
    private var wave = 1
    private var elapsed = 0f
    private var spawnTimer = 0f
    private var freezeLeft = 0f
    private var manaFlash = 0f
    private var screenFlash = 0f
    private var shake = 0f
    private var time = 0f

    private val enemies = ArrayList<Enemy>()
    private val projectiles = ArrayList<Projectile>()
    private val particles = ArrayList<Particle>()
    private val bolts = ArrayList<Bolt>()
    private val floatTexts = ArrayList<FloatText>()

    private val stroke = ArrayList<PointF>()
    private var drawing = false

    private var stars: List<PointF> = emptyList()

    private val prefs = context.getSharedPreferences("sihirjari", Context.MODE_PRIVATE)
    private var bestScore = prefs.getInt("best", 0)

    private val startBtn = RectF()
    private val againBtn = RectF()

    // ---------- paints ----------
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.BOLD)
    }
    private var skyShader: Shader? = null
    private var groundShader: Shader? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val dt = if (lastFrameNanos == 0L) 0.016f
            else min(0.05f, (frameTimeNanos - lastFrameNanos) / 1_000_000_000f)
            lastFrameNanos = frameTimeNanos
            update(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun resume() {
        if (running) return
        running = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun pause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewW = w.toFloat()
        viewH = h.toFloat()
        horizonY = viewH * 0.30f
        groundY = viewH * 0.88f
        skyShader = LinearGradient(
            0f, 0f, 0f, viewH,
            intArrayOf(Color.rgb(6, 8, 26), Color.rgb(13, 18, 48), Color.rgb(24, 20, 54)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        groundShader = LinearGradient(
            0f, horizonY, 0f, viewH,
            Color.rgb(16, 14, 34), Color.rgb(5, 5, 12), Shader.TileMode.CLAMP
        )
        val rnd = Random(1234)
        stars = List(70) { PointF(rnd.nextFloat() * viewW, rnd.nextFloat() * horizonY * 1.15f) }
    }

    // ---------- game flow ----------
    private fun startGame() {
        enemies.clear(); projectiles.clear(); particles.clear(); bolts.clear(); floatTexts.clear()
        stroke.clear(); drawing = false
        hp = 100f; mana = 100f; score = 0; kills = 0; wave = 1
        elapsed = 0f; spawnTimer = 0.4f; freezeLeft = 0f
        manaFlash = 0f; screenFlash = 0f; shake = 0f
        state = State.PLAYING
    }

    private fun gameOver() {
        state = State.GAMEOVER
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("best", bestScore).apply()
        }
    }

    // ---------- update ----------
    private fun update(dt: Float) {
        time += dt
        updateParticles(dt)
        updateFloatTexts(dt)
        if (screenFlash > 0f) screenFlash = max(0f, screenFlash - dt * 3.2f)
        if (manaFlash > 0f) manaFlash = max(0f, manaFlash - dt * 2.5f)
        if (shake > 0f) shake = max(0f, shake - dt * 2.2f)

        if (state != State.PLAYING) return
        elapsed += dt
        wave = 1 + (elapsed / 22f).toInt()
        mana = min(100f, mana + 6.5f * dt)
        if (freezeLeft > 0f) freezeLeft = max(0f, freezeLeft - dt)

        // spawning
        spawnTimer -= dt
        if (spawnTimer <= 0f) {
            spawnEnemy()
            val base = max(0.55f, 1.65f - wave * 0.11f)
            spawnTimer = base * Random.nextFloat().let { 0.75f + it * 0.5f }
        }

        // enemies advance
        val diffMul = 1f + (wave - 1) * 0.07f
        val freezeMul = if (freezeLeft > 0f) 0.10f else 1f
        val iter = enemies.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            e.depth += e.kind.speed * e.speedMul * diffMul * freezeMul * dt
            layoutEnemy(e)
            if (e.depth >= 1f) {
                iter.remove()
                damagePlayer(e)
            }
        }

        // projectiles (homing fireballs)
        val pIter = projectiles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            if (enemies.contains(p.target)) {
                p.tx = p.target.cx
                p.ty = p.target.feetY - p.target.bodyH * 0.55f
            }
            val dx = p.tx - p.x
            val dy = p.ty - p.y
            val dist = hypot(dx, dy)
            val step = dp(620f) * dt
            if (dist <= step + dp(6f)) {
                pIter.remove()
                burst(p.tx, p.ty, Color.rgb(255, 140, 40), 16, dp(3.2f))
                burst(p.tx, p.ty, Color.rgb(255, 205, 80), 8, dp(2.2f))
                if (enemies.contains(p.target)) hurtEnemy(p.target, 2)
            } else {
                p.x += dx / dist * step
                p.y += dy / dist * step
            }
        }

        // lightning visuals decay
        val bIter = bolts.iterator()
        while (bIter.hasNext()) {
            val b = bIter.next()
            b.ttl -= dt
            if (b.ttl <= 0f) bIter.remove()
        }
    }

    private fun layoutEnemy(e: Enemy) {
        val t = e.depth
        val scale = 0.20f + 0.95f * t * t * 0.6f + 0.35f * t
        e.cx = e.xFrac * viewW + sin((time * 1.7f + e.seed * 9f).toDouble()).toFloat() * dp(3f) * t
        e.feetY = horizonY + (groundY - horizonY) * (t * t * 0.35f + t * 0.65f)
        e.bodyH = dp(120f) * scale * e.kind.size
    }

    private fun spawnEnemy() {
        val roll = Random.nextFloat()
        val kind = when {
            wave >= 3 && roll < 0.16f -> Kind.BRUTE
            roll < 0.45f -> Kind.MEDIUM
            else -> Kind.SMALL
        }
        val e = Enemy(
            kind = kind,
            xFrac = 0.10f + Random.nextFloat() * 0.80f,
            depth = 0f,
            speedMul = 0.85f + Random.nextFloat() * 0.3f,
            seed = Random.nextFloat() * 10f
        )
        layoutEnemy(e)
        enemies.add(e)
    }

    private fun damagePlayer(e: Enemy) {
        hp -= e.kind.damage
        shake = 0.55f
        burst(e.cx, groundY - dp(10f), Color.rgb(230, 60, 60), 14, dp(3f))
        addFloatText(e.cx, groundY - dp(70f), "-${e.kind.damage}", Color.rgb(255, 110, 110))
        if (hp <= 0f) {
            hp = 0f
            gameOver()
        }
    }

    private fun hurtEnemy(e: Enemy, dmg: Int) {
        e.hpLeft -= dmg
        if (e.hpLeft <= 0 && enemies.remove(e)) {
            kills++
            score += e.kind.score
            burst(e.cx, e.feetY - e.bodyH * 0.5f, Color.rgb(190, 160, 255), 18, dp(3.4f))
            burst(e.cx, e.feetY - e.bodyH * 0.5f, Color.rgb(255, 255, 255), 6, dp(2f))
            addFloatText(e.cx, e.feetY - e.bodyH - dp(8f), "+${e.kind.score}", Color.rgb(255, 230, 130))
        }
    }

    private fun burst(x: Float, y: Float, color: Int, count: Int, size: Float) {
        for (i in 0 until count) {
            val a = Random.nextFloat() * Math.PI * 2.0
            val sp = dp(40f + Random.nextFloat() * 150f)
            particles.add(
                Particle(
                    x, y,
                    (cos(a) * sp).toFloat(), (sin(a) * sp).toFloat() - dp(30f),
                    0.45f + Random.nextFloat() * 0.4f, 0.85f,
                    color, size * (0.6f + Random.nextFloat() * 0.7f)
                )
            )
        }
    }

    private fun updateParticles(dt: Float) {
        val iter = particles.iterator()
        while (iter.hasNext()) {
            val p = iter.next()
            p.life -= dt
            if (p.life <= 0f) {
                iter.remove()
            } else {
                p.x += p.vx * dt
                p.y += p.vy * dt
                p.vy += dp(190f) * dt
            }
        }
    }

    private fun addFloatText(x: Float, y: Float, text: String, color: Int) {
        floatTexts.add(FloatText(x, y, text, color))
    }

    private fun updateFloatTexts(dt: Float) {
        val iter = floatTexts.iterator()
        while (iter.hasNext()) {
            val t = iter.next()
            t.ttl -= dt
            t.y -= dp(34f) * dt
            if (t.ttl <= 0f) iter.remove()
        }
    }

    // ---------- casting ----------
    private fun castStroke(raw: List<PointF>) {
        val spell = Recognizer.recognize(raw)
        val handX = viewW / 2f
        val handY = groundY + dp(26f)
        when (spell) {
            Spell.FIRE -> {
                if (!spendMana(costFire)) return
                val target = enemies.maxWithOrNull(compareBy({ it.depth }, { it.hpLeft }))
                addFloatText(handX, handY - dp(90f), "Bola Api!", Color.rgb(255, 170, 60))
                if (target != null) {
                    val p = Projectile(handX, handY - dp(20f), target)
                    p.tx = target.cx; p.ty = target.feetY - target.bodyH * 0.55f
                    projectiles.add(p)
                } else {
                    burst(handX, handY - dp(60f), Color.rgb(255, 140, 40), 8, dp(2.6f))
                }
            }
            Spell.LIGHTNING -> {
                if (!spendMana(costLightning)) return
                addFloatText(handX, handY - dp(90f), "Sambaran Petir!", Color.rgb(170, 220, 255))
                screenFlash = 0.85f
                val snapshot = ArrayList(enemies)
                for (e in snapshot) {
                    bolts.add(Bolt(e.cx + dp(-8f + Random.nextFloat() * 16f), 0f, e.cx, e.feetY - e.bodyH * 0.6f, Random.nextInt()))
                    burst(e.cx, e.feetY - e.bodyH * 0.6f, Color.rgb(180, 225, 255), 7, dp(2.4f))
                }
                for (e in snapshot) hurtEnemy(e, 1)
            }
            Spell.FREEZE -> {
                if (!spendMana(costFreeze)) return
                addFloatText(handX, handY - dp(90f), "Beku Es!", Color.rgb(160, 235, 255))
                freezeLeft = freezeDuration
                for (e in enemies) burst(e.cx, e.feetY - e.bodyH * 0.5f, Color.rgb(170, 230, 255), 5, dp(2.2f))
            }
            null -> {
                // fizzle: grey puff + "?"
                burst(handX, handY - dp(50f), Color.rgb(150, 150, 160), 7, dp(2.6f))
                addFloatText(handX, handY - dp(80f), "?", Color.rgb(200, 200, 210))
            }
        }
    }

    private fun spendMana(cost: Float): Boolean {
        if (mana < cost) {
            manaFlash = 1f
            addFloatText(viewW / 2f, groundY + dp(26f) - dp(80f), "Mana kurang!", Color.rgb(255, 120, 120))
            return false
        }
        mana -= cost
        return true
    }

    // ---------- drawing ----------
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        if (shake > 0f) {
            val m = dp(7f) * shake
            canvas.translate((Random.nextFloat() - 0.5f) * 2 * m, (Random.nextFloat() - 0.5f) * 2 * m)
        }
        drawBackground(canvas)
        // enemies sorted far -> near so nearer ones overlap
        for (e in enemies.sortedBy { it.depth }) drawEnemy(canvas, e)
        drawPlayer(canvas)
        drawProjectiles(canvas)
        drawBolts(canvas)
        drawParticles(canvas)
        drawStroke(canvas)
        drawFloatTexts(canvas)
        if (screenFlash > 0f) {
            paint.style = Paint.Style.FILL
            paint.color = Color.argb((110 * screenFlash).toInt(), 220, 235, 255)
            canvas.drawRect(0f, 0f, viewW, viewH, paint)
        }
        when (state) {
            State.PLAYING -> drawHud(canvas)
            State.START -> drawStartPanel(canvas)
            State.GAMEOVER -> { drawHud(canvas); drawGameOverPanel(canvas) }
        }
        canvas.restore()
    }

    private fun drawBackground(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.shader = skyShader
        canvas.drawRect(0f, 0f, viewW, viewH, paint)
        paint.shader = groundShader
        canvas.drawRect(0f, horizonY, viewW, viewH, paint)
        paint.shader = null

        // stars (twinkle)
        paint.color = Color.WHITE
        for ((i, s) in stars.withIndex()) {
            val tw = 0.45f + 0.55f * (0.5f + 0.5f * sin((time * 1.3f + i * 1.7f).toDouble())).toFloat()
            paint.alpha = (200 * tw).toInt()
            canvas.drawCircle(s.x, s.y, dp(1.4f), paint)
        }
        paint.alpha = 255
        // moon
        paint.color = Color.rgb(232, 234, 205)
        canvas.drawCircle(viewW * 0.84f, viewH * 0.10f, dp(24f), paint)
        paint.color = Color.argb(46, 232, 234, 205)
        canvas.drawCircle(viewW * 0.84f, viewH * 0.10f, dp(34f), paint)
        // horizon mist
        paint.color = Color.argb(36, 160, 170, 220)
        canvas.drawRect(0f, horizonY - dp(3f), viewW, horizonY + dp(5f), paint)
        // player line
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2f)
        paint.color = Color.argb(150, 120, 200, 255)
        canvas.drawLine(0f, groundY, viewW, groundY, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawEnemy(canvas: Canvas, e: Enemy) {
        val frozen = freezeLeft > 0f
        val h = e.bodyH
        val wBody = h * 0.52f
        val cx = e.cx
        val feet = e.feetY
        val walk = sin((time * 7f + e.seed * 13f).toDouble()).toFloat()
        val legSwing = if (frozen) 0f else walk * h * 0.10f
        val bob = if (frozen) 0f else kotlin.math.abs(cos((time * 7f + e.seed * 13f).toDouble())).toFloat() * h * 0.03f
        val hipY = feet - h * 0.42f - bob
        val headR = h * 0.17f
        val headY = feet - h * 0.86f - bob

        val bodyColor = when {
            frozen -> Color.rgb(126, 178, 199)
            e.kind == Kind.BRUTE -> Color.rgb(26, 20, 34)
            e.kind == Kind.MEDIUM -> Color.rgb(20, 24, 38)
            else -> Color.rgb(16, 20, 30)
        }
        val rimColor = if (frozen) Color.rgb(200, 240, 255) else Color.rgb(64, 60, 96)

        // shadow
        paint.color = Color.argb(90, 0, 0, 0)
        canvas.drawOval(RectF(cx - wBody * 0.55f, feet - dp(3f), cx + wBody * 0.55f, feet + dp(4f)), paint)

        // legs
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = h * 0.075f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = bodyColor
        canvas.drawLine(cx - wBody * 0.18f, hipY, cx - wBody * 0.22f + legSwing, feet, paint)
        canvas.drawLine(cx + wBody * 0.18f, hipY, cx + wBody * 0.22f - legSwing, feet, paint)

        // arms (reaching forward = down toward player)
        val armSwing = if (frozen) 0f else walk * h * 0.05f
        canvas.drawLine(cx - wBody * 0.42f, hipY - h * 0.26f, cx - wBody * 0.62f, hipY + h * 0.08f + armSwing, paint)
        canvas.drawLine(cx + wBody * 0.42f, hipY - h * 0.26f, cx + wBody * 0.62f, hipY + h * 0.08f - armSwing, paint)

        // body
        paint.style = Paint.Style.FILL
        paint.color = bodyColor
        canvas.drawOval(RectF(cx - wBody / 2, hipY - h * 0.34f, cx + wBody / 2, hipY + h * 0.10f), paint)
        paint.color = rimColor
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.2f)
        canvas.drawOval(RectF(cx - wBody / 2, hipY - h * 0.34f, cx + wBody / 2, hipY + h * 0.10f), paint)

        // head
        paint.style = Paint.Style.FILL
        paint.color = bodyColor
        canvas.drawCircle(cx, headY, headR, paint)
        // horns for medium / brute
        if (e.kind != Kind.SMALL) {
            val horn = Path()
            horn.moveTo(cx - headR * 0.8f, headY - headR * 0.5f)
            horn.lineTo(cx - headR * 1.25f, headY - headR * 1.25f)
            horn.lineTo(cx - headR * 0.25f, headY - headR * 0.85f)
            horn.close()
            horn.moveTo(cx + headR * 0.8f, headY - headR * 0.5f)
            horn.lineTo(cx + headR * 1.25f, headY - headR * 1.25f)
            horn.lineTo(cx + headR * 0.25f, headY - headR * 0.85f)
            horn.close()
            paint.color = if (frozen) Color.rgb(200, 240, 255) else Color.rgb(96, 90, 130)
            canvas.drawPath(horn, paint)
        }
        // glowing eyes
        val eyeColor = when {
            frozen -> Color.rgb(190, 240, 255)
            e.kind == Kind.BRUTE -> Color.rgb(255, 70, 60)
            e.kind == Kind.MEDIUM -> Color.rgb(255, 170, 40)
            else -> Color.rgb(255, 230, 90)
        }
        val eyeR = headR * 0.16f
        val eyeDx = headR * 0.38f
        val eyeY = headY - headR * 0.05f
        paint.color = eyeColor
        paint.alpha = 70
        canvas.drawCircle(cx - eyeDx, eyeY, eyeR * 2.1f, paint)
        canvas.drawCircle(cx + eyeDx, eyeY, eyeR * 2.1f, paint)
        paint.alpha = 255
        canvas.drawCircle(cx - eyeDx, eyeY, eyeR, paint)
        canvas.drawCircle(cx + eyeDx, eyeY, eyeR, paint)

        // hp pips for multi-hp enemies
        if (e.kind.hp > 1) {
            val pipW = dp(9f)
            val totalW = pipW * e.kind.hp + dp(3f) * (e.kind.hp - 1)
            var px = cx - totalW / 2
            val py = headY - headR * 1.7f
            for (i in 0 until e.kind.hp) {
                paint.color = if (i < e.hpLeft) Color.rgb(255, 110, 110) else Color.argb(90, 255, 255, 255)
                canvas.drawRoundRect(RectF(px, py, px + pipW, py + dp(4f)), dp(2f), dp(2f), paint)
                px += pipW + dp(3f)
            }
        }
        paint.alpha = 255
    }

    private fun drawPlayer(canvas: Canvas) {
        val cx = viewW / 2f
        val base = viewH
        val robeTop = groundY + dp(2f)
        // robe
        val robe = Path()
        robe.moveTo(cx - dp(34f), base)
        robe.lineTo(cx - dp(13f), robeTop + dp(16f))
        robe.lineTo(cx + dp(13f), robeTop + dp(16f))
        robe.lineTo(cx + dp(34f), base)
        robe.close()
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(38, 30, 74)
        canvas.drawPath(robe, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.5f)
        paint.color = Color.rgb(120, 110, 200)
        canvas.drawPath(robe, paint)
        // hood / head
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(38, 30, 74)
        canvas.drawCircle(cx, robeTop + dp(8f), dp(13f), paint)
        paint.color = Color.rgb(255, 214, 150)
        canvas.drawCircle(cx, robeTop + dp(11f), dp(7.5f), paint)
        // wand arm toward casting hand point
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(3.5f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Color.rgb(110, 78, 46)
        canvas.drawLine(cx + dp(10f), robeTop + dp(22f), cx + dp(24f), robeTop + dp(4f), paint)
        // wand tip glow
        val pulse = 0.7f + 0.3f * sin((time * 3.2f).toDouble()).toFloat()
        paint.color = Color.argb((90 * pulse).toInt(), 140, 220, 255)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx + dp(24f), robeTop + dp(4f), dp(9f), paint)
        paint.color = Color.rgb(190, 235, 255)
        canvas.drawCircle(cx + dp(24f), robeTop + dp(4f), dp(3.2f), paint)
    }

    private fun drawProjectiles(canvas: Canvas) {
        for (p in projectiles) {
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(90, 255, 130, 40)
            canvas.drawCircle(p.x, p.y, dp(13f), paint)
            paint.color = Color.argb(160, 255, 170, 60)
            canvas.drawCircle(p.x, p.y, dp(8.5f), paint)
            paint.color = Color.rgb(255, 225, 150)
            canvas.drawCircle(p.x, p.y, dp(4.5f), paint)
        }
    }

    private fun drawBolts(canvas: Canvas) {
        if (bolts.isEmpty()) return
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        for (b in bolts) {
            val alpha = (b.ttl / 0.18f).coerceIn(0f, 1f)
            val rnd = Random(b.seed)
            val segs = 6
            val path = Path()
            path.moveTo(b.x1, b.y1)
            for (i in 1 until segs) {
                val t = i.toFloat() / segs
                val jitter = (rnd.nextFloat() - 0.5f) * dp(26f) * (1f - t * 0.5f)
                path.lineTo(b.x1 + (b.x2 - b.x1) * t + jitter, b.y1 + (b.y2 - b.y1) * t)
            }
            path.lineTo(b.x2, b.y2)
            paint.color = Color.argb((90 * alpha).toInt(), 150, 210, 255)
            paint.strokeWidth = dp(7f)
            canvas.drawPath(path, paint)
            paint.color = Color.argb((235 * alpha).toInt(), 240, 250, 255)
            paint.strokeWidth = dp(2.4f)
            canvas.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
    }

    private fun drawParticles(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        for (p in particles) {
            val a = (p.life / p.maxLife).coerceIn(0f, 1f)
            paint.color = p.color
            paint.alpha = (255 * a).toInt()
            canvas.drawCircle(p.x, p.y, p.size, paint)
        }
        paint.alpha = 255
    }

    private fun drawStroke(canvas: Canvas) {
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

    private fun drawFloatTexts(canvas: Canvas) {
        textPaint.textAlign = Paint.Align.CENTER
        for (t in floatTexts) {
            val a = t.ttl.coerceIn(0f, 1f)
            textPaint.textSize = dp(19f)
            textPaint.color = t.color
            textPaint.alpha = (255 * a).toInt()
            canvas.drawText(t.text, t.x, t.y, textPaint)
        }
        textPaint.alpha = 255
    }

    // ---------- HUD & panels ----------
    private fun drawBar(canvas: Canvas, x: Float, y: Float, w: Float, frac: Float, color: Int, flashRed: Boolean) {
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(160, 8, 8, 20)
        canvas.drawRoundRect(RectF(x, y, x + w, y + dp(13f)), dp(6f), dp(6f), paint)
        if (frac > 0f) {
            paint.color = if (flashRed) Color.rgb(255, 60, 60) else color
            canvas.drawRoundRect(RectF(x + dp(1.5f), y + dp(1.5f), x + (w - dp(3f)) * frac + dp(1.5f), y + dp(11.5f)), dp(5f), dp(5f), paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1f)
        paint.color = Color.argb(140, 255, 255, 255)
        canvas.drawRoundRect(RectF(x, y, x + w, y + dp(13f)), dp(6f), dp(6f), paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawHud(canvas: Canvas) {
        val margin = dp(14f)
        val barW = viewW * 0.36f
        // labels
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = dp(11f)
        textPaint.color = Color.rgb(255, 180, 180)
        canvas.drawText("NYAWA", margin, margin + dp(10f), textPaint)
        drawBar(canvas, margin, margin + dp(14f), barW, hp / 100f, Color.rgb(90, 200, 110), false)
        textPaint.color = Color.rgb(170, 210, 255)
        canvas.drawText("MANA", margin, margin + dp(40f), textPaint)
        val flashing = manaFlash > 0f && (time * 10f).toInt() % 2 == 0
        drawBar(canvas, margin, margin + dp(44f), barW, mana / 100f, Color.rgb(80, 150, 255), flashing)

        // score / wave
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.WHITE
        textPaint.textSize = dp(17f)
        canvas.drawText("Skor: $score", viewW - margin, margin + dp(16f), textPaint)
        textPaint.textSize = dp(13f)
        textPaint.color = Color.rgb(200, 200, 230)
        canvas.drawText("Gelombang $wave", viewW - margin, margin + dp(36f), textPaint)
        if (freezeLeft > 0f) {
            textPaint.color = Color.rgb(160, 235, 255)
            canvas.drawText("BEKU ${freezeLeft.toInt() + 1}", viewW - margin, margin + dp(54f), textPaint)
        }

        drawGuide(canvas, viewW / 2f, margin + dp(58f), dp(14f), showCost = true)
    }

    /** Draws the three spell glyphs (triangle / circle / zigzag) centred at cx. */
    private fun drawGuide(canvas: Canvas, cx: Float, top: Float, r: Float, showCost: Boolean) {
        val gap = r * 2.9f
        val glyphs = listOf(
            Triple(Recognizer.rawTriangle(), "Api", costFire.toInt()),
            Triple(Recognizer.rawZigzag(), "Petir", costLightning.toInt()),
            Triple(Recognizer.rawCircle(), "Es", costFreeze.toInt())
        )
        val colors = listOf(
            Color.rgb(255, 160, 70), Color.rgb(170, 220, 255), Color.rgb(150, 230, 255)
        )
        for ((i, g) in glyphs.withIndex()) {
            val gx = cx + (i - 1) * gap
            val gy = top + r
            // backdrop chip
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(120, 10, 10, 26)
            canvas.drawRoundRect(RectF(gx - r * 1.25f, gy - r * 1.25f, gx + r * 1.25f, gy + r * 1.25f), dp(7f), dp(7f), paint)
            // glyph polyline
            val path = Path()
            val raw = g.first
            for ((j, p) in raw.withIndex()) {
                val px = gx + (p.x - 0.5f) * r * 1.7f
                val py = gy + (p.y - 0.5f) * r * 1.7f
                if (j == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2.2f)
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = colors[i]
            canvas.drawPath(path, paint)
            if (showCost) {
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.textSize = dp(10f)
                textPaint.color = Color.rgb(210, 215, 235)
                canvas.drawText("${g.second} ${g.third}", gx, gy + r * 1.25f + dp(12f), textPaint)
            }
        }
        paint.style = Paint.Style.FILL
    }

    private fun drawPanelBox(canvas: Canvas, box: RectF) {
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(226, 12, 14, 34)
        canvas.drawRoundRect(box, dp(18f), dp(18f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.6f)
        paint.color = Color.rgb(110, 120, 210)
        canvas.drawRoundRect(box, dp(18f), dp(18f), paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawButton(canvas: Canvas, rect: RectF, label: String) {
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(88, 60, 200)
        canvas.drawRoundRect(rect, dp(12f), dp(12f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1.4f)
        paint.color = Color.rgb(190, 180, 255)
        canvas.drawRoundRect(rect, dp(12f), dp(12f), paint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = dp(19f)
        textPaint.color = Color.WHITE
        val ty = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, rect.centerX(), ty, textPaint)
        paint.style = Paint.Style.FILL
    }

    private fun drawStartPanel(canvas: Canvas) {
        val bw = viewW * 0.86f
        val bh = viewH * 0.58f
        val box = RectF((viewW - bw) / 2, (viewH - bh) / 2 - dp(20f), (viewW + bw) / 2, (viewH + bh) / 2 - dp(20f))
        drawPanelBox(canvas, box)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.rgb(255, 215, 110)
        textPaint.textSize = dp(34f)
        canvas.drawText("SIHIR JARI", viewW / 2f, box.top + dp(52f), textPaint)

        textPaint.color = Color.rgb(225, 228, 245)
        textPaint.textSize = dp(16f)
        canvas.drawText("Gambar simbol untuk menyerang!", viewW / 2f, box.top + dp(84f), textPaint)
        textPaint.textSize = dp(13.5f)
        textPaint.color = Color.rgb(180, 185, 210)
        canvas.drawText("Monster mendekat dari kegelapan.", viewW / 2f, box.top + dp(108f), textPaint)
        canvas.drawText("Jangan biarkan mereka melewati garismu!", viewW / 2f, box.top + dp(128f), textPaint)

        drawGuide(canvas, viewW / 2f, box.top + dp(146f), dp(24f), showCost = false)

        textPaint.textSize = dp(13f)
        textPaint.color = Color.rgb(255, 190, 120)
        canvas.drawText("Segitiga = Bola Api (20 mana)", viewW / 2f, box.top + dp(216f), textPaint)
        textPaint.color = Color.rgb(190, 225, 255)
        canvas.drawText("Zigzag = Sambaran Petir (40 mana)", viewW / 2f, box.top + dp(238f), textPaint)
        textPaint.color = Color.rgb(170, 240, 255)
        canvas.drawText("Lingkaran = Beku Es (30 mana)", viewW / 2f, box.top + dp(260f), textPaint)

        if (bestScore > 0) {
            textPaint.color = Color.rgb(255, 230, 140)
            textPaint.textSize = dp(14f)
            canvas.drawText("Skor terbaik: $bestScore", viewW / 2f, box.top + dp(288f), textPaint)
        }

        startBtn.set(viewW / 2f - dp(80f), box.bottom - dp(66f), viewW / 2f + dp(80f), box.bottom - dp(18f))
        drawButton(canvas, startBtn, "MULAI")
    }

    private fun drawGameOverPanel(canvas: Canvas) {
        val bw = viewW * 0.82f
        val bh = viewH * 0.40f
        val box = RectF((viewW - bw) / 2, (viewH - bh) / 2, (viewW + bw) / 2, (viewH + bh) / 2)
        drawPanelBox(canvas, box)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.rgb(255, 120, 120)
        textPaint.textSize = dp(30f)
        canvas.drawText("SELESAI!", viewW / 2f, box.top + dp(52f), textPaint)

        textPaint.color = Color.WHITE
        textPaint.textSize = dp(20f)
        canvas.drawText("Skor: $score", viewW / 2f, box.top + dp(96f), textPaint)
        textPaint.textSize = dp(15f)
        textPaint.color = Color.rgb(200, 205, 230)
        canvas.drawText("Monster dikalahkan: $kills", viewW / 2f, box.top + dp(124f), textPaint)
        canvas.drawText("Sampai gelombang: $wave", viewW / 2f, box.top + dp(146f), textPaint)
        textPaint.color = Color.rgb(255, 230, 140)
        canvas.drawText("Skor terbaik: $bestScore", viewW / 2f, box.top + dp(174f), textPaint)

        againBtn.set(viewW / 2f - dp(85f), box.bottom - dp(64f), viewW / 2f + dp(85f), box.bottom - dp(18f))
        drawButton(canvas, againBtn, "MAIN LAGI")
    }

    // ---------- touch ----------
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                when (state) {
                    State.START -> if (startBtn.contains(x, y)) startGame()
                    State.GAMEOVER -> if (againBtn.contains(x, y)) startGame()
                    State.PLAYING -> {
                        drawing = true
                        stroke.clear()
                        stroke.add(PointF(x, y))
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (state == State.PLAYING && drawing) {
                    val x = event.x
                    val y = event.y
                    val last = stroke.lastOrNull()
                    if (last == null || hypot(x - last.x, y - last.y) > dp(4f)) {
                        stroke.add(PointF(x, y))
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (state == State.PLAYING && drawing) {
                    drawing = false
                    if (stroke.size >= 4) castStroke(ArrayList(stroke))
                    stroke.clear()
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
}
