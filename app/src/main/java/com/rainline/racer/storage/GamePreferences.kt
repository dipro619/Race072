package com.rainline.racer.storage

import android.content.Context
import com.rainline.racer.engine.QualityPreset

/** Best score and settings in SharedPreferences. Local file, no network, survives restarts. */
class GamePreferences(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("rainline", Context.MODE_PRIVATE)

    val bestScore: Int get() = store.getInt(BEST_SCORE, 0)

    /** Stores the score if it beats the current best. Returns true for a new record. */
    fun submitScore(score: Int): Boolean {
        if (score <= bestScore) return false
        store.edit().putInt(BEST_SCORE, score).apply()
        return true
    }

    var quality: QualityPreset
        get() = QualityPreset.from(store.getString(QUALITY, null))
        set(value) = store.edit().putString(QUALITY, value.name).apply()

    var sound: Boolean
        get() = store.getBoolean(SOUND, true)
        set(value) = store.edit().putBoolean(SOUND, value).apply()

    private companion object {
        const val BEST_SCORE = "bestScore"
        const val QUALITY = "quality"
        const val SOUND = "sound"
    }
}
