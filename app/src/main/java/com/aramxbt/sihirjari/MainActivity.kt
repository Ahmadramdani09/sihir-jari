package com.aramxbt.sihirjari

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var game: Game
    private lateinit var sound: SoundManager
    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: GameRenderer
    private lateinit var hudView: HudView
    private lateinit var overlayView: OverlayView
    private lateinit var damageFlash: View
    private lateinit var castLabel: TextView
    private lateinit var startPanel: LinearLayout
    private lateinit var gameOverPanel: LinearLayout
    private lateinit var startBestText: TextView
    private lateinit var overScoreText: TextView
    private lateinit var overKillsText: TextView
    private lateinit var overWaveText: TextView
    private lateinit var overBestText: TextView

    private var lastState: GameState? = null
    private var lastHudApplyMs = 0L

    private fun dp(v: Float) = v * resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)

        game = Game(this)
        sound = SoundManager(this)
        renderer = GameRenderer(game)

        glView = GLSurfaceView(this)
        glView.setEGLContextClientVersion(2)
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        glView.setPreserveEGLContextOnPause(true)

        overlayView = OverlayView(this)
        overlayView.onStroke = { pts -> game.queueStroke(pts) }

        hudView = HudView(this)
        hudView.isClickable = false

        damageFlash = View(this)
        damageFlash.setBackgroundColor(Color.rgb(200, 30, 30))
        damageFlash.alpha = 0f
        damageFlash.isClickable = false

        castLabel = TextView(this).apply {
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            alpha = 0f
            setShadowLayer(dp(6f), 0f, 0f, Color.BLACK)
        }

        startPanel = buildStartPanel()
        gameOverPanel = buildGameOverPanel()

        val root = FrameLayout(this)
        root.addView(glView, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlayView, FrameLayout.LayoutParams(-1, -1))
        root.addView(
            hudView,
            FrameLayout.LayoutParams(-1, dp(128f).toInt(), Gravity.TOP)
        )
        root.addView(damageFlash, FrameLayout.LayoutParams(-1, -1))
        val castLp = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        castLp.bottomMargin = (resources.displayMetrics.heightPixels * 0.22f).toInt()
        root.addView(castLabel, castLp)
        val panelLp = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
        root.addView(startPanel, panelLp)
        root.addView(gameOverPanel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(root)

        renderer.onEvents = { events ->
            runOnUiThread { for (e in events) handleEvent(e) }
        }
        renderer.onHud = { snap ->
            val now = System.currentTimeMillis()
            val stateChanged = snap.state != lastState
            if (stateChanged || now - lastHudApplyMs > 90L) {
                lastHudApplyMs = now
                runOnUiThread { applyHud(snap) }
            }
        }

        applyState(GameState.START, game.hudSnapshot())
    }

    // ------------------------------------------------------------ panels

    private fun panelCard(): LinearLayout {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.gravity = Gravity.CENTER_HORIZONTAL
        val pad = dp(22f).toInt()
        card.setPadding(pad, pad, pad, pad)
        val bg = GradientDrawable()
        bg.setColor(Color.argb(232, 12, 14, 34))
        bg.cornerRadius = dp(18f)
        bg.setStroke(dp(1.6f).toInt(), Color.rgb(110, 120, 210))
        card.background = bg
        val width = (resources.displayMetrics.widthPixels * 0.86f).toInt()
        card.minimumWidth = width
        return card
    }

    private fun titleText(text: String, sizeSp: Float, color: Int): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
        }
    }

    private fun bodyText(text: String, sizeSp: Float, color: Int): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            gravity = Gravity.CENTER
        }
    }

    private fun actionButton(label: String, onClick: () -> Unit): Button {
        val btn = Button(this).apply {
            text = label
            textSize = 18f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            val bg = GradientDrawable()
            bg.setColor(Color.rgb(88, 60, 200))
            bg.cornerRadius = dp(12f)
            bg.setStroke(dp(1.4f).toInt(), Color.rgb(190, 180, 255))
            background = bg
            setOnClickListener { onClick() }
        }
        val lp = LinearLayout.LayoutParams(dp(170f).toInt(), dp(50f).toInt())
        lp.topMargin = dp(16f).toInt()
        btn.layoutParams = lp
        return btn
    }

    private fun spaced(v: View, topDp: Float) {
        val lp = (v.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(-2, -2)
        lp.topMargin = dp(topDp).toInt()
        v.layoutParams = lp
    }

    private fun buildStartPanel(): LinearLayout {
        val card = panelCard()
        card.addView(titleText("SIHIR JARI", 32f, Color.rgb(255, 215, 110)))
        val sub = bodyText("Gambar simbol untuk menyerang!", 16f, Color.rgb(225, 228, 245))
        spaced(sub, 10f); card.addView(sub)
        val desc = bodyText(
            "Monster mendekat dari kegelapan.\nJangan biarkan mereka melewati garismu!",
            13.5f, Color.rgb(180, 185, 210)
        )
        spaced(desc, 6f); card.addView(desc)
        val glyphs = GlyphView(this)
        spaced(glyphs, 10f); card.addView(glyphs)
        val l1 = bodyText("Segitiga = Bola Api (20 mana)", 13f, Color.rgb(255, 190, 120))
        spaced(l1, 2f); card.addView(l1)
        card.addView(bodyText("Zigzag = Sambaran Petir (40 mana)", 13f, Color.rgb(190, 225, 255)))
        card.addView(bodyText("Lingkaran = Beku Es (30 mana)", 13f, Color.rgb(170, 240, 255)))
        startBestText = bodyText("", 14f, Color.rgb(255, 230, 140))
        spaced(startBestText, 10f); card.addView(startBestText)
        card.addView(buildToggleRow())
        card.addView(actionButton("MULAI") {
            sound.playClick()
            sound.startMusic()
            game.startGame()
            applyState(GameState.PLAYING, game.hudSnapshot())
        })
        return card
    }

    private var sfxToggleBtn: Button? = null
    private var musicToggleBtn: Button? = null

    private fun toggleButton(label: () -> String, onToggle: () -> Unit): Button {
        val btn = Button(this).apply {
            textSize = 13f
            setTextColor(Color.rgb(225, 228, 245))
            val bg = GradientDrawable()
            bg.setColor(Color.argb(160, 40, 44, 84))
            bg.cornerRadius = dp(10f)
            bg.setStroke(dp(1.2f).toInt(), Color.rgb(110, 120, 210))
            background = bg
            setOnClickListener { onToggle() }
        }
        btn.text = label()
        val lp = LinearLayout.LayoutParams(0, dp(42f).toInt(), 1f)
        lp.marginStart = dp(4f).toInt()
        lp.marginEnd = dp(4f).toInt()
        btn.layoutParams = lp
        return btn
    }

    private fun buildToggleRow(): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        val sfxBtn = toggleButton({ if (sound.sfxOn) "SUARA: AKTIF" else "SUARA: MATI" }) {
            sound.setSfx(!sound.sfxOn)
            sfxToggleBtn?.text = if (sound.sfxOn) "SUARA: AKTIF" else "SUARA: MATI"
            sound.playClick()
        }
        sfxToggleBtn = sfxBtn
        val musicBtn = toggleButton({ if (sound.musicOn) "MUSIK: AKTIF" else "MUSIK: MATI" }) {
            sound.setMusic(!sound.musicOn)
            musicToggleBtn?.text = if (sound.musicOn) "MUSIK: AKTIF" else "MUSIK: MATI"
            sound.playClick()
        }
        musicToggleBtn = musicBtn
        row.addView(sfxBtn)
        row.addView(musicBtn)
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.topMargin = dp(14f).toInt()
        row.layoutParams = lp
        return row
    }

    private fun buildGameOverPanel(): LinearLayout {
        val card = panelCard()
        card.addView(titleText("SELESAI!", 28f, Color.rgb(255, 120, 120)))
        overScoreText = bodyText("", 20f, Color.WHITE)
        spaced(overScoreText, 12f); card.addView(overScoreText)
        overKillsText = bodyText("", 15f, Color.rgb(200, 205, 230))
        spaced(overKillsText, 4f); card.addView(overKillsText)
        overWaveText = bodyText("", 15f, Color.rgb(200, 205, 230))
        card.addView(overWaveText)
        overBestText = bodyText("", 15f, Color.rgb(255, 230, 140))
        spaced(overBestText, 4f); card.addView(overBestText)
        card.addView(actionButton("MAIN LAGI") {
            sound.playClick()
            sound.startMusic()
            game.startGame()
            applyState(GameState.PLAYING, game.hudSnapshot())
        })
        return card
    }

    // ------------------------------------------------------------ state / events

    private fun applyHud(snap: Game.HudSnap) {
        hudView.setSnapshot(snap)
        if (snap.state != lastState) applyState(snap.state, snap)
    }

    private fun applyState(state: GameState, snap: Game.HudSnap) {
        lastState = state
        when (state) {
            GameState.START -> {
                startPanel.visibility = View.VISIBLE
                gameOverPanel.visibility = View.GONE
                hudView.visibility = View.GONE
                overlayView.inputEnabled = false
                startBestText.text =
                    if (snap.bestScore > 0) "Skor terbaik: ${snap.bestScore}" else ""
                startBestText.visibility = if (snap.bestScore > 0) View.VISIBLE else View.GONE
            }
            GameState.PLAYING -> {
                startPanel.visibility = View.GONE
                gameOverPanel.visibility = View.GONE
                hudView.visibility = View.VISIBLE
                overlayView.inputEnabled = true
            }
            GameState.GAMEOVER -> {
                startPanel.visibility = View.GONE
                gameOverPanel.visibility = View.VISIBLE
                hudView.visibility = View.VISIBLE
                overlayView.inputEnabled = false
                overScoreText.text = "Skor: ${snap.score}"
                overKillsText.text = "Monster dikalahkan: ${snap.kills}"
                overWaveText.text = "Sampai gelombang: ${snap.wave}"
                overBestText.text = "Skor terbaik: ${snap.bestScore}"
            }
        }
    }

    private fun handleEvent(e: GameEvent) {
        when (e) {
            is GameEvent.CastText -> showCastText(e)
            GameEvent.PlayerDamaged -> {
                sound.play("hurt")
                damageFlash.animate().cancel()
                damageFlash.alpha = 0.38f
                damageFlash.animate().alpha(0f).setDuration(320).start()
            }
            GameEvent.CastFire -> sound.play("fire")
            GameEvent.CastLightning -> sound.play("lightning")
            GameEvent.CastFreeze -> sound.play("freeze")
            GameEvent.Hit -> sound.play("hit")
            GameEvent.EnemyDie -> sound.playDie()
            is GameEvent.Fizzle -> sound.play("fizzle", if (e.lowPitch) 0.7f else 1f)
            GameEvent.WaveUp -> sound.play("wave")
            GameEvent.GameOver -> sound.play("over")
        }
    }

    private fun showCastText(e: GameEvent.CastText) {
        castLabel.animate().cancel()
        castLabel.text = e.text
        castLabel.setTextColor(
            Color.rgb(
                (e.r * 255).toInt().coerceIn(0, 255),
                (e.g * 255).toInt().coerceIn(0, 255),
                (e.b * 255).toInt().coerceIn(0, 255)
            )
        )
        castLabel.alpha = 1f
        castLabel.animate().alpha(0f).setStartDelay(650).setDuration(450).start()
    }

    // ------------------------------------------------------------ lifecycle

    override fun onResume() {
        super.onResume()
        glView.onResume()
        if (::sound.isInitialized) sound.onActivityResume()
    }

    override fun onPause() {
        if (::sound.isInitialized) sound.onActivityPause()
        glView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (::sound.isInitialized) sound.release()
        super.onDestroy()
    }
}
