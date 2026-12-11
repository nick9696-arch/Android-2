package com.example.tiltrunner.data

import android.content.Context
import com.example.tiltrunner.gl.ScoreStore

/** Highscore, Leben und Toneinstellung, gespeichert in SharedPreferences. */
class Settings(context: Context) : ScoreStore {
    private val prefs = context.getSharedPreferences("tiltrunner", Context.MODE_PRIVATE)

    override var highScore: Int
        get() = prefs.getInt(KEY_HIGH_SCORE, 0)
        private set(value) = prefs.edit().putInt(KEY_HIGH_SCORE, value).apply()

    /** Speichert den Wert nur, wenn er den bisherigen Rekord übertrifft. */
    override fun saveHighScore(score: Int) {
        if (score > highScore) highScore = score
    }

    override var soundOn: Boolean
        get() = prefs.getBoolean(KEY_SOUND, true)
        set(value) = prefs.edit().putBoolean(KEY_SOUND, value).apply()

    override var lives: Int
        get() = prefs.getInt(KEY_LIVES, 0)
        private set(value) = prefs.edit().putInt(KEY_LIVES, value).apply()

    override fun addLives(n: Int) {
        if (n > 0) lives += n
    }

    override fun useLife(): Boolean {
        if (lives <= 0) return false
        lives -= 1
        return true
    }

    companion object {
        private const val KEY_HIGH_SCORE = "high_score"
        private const val KEY_SOUND = "sound_on"
        private const val KEY_LIVES = "lives"
    }
}
