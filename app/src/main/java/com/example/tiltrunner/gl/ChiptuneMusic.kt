package com.example.tiltrunner.gl

import com.badlogic.gdx.Gdx
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Hintergrundmusik im Stil alter Spielautomaten, live erzeugt (keine Audiodateien nötig):
 * treibender Bass, Arpeggio mit Pulswelle und ein Schlagzeug aus Kick, Snare und Hi-Hat.
 * 150 BPM in A-Moll (Am, F, C, G). Je schneller die Kugel, desto dichter wird der Rhythmus.
 */
class ChiptuneMusic {

    /** 0..1, wird vom Spiel passend zum Tempo gesetzt. */
    @Volatile var intensity = 0f

    @Volatile private var running = false
    @Volatile private var paused = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ run() }, "chiptune").apply {
            isDaemon = true
            start()
        }
    }

    fun pause() {
        paused = true
    }

    fun resume() {
        paused = false
    }

    fun dispose() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private fun run() {
        val device = try {
            Gdx.audio.newAudioDevice(SAMPLE_RATE, true)
        } catch (e: Throwable) {
            running = false // ohne Ton weiterspielen
            return
        }
        device.setVolume(0.5f)
        val buf = ShortArray(BUFFER)
        var n = 0L
        var rng = 0x2545F491
        try {
            while (running) {
                if (paused) {
                    Thread.sleep(40)
                    continue
                }
                for (i in buf.indices) {
                    rng = rng xor (rng shl 13)
                    rng = rng xor (rng ushr 17)
                    rng = rng xor (rng shl 5)
                    val noise = (rng and 0xFFFF) / 32768f - 1f
                    val v = sample(n, noise)
                    buf[i] = (v.coerceIn(-1f, 1f) * 30000f).toInt().toShort()
                    n++
                }
                device.writeSamples(buf, 0, buf.size)
            }
        } catch (_: InterruptedException) {
            // beendet
        } finally {
            device.dispose()
        }
    }

    private fun square(phase: Float): Float = if (phase - kotlin.math.floor(phase) < 0.5f) 1f else -1f

    private fun pulse(phase: Float, duty: Float): Float = if (phase - kotlin.math.floor(phase) < duty) 1f else -1f

    private fun sample(n: Long, noise: Float): Float {
        val stepLen = SAMPLE_RATE * 60 / BPM / 4 // 16tel-Note in Samples
        val step = ((n / stepLen) % 64).toInt()
        val t = (n % stepLen) / SAMPLE_RATE.toFloat() // Zeit seit Beginn der 16tel-Note
        val bar = step / 16
        val s16 = step % 16
        val inten = intensity
        val attack = (t * 400f).coerceAtMost(1f) // kurzes Einblenden gegen Knackser

        var out = 0f

        // Bass: Achtel, in jedem zweiten Takt-Halbteil mit Oktavsprung
        if (s16 % 2 == 0) {
            val octave = if (s16 % 8 == 6) 2f else 1f
            out += square(ROOTS[bar] * octave * t) * exp(-t * 6f) * attack * 0.20f
        }

        // Arpeggio über den Akkord, bei hohem Tempo eine Oktave höher in jeder zweiten Takthälfte
        val chord = CHORDS[bar]
        val high = if (inten > 0.5f && (s16 / 8) % 2 == 1) 2f else 1f
        val noteFreq = chord[ARP[s16 % 8]] * high
        out += pulse(noteFreq * t, 0.25f) * exp(-t * 9f) * attack * (0.09f + 0.06f * inten)

        // Schlagzeug
        if (s16 % 4 == 0) {
            val phase = 2f * PI.toFloat() * (45f * t + 90f * (1f - exp(-40f * t)) / 40f)
            out += sin(phase) * exp(-t * 16f) * 0.38f
        }
        if (s16 == 4 || s16 == 12) {
            out += (noise * exp(-t * 28f) * 0.5f + sin(2f * PI.toFloat() * 185f * t) * exp(-t * 35f) * 0.4f) * 0.26f
        }
        if (s16 % 2 == 1 || inten > 0.5f) {
            out += noise * exp(-t * 90f) * (if (s16 % 2 == 1) 0.09f else 0.05f)
        }
        return out
    }

    private companion object {
        const val SAMPLE_RATE = 22050
        const val BPM = 150
        const val BUFFER = 1024

        // Bass-Grundtöne Am, F, C, G (A2, F2, C3, G2)
        val ROOTS = floatArrayOf(110f, 87.31f, 130.81f, 98f)

        // Akkordtöne Am, F, C, G
        val CHORDS = arrayOf(
            floatArrayOf(220f, 261.63f, 329.63f, 440f),
            floatArrayOf(174.61f, 220f, 261.63f, 349.23f),
            floatArrayOf(261.63f, 329.63f, 392f, 523.25f),
            floatArrayOf(196f, 246.94f, 293.66f, 392f),
        )

        // Reihenfolge der Akkordtöne im Arpeggio
        val ARP = intArrayOf(0, 1, 2, 3, 2, 1, 2, 3)
    }
}
