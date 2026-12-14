package com.pacificsystems.universe3d.ar

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Instrument sounds made in code (no audio files): piano, drum kit, guitar strings.
 * Rendered once to WAV in the cache, then played through SoundPool (low delay, many at once).
 */
class SynthBank(context: Context) {
    private val pool = SoundPool.Builder().setMaxStreams(16).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build()
    private val dir = File(context.cacheDir, "synth").apply { mkdirs() }
    private val ids = HashMap<String, Int>()
    private val rate = 32000

    /** Piano: MIDI notes 48 (C3) .. 83 (B5). */
    fun piano(midi: Int) = play("p$midi") { renderPiano(midi) }
    /** Drums: kick, snare, hihat, openhat, clap, tom1, tom2, crash. */
    fun drum(name: String) = play("d$name") { renderDrum(name) }
    /** Guitar string by MIDI note (Karplus-Strong plucked string). */
    fun guitar(midi: Int) = play("g$midi") { renderGuitar(midi) }

    /** Pre-renders everything in the background so the first tap has no delay. */
    fun warmUp() = Thread {
        for (m in 48..83) load("p$m") { renderPiano(m) }
        for (d in listOf("kick", "snare", "hihat", "openhat", "clap", "tom1", "tom2", "crash")) load("d$d") { renderDrum(d) }
        for (m in listOf(40, 45, 50, 55, 59, 64, 43, 47, 52, 57, 62, 67)) load("g$m") { renderGuitar(m) }
    }.start()

    private fun play(key: String, render: () -> FloatArray) {
        val id = synchronized(ids) { ids[key] } ?: load(key, render)
        pool.play(id, 1f, 1f, 1, 0, 1f)
    }

    private fun load(key: String, render: () -> FloatArray): Int {
        synchronized(ids) { ids[key]?.let { return it } }
        val f = File(dir, "$key.wav")
        if (!f.exists()) writeWav(f, render())
        val id = pool.load(f.absolutePath, 1)
        synchronized(ids) { ids[key] = id }
        return id
    }

    private fun freq(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    private fun renderPiano(midi: Int): FloatArray {
        val f = freq(midi); val n = (rate * 2.2).toInt()
        return FloatArray(n) { i ->
            val t = i / rate.toDouble()
            val env = exp(-t * (1.6 + midi / 40.0)) * (1 - exp(-t * 400))
            var s = 0.0
            for (h in 1..6) s += sin(2 * PI * f * h * (1 + 0.0004 * h * h) * t) / (h * h * 0.8) * exp(-t * h * 0.7)
            (s * env * 0.45).toFloat()
        }
    }

    private fun renderDrum(name: String): FloatArray {
        val dur = when (name) { "crash", "openhat" -> 1.4; "kick", "tom1", "tom2" -> 0.6; else -> 0.35 }
        val n = (rate * dur).toInt(); var ph = 0.0
        return FloatArray(n) { i ->
            val t = i / rate.toDouble(); val noise = Random.nextDouble(-1.0, 1.0)
            when (name) {
                "kick" -> { ph += 2 * PI * (45 + 120 * exp(-t * 30)) / rate; sin(ph) * exp(-t * 7) }
                "tom1" -> { ph += 2 * PI * (140 + 60 * exp(-t * 20)) / rate; sin(ph) * exp(-t * 8) * 0.9 }
                "tom2" -> { ph += 2 * PI * (95 + 50 * exp(-t * 20)) / rate; sin(ph) * exp(-t * 7) * 0.9 }
                "snare" -> { ph += 2 * PI * 190 / rate; (sin(ph) * 0.4 * exp(-t * 25) + noise * 0.6 * exp(-t * 14)) }
                "clap" -> noise * (exp(-t * 30) + 0.6 * exp(-((t - 0.02) * 40).let { if (it < 0) 99.0 else it }) + 0.4 * exp(-t * 9)) * 0.6
                "hihat" -> noise * exp(-t * 45) * 0.45
                "openhat" -> noise * exp(-t * 5) * 0.35
                else -> noise * exp(-t * 2.6) * 0.45                    // crash
            }.toFloat()
        }
    }

    private fun renderGuitar(midi: Int): FloatArray {
        val f = freq(midi); val period = (rate / f).toInt().coerceAtLeast(2)
        val n = (rate * 2.4).toInt()
        val buf = DoubleArray(period) { Random.nextDouble(-1.0, 1.0) }
        val out = FloatArray(n); var idx = 0; var prev = 0.0
        for (i in 0 until n) {
            val cur = buf[idx]; val next = buf[(idx + 1) % period]
            val v = 0.996 * 0.5 * (cur + next)
            buf[idx] = v; idx = (idx + 1) % period
            prev = prev * 0.2 + v * 0.8
            out[i] = (prev * 0.6).toFloat()
        }
        return out
    }

    private fun writeWav(f: File, s: FloatArray) {
        val data = ByteBuffer.allocate(s.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in s) data.putShort((v.coerceIn(-1f, 1f) * 32000).toInt().toShort())
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()); h.putInt(36 + s.size * 2); h.put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()); h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(rate); h.putInt(rate * 2); h.putShort(2); h.putShort(16)
        h.put("data".toByteArray()); h.putInt(s.size * 2)
        FileOutputStream(f).use { it.write(h.array()); it.write(data.array()) }
    }

    fun release() = pool.release()
}
