package com.aramxbt.sihirjari

import android.content.Context
import android.graphics.PointF
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

enum class GameState { START, PLAYING, GAMEOVER }

sealed class GameEvent {
    data class CastText(val text: String, val r: Float, val g: Float, val b: Float) : GameEvent()
    object PlayerDamaged : GameEvent()
    // sound-only events (consumed by SoundManager in MainActivity)
    object CastFire : GameEvent()
    object CastLightning : GameEvent()
    object CastFreeze : GameEvent()
    object Hit : GameEvent()
    object EnemyDie : GameEvent()
    data class Fizzle(val lowPitch: Boolean) : GameEvent()
    object WaveUp : GameEvent()
    object GameOver : GameEvent()
}

/**
 * Pure game logic for the 3D version. Same rules as the 2D v1, but entities
 * live in world coordinates: enemies spawn at z = [Z_FAR] and walk toward the
 * defence line at z = [Z_NEAR]; x comes from the v1 lane fraction.
 *
 * Threading: all mutable state is guarded by [lock]. The renderer calls
 * [update] and then reads snapshots while holding [lock] (update itself also
 * synchronizes, so UI-thread calls like [startGame] are safe too).
 */
class Game(context: Context) {

    enum class Kind(val hp: Int, val speed: Float, val size: Float, val damage: Int, val score: Int) {
        SMALL(1, 0.085f, 0.72f, 8, 10),
        MEDIUM(2, 0.062f, 1.0f, 12, 20),
        BRUTE(3, 0.044f, 1.45f, 20, 30)
    }

    class Enemy(val kind: Kind, val xFrac: Float, val speedMul: Float, val seed: Float) {
        var depth = 0f
        var hpLeft = kind.hp
        var x = 0f
        var z = Z_FAR
        var flash = 0f
    }

    class Projectile(var x: Float, var y: Float, var z: Float, val target: Enemy?) {
        var tx = x
        var ty = y
        var tz = z
    }

    class Particle(
        var x: Float, var y: Float, var z: Float,
        var vx: Float, var vy: Float, var vz: Float,
        var life: Float, val maxLife: Float,
        val r: Float, val g: Float, val b: Float, val size: Float
    )

    class Bolt(val x: Float, val y: Float, val z: Float, val seed: Int) {
        var ttl = 0.18f
    }

    // Immutable per-frame snapshots for the renderer / HUD.
    data class EnemySnap(
        val kind: Kind, val x: Float, val z: Float, val scale: Float,
        val phase: Float, val frozen: Boolean, val flash01: Float, val hpLeft: Int
    )

    data class ProjSnap(val x: Float, val y: Float, val z: Float)
    data class ParticleSnap(
        val x: Float, val y: Float, val z: Float,
        val r: Float, val g: Float, val b: Float, val a: Float, val size: Float
    )

    data class BoltSnap(val x: Float, val y: Float, val z: Float, val seed: Int, val alpha: Float)
    data class HudSnap(
        val hp: Float, val mana: Float, val score: Int, val wave: Int,
        val freezeLeft: Float, val manaFlash: Float, val state: GameState,
        val kills: Int, val bestScore: Int
    )

    data class WorldSnap(
        val enemies: List<EnemySnap>,
        val projectiles: List<ProjSnap>,
        val particles: List<ParticleSnap>,
        val bolts: List<BoltSnap>,
        val shake: Float,
        val screenFlash: Float,
        val freezeLeft: Float,
        val time: Float
    )

    companion object {
        const val Z_FAR = -58f
        const val Z_NEAR = -2.4f
        const val FLASH_TIME = 0.14f
        const val SCALE = 1.15f
    }

    val lock = Any()

    /**
     * tan(horizontal half-FOV): visible half-width at distance d is d * this.
     * Set by the renderer from the projection matrix; default suits portrait.
     * Enemies keep a roughly constant screen-x (like v1) by scaling their
     * world x with distance, so they can never approach off-screen.
     */
    @Volatile
    var viewHalfWidthFactor = 0.32f

    private val costFire = 20f
    private val costLightning = 40f
    private val costFreeze = 30f
    private val freezeDuration = 3f

    var state = GameState.START
        private set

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
    private val strokeQueue = ArrayList<List<PointF>>()
    private val events = ArrayList<GameEvent>()

    private val prefs = context.getSharedPreferences("sihirjari", Context.MODE_PRIVATE)
    private var bestScore = prefs.getInt("best", 0)

    fun startGame() {
        synchronized(lock) {
            enemies.clear(); projectiles.clear(); particles.clear(); bolts.clear()
            strokeQueue.clear()
            hp = 100f; mana = 100f; score = 0; kills = 0; wave = 1
            elapsed = 0f; spawnTimer = 0.4f; freezeLeft = 0f
            manaFlash = 0f; screenFlash = 0f; shake = 0f
            state = GameState.PLAYING
        }
    }

    fun queueStroke(points: List<PointF>) {
        synchronized(lock) { strokeQueue.add(points) }
    }

    private fun gameOver() {
        state = GameState.GAMEOVER
        events.add(GameEvent.GameOver)
        if (score > bestScore) {
            bestScore = score
            prefs.edit().putInt("best", bestScore).apply()
        }
    }

    /** Chest height of an enemy in world units (aim point for spells). */
    private fun chestY(e: Enemy) = 1.32f * e.kind.size * SCALE
    private fun scaleOf(e: Enemy) = e.kind.size * SCALE

    fun update(dt: Float) {
        synchronized(lock) {
            time += dt
            if (screenFlash > 0f) screenFlash = max(0f, screenFlash - dt * 3.2f)
            if (manaFlash > 0f) manaFlash = max(0f, manaFlash - dt * 2.5f)
            if (shake > 0f) shake = max(0f, shake - dt * 2.2f)
            updateParticles(dt)

            // bolts always decay (visual only)
            val bIter = bolts.iterator()
            while (bIter.hasNext()) {
                val b = bIter.next()
                b.ttl -= dt
                if (b.ttl <= 0f) bIter.remove()
            }
            for (e in enemies) if (e.flash > 0f) e.flash = max(0f, e.flash - dt)

            if (state != GameState.PLAYING) {
                strokeQueue.clear()
                return
            }

            // queued strokes from the UI thread
            if (strokeQueue.isNotEmpty()) {
                val pending = ArrayList(strokeQueue)
                strokeQueue.clear()
                for (s in pending) castStroke(s)
            }

            elapsed += dt
            val newWave = 1 + (elapsed / 22f).toInt()
            if (newWave > wave) events.add(GameEvent.WaveUp)
            wave = newWave
            mana = min(100f, mana + 6.5f * dt)
            if (freezeLeft > 0f) freezeLeft = max(0f, freezeLeft - dt)

            // spawning (same cadence as v1)
            spawnTimer -= dt
            if (spawnTimer <= 0f) {
                spawnEnemy()
                val base = max(0.55f, 1.65f - wave * 0.11f)
                spawnTimer = base * (0.75f + Random.nextFloat() * 0.5f)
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
                    if (state != GameState.PLAYING) break
                }
            }

            // homing fireballs
            val pIter = projectiles.iterator()
            while (pIter.hasNext()) {
                val p = pIter.next()
                val t = p.target
                if (t != null && enemies.contains(t)) {
                    p.tx = t.x; p.ty = chestY(t); p.tz = t.z
                }
                val dx = p.tx - p.x
                val dy = p.ty - p.y
                val dz = p.tz - p.z
                val dist = hypot(hypot(dx, dy), dz)
                val step = 30f * dt
                if (dist <= step + 0.35f) {
                    pIter.remove()
                    burst(p.tx, p.ty, p.tz, 1.0f, 0.55f, 0.16f, 16, 0.15f)
                    burst(p.tx, p.ty, p.tz, 1.0f, 0.80f, 0.31f, 8, 0.11f)
                    if (t != null && enemies.contains(t)) {
                        events.add(GameEvent.Hit)
                        hurtEnemy(t, 2)
                    }
                } else if (dist > 1e-4f) {
                    p.x += dx / dist * step
                    p.y += dy / dist * step
                    p.z += dz / dist * step
                }
            }
        }
    }

    private fun layoutEnemy(e: Enemy) {
        e.z = Z_FAR + (Z_NEAR - Z_FAR) * e.depth
        val dist = 0.6f - e.z // camera sits at z = 0.6
        val maxX = dist * viewHalfWidthFactor * 0.80f
        e.x = (e.xFrac - 0.5f) * 2f * maxX +
            sin((time * 1.7f + e.seed * 9f).toDouble()).toFloat() * 0.12f * e.depth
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
            speedMul = 0.85f + Random.nextFloat() * 0.3f,
            seed = Random.nextFloat() * 10f
        )
        layoutEnemy(e)
        enemies.add(e)
    }

    private fun damagePlayer(e: Enemy) {
        hp -= e.kind.damage
        shake = 0.55f
        burst(e.x, 0.5f, Z_NEAR, 0.90f, 0.24f, 0.24f, 14, 0.14f)
        events.add(GameEvent.PlayerDamaged)
        if (hp <= 0f) {
            hp = 0f
            gameOver()
        }
    }

    private fun hurtEnemy(e: Enemy, dmg: Int) {
        e.hpLeft -= dmg
        e.flash = FLASH_TIME
        if (e.hpLeft <= 0 && enemies.remove(e)) {
            kills++
            score += e.kind.score
            events.add(GameEvent.EnemyDie)
            burst(e.x, chestY(e), e.z, 0.75f, 0.63f, 1.0f, 18, 0.15f)
            burst(e.x, chestY(e), e.z, 1.0f, 1.0f, 1.0f, 6, 0.10f)
        }
    }

    private fun burst(
        x: Float, y: Float, z: Float,
        r: Float, g: Float, b: Float, count: Int, size: Float
    ) {
        for (i in 0 until count) {
            val a = Random.nextFloat() * Math.PI * 2.0
            val up = Random.nextFloat() * 2.4f
            val sp = 1.2f + Random.nextFloat() * 3.6f
            val life = 0.45f + Random.nextFloat() * 0.4f
            particles.add(
                Particle(
                    x, y, z,
                    (kotlin.math.cos(a) * sp).toFloat(), up, (sin(a) * sp).toFloat(),
                    life, life, r, g, b,
                    size * (0.6f + Random.nextFloat() * 0.7f)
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
                p.z += p.vz * dt
                p.vy -= 6.0f * dt
                if (p.y < 0.03f) { p.y = 0.03f; p.vy = 0f }
            }
        }
    }

    // ---------- casting ----------
    private fun castStroke(raw: List<PointF>) {
        val spell = Recognizer.recognize(raw)
        when (spell) {
            Spell.FIRE -> {
                if (!spendMana(costFire)) return
                events.add(GameEvent.CastFire)
                events.add(GameEvent.CastText("Bola Api!", 1.0f, 0.67f, 0.24f))
                val target = enemies.maxWithOrNull(compareBy({ it.depth }, { it.hpLeft }))
                if (target != null) {
                    val p = Projectile(0f, 1.45f, -0.6f, target)
                    p.tx = target.x; p.ty = chestY(target); p.tz = target.z
                    projectiles.add(p)
                } else {
                    burst(0f, 1.6f, -3f, 1.0f, 0.55f, 0.16f, 8, 0.12f)
                }
            }
            Spell.LIGHTNING -> {
                if (!spendMana(costLightning)) return
                events.add(GameEvent.CastLightning)
                events.add(GameEvent.CastText("Sambaran Petir!", 0.67f, 0.86f, 1.0f))
                screenFlash = 0.85f
                val snapshot = ArrayList(enemies)
                for (e in snapshot) {
                    bolts.add(Bolt(e.x, chestY(e), e.z, Random.nextInt()))
                    burst(e.x, chestY(e), e.z, 0.71f, 0.88f, 1.0f, 7, 0.11f)
                }
                for (e in snapshot) hurtEnemy(e, 1)
            }
            Spell.FREEZE -> {
                if (!spendMana(costFreeze)) return
                events.add(GameEvent.CastFreeze)
                events.add(GameEvent.CastText("Beku Es!", 0.63f, 0.92f, 1.0f))
                freezeLeft = freezeDuration
                for (e in enemies) burst(e.x, chestY(e), e.z, 0.67f, 0.90f, 1.0f, 5, 0.10f)
            }
            null -> {
                burst(0f, 1.7f, -2.6f, 0.59f, 0.59f, 0.63f, 7, 0.11f)
                events.add(GameEvent.Fizzle(false))
                events.add(GameEvent.CastText("?", 0.78f, 0.78f, 0.82f))
            }
        }
    }

    private fun spendMana(cost: Float): Boolean {
        if (mana < cost) {
            manaFlash = 1f
            events.add(GameEvent.Fizzle(true))
            events.add(GameEvent.CastText("Mana kurang!", 1.0f, 0.47f, 0.47f))
            return false
        }
        mana -= cost
        return true
    }

    // ---------- snapshots ----------
    fun worldSnapshot(): WorldSnap {
        synchronized(lock) {
            val frozen = freezeLeft > 0f
            val es = enemies.map { e ->
                EnemySnap(
                    kind = e.kind, x = e.x, z = e.z, scale = scaleOf(e),
                    phase = time * 7f + e.seed * 13f,
                    frozen = frozen,
                    flash01 = if (FLASH_TIME > 0f) e.flash / FLASH_TIME else 0f,
                    hpLeft = e.hpLeft
                )
            }
            val ps = projectiles.map { ProjSnap(it.x, it.y, it.z) }
            val pts = particles.map { p ->
                ParticleSnap(
                    p.x, p.y, p.z, p.r, p.g, p.b,
                    (p.life / p.maxLife).coerceIn(0f, 1f), p.size
                )
            }
            val bs = bolts.map { b ->
                BoltSnap(b.x, b.y, b.z, b.seed, (b.ttl / 0.18f).coerceIn(0f, 1f))
            }
            return WorldSnap(es, ps, pts, bs, shake, screenFlash, freezeLeft, time)
        }
    }

    fun hudSnapshot(): HudSnap {
        synchronized(lock) {
            return HudSnap(hp, mana, score, wave, freezeLeft, manaFlash, state, kills, bestScore)
        }
    }

    fun drainEvents(): List<GameEvent> {
        synchronized(lock) {
            if (events.isEmpty()) return emptyList()
            val out = ArrayList(events)
            events.clear()
            return out
        }
    }
}
