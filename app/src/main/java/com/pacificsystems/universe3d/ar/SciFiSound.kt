package com.pacificsystems.universe3d.ar

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Alien-tech sounds made in code (no audio files): keyboard open sweep, key taps, close. */
object SciFiSound {
    private const val RATE = 44100

    private fun play(samples: ShortArray) {
        try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
            t.write(samples, 0, samples.size)
            t.setNotificationMarkerPosition(samples.size)
            t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(track: AudioTrack) { track.release() }
                override fun onPeriodicNotification(track: AudioTrack) {}
            })
            t.play()
        } catch (_: Exception) {}
    }

    private fun synth(seconds: Float, f: (t: Float, i: Int) -> Float): ShortArray {
        val n = (RATE * seconds).toInt()
        return ShortArray(n) { i -> (f(i / RATE.toFloat(), i).coerceIn(-1f, 1f) * 30000).toInt().toShort() }
    }

    /** Rising shimmer sweep with a deep hum: "power on". */
    private val openSound by lazy {
        var phase = 0.0; var phase2 = 0.0
        synth(0.9f) { t, _ ->
            val f = 180 + 1400 * t * t
            phase += 2 * PI * f / RATE; phase2 += 2 * PI * 55 / RATE
            val env = (t / 0.08f).coerceAtMost(1f) * exp(-2.2f * t)
            val shimmer = sin(phase * 3.01) * 0.25 * sin(t * 60.0)
            ((sin(phase) * 0.5 + shimmer + sin(phase2) * 0.35) * env).toFloat()
        }
    }

    private val closeSound by lazy {
        var phase = 0.0
        synth(0.45f) { t, _ ->
            val f = 1200 * exp(-5f * t) + 120
            phase += 2 * PI * f / RATE
            (sin(phase) * 0.5 * exp(-5f * t)).toFloat()
        }
    }

    private val taps = (0 until 6).map { k ->
        val base = 1300.0 + k * 140
        var phase = 0.0
        synth(0.07f) { t, _ ->
            phase += 2 * PI * (base - 4000 * t) / RATE
            val click = if (t < 0.004f) (Random.nextFloat() * 2 - 1) * 0.5f else 0f
            ((sin(phase) * 0.45 + sin(phase * 2.5) * 0.12) * exp(-60.0 * t)).toFloat() + click
        }
    }

    fun open() = play(openSound)
    fun close() = play(closeSound)
    fun tap(key: Int = 0) = play(taps[(key and 0x7fffffff) % taps.size])
}
