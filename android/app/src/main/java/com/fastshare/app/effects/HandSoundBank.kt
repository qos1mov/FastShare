package com.fastshare.app.effects

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.fastshare.app.R
import java.util.concurrent.atomic.AtomicInteger

/**
 * Preloads the four Hand Mode micro-sounds into a single [SoundPool] so grab, release, land, and
 * error cues play on the audio thread with zero per-event allocation or disk I/O.
 */
class HandSoundBank(context: Context) : SoundPlayer {
    private val pool: SoundPool?
    private val soundIds = IntArray(FeelMoment.entries.size)
    private val loadedMask = AtomicInteger(0)

    init {
        val created = runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            SoundPool.Builder()
                .setMaxStreams(MAX_STREAMS)
                .setAudioAttributes(attrs)
                .build()
        }.getOrNull()
        pool = created
        if (created != null) {
            created.setOnLoadCompleteListener { _, sampleId, status ->
                if (status != 0) return@setOnLoadCompleteListener
                for (i in soundIds.indices) {
                    if (soundIds[i] == sampleId) {
                        var prev = loadedMask.get()
                        while (!loadedMask.compareAndSet(prev, prev or (1 shl i))) {
                            prev = loadedMask.get()
                        }
                    }
                }
            }
            loadMoment(created, context, FeelMoment.GRAB, R.raw.hand_grab)
            loadMoment(created, context, FeelMoment.RELEASE, R.raw.hand_release)
            loadMoment(created, context, FeelMoment.LAND, R.raw.hand_land)
            loadMoment(created, context, FeelMoment.ERROR, R.raw.hand_error)
        }
    }

    private fun loadMoment(sp: SoundPool, context: Context, moment: FeelMoment, resId: Int) {
        val id = runCatching { sp.load(context, resId, 1) }.getOrDefault(0)
        soundIds[moment.ordinal] = id
    }

    override fun play(moment: FeelMoment, volume: Float): Boolean {
        val sp = pool ?: return false
        val idx = moment.ordinal
        val id = soundIds[idx]
        if (id == 0 || (loadedMask.get() and (1 shl idx)) == 0) return false
        val v = volume.coerceIn(0f, 1f)
        if (v <= 0f) return false
        return runCatching { sp.play(id, v, v, 1, 0, 1f) != 0 }.getOrDefault(false)
    }

    fun release() {
        runCatching { pool?.release() }
        soundIds.fill(0)
        loadedMask.set(0)
    }

    private companion object {
        const val MAX_STREAMS = 4
    }
}
