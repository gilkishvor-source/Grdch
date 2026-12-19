package com.recplay.app

import android.content.Context

/** Playback settings, read once when a playback starts. */
data class Cfg(
    val loops: Int,
    val delayMult: Float,
    val scrollScale: Float,
    val timeoutMs: Long,
    val continueOnFail: Boolean
)

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("recplay", Context.MODE_PRIVATE)

    fun selected(c: Context): String? = sp(c).getString("selected", null)

    fun setSelected(c: Context, name: String?) {
        sp(c).edit().putString("selected", name).apply()
    }

    fun loops(c: Context): Int = sp(c).getInt("loops", 1)
    fun delayMult(c: Context): Float = sp(c).getFloat("delayMult", 1f)
    fun scrollScale(c: Context): Float = sp(c).getFloat("scrollScale", 1f)
    fun timeoutSec(c: Context): Int = sp(c).getInt("timeoutSec", 15)
    fun continueOnFail(c: Context): Boolean = sp(c).getBoolean("continueOnFail", false)

    fun save(
        c: Context,
        loops: Int,
        delayMult: Float,
        scrollScale: Float,
        timeoutSec: Int,
        continueOnFail: Boolean
    ) {
        sp(c).edit()
            .putInt("loops", loops.coerceIn(1, 9999))
            .putFloat("delayMult", delayMult.coerceIn(0.1f, 20f))
            .putFloat("scrollScale", scrollScale.coerceIn(0.1f, 20f))
            .putInt("timeoutSec", timeoutSec.coerceIn(1, 600))
            .putBoolean("continueOnFail", continueOnFail)
            .apply()
    }

    fun cfg(c: Context) = Cfg(
        loops = loops(c),
        delayMult = delayMult(c),
        scrollScale = scrollScale(c),
        timeoutMs = timeoutSec(c) * 1000L,
        continueOnFail = continueOnFail(c)
    )
}
