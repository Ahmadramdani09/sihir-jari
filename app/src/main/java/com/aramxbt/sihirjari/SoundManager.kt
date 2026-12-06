package com.aramxbt.sihirjari

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import kotlin.random.Random

/**
 * All audio for Sihir Jari: SoundPool for short SFX, a looping MediaPlayer
 * for the ambient music track. SFX/music on-off flags persist in the same
 * SharedPreferences file as the best score ("sihirjari").
 */
class SoundManager(context: Context) {

    private val appCtx = context.applicationContext
    private val prefs = appCtx.getSharedPreferences("sihirjari", Context.MODE_PRIVATE)

    var sfxOn: Boolean = prefs.getBoolean("sfx_on", true)
        private set
    var musicOn: Boolean = prefs.getBoolean("music_on", true)
        private set

    private val pool: SoundPool
    private val ids = HashMap<String, Int>()

    private var music: MediaPlayer? = null
    private var musicStarted = false   // user tapped Mulai at least once
    private var resumeOnReturn = false // music was playing when onPause hit

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        pool = SoundPool.Builder().setMaxStreams(8).setAudioAttributes(attrs).build()
        ids["fire"] = pool.load(appCtx, R.raw.cast_fire, 1)
        ids["lightning"] = pool.load(appCtx, R.raw.cast_lightning, 1)
        ids["freeze"] = pool.load(appCtx, R.raw.cast_freeze, 1)
        ids["hit"] = pool.load(appCtx, R.raw.hit, 1)
        ids["die"] = pool.load(appCtx, R.raw.enemy_die, 1)
        ids["hurt"] = pool.load(appCtx, R.raw.player_hurt, 1)
        ids["fizzle"] = pool.load(appCtx, R.raw.fizzle, 1)
        ids["wave"] = pool.load(appCtx, R.raw.wave_up, 1)
        ids["over"] = pool.load(appCtx, R.raw.game_over, 1)
        ids["click"] = pool.load(appCtx, R.raw.ui_click, 1)
    }

    // ------------------------------------------------------------ SFX

    fun play(name: String, rate: Float = 1f) {
        if (!sfxOn) return
        val id = ids[name] ?: return
        if (id != 0) pool.play(id, 1f, 1f, 1, 0, rate)
    }

    fun playDie() = play("die", 0.95f + Random.nextFloat() * 0.10f)
    fun playClick() = play("click")

    fun setSfx(on: Boolean) {
        sfxOn = on
        prefs.edit().putBoolean("sfx_on", on).apply()
    }

    // ------------------------------------------------------------ music

    fun setMusic(on: Boolean) {
        musicOn = on
        prefs.edit().putBoolean("music_on", on).apply()
        if (on) {
            if (musicStarted) startMusicInternal()
        } else {
            music?.let { if (it.isPlaying) it.pause() }
            resumeOnReturn = false
        }
    }

    /** Call from a user tap (Mulai / Main Lagi): starts the loop if enabled. */
    fun startMusic() {
        musicStarted = true
        if (musicOn) startMusicInternal()
    }

    private fun startMusicInternal() {
        val mp = music ?: (MediaPlayer.create(appCtx, R.raw.music_loop)?.also {
            it.isLooping = true
            it.setVolume(0.5f, 0.5f)
            music = it
        } ?: return)
        if (!mp.isPlaying) mp.start()
    }

    fun onActivityPause() {
        music?.let {
            resumeOnReturn = it.isPlaying
            if (it.isPlaying) it.pause()
        }
    }

    fun onActivityResume() {
        if (resumeOnReturn && musicOn && musicStarted) startMusicInternal()
        resumeOnReturn = false
    }

    fun release() {
        pool.release()
        music?.release()
        music = null
    }
}
