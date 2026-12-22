package com.example.tiltrunner.gl

import com.badlogic.gdx.Gdx
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Stimmung der Musik, passend zur Spielphase. */
enum class MusicMood { READY, COUNTDOWN, PLAYING, GAME_OVER }

/**
 * Hintergrundmusik und Soundeffekte im Stil alter Spielautomaten, live erzeugt (keine Audiodateien nötig).
 *
 * Musik: treibender Bass, Arpeggio mit Pulswelle und Schlagzeug, 124 BPM in A-Moll (Am, F, C, G).
 * Je schneller die Kugel, desto dichter der Rhythmus. Vor dem Start ist sie leise und gemächlich und baut
 * sich im Countdown auf, nach dem Absturz wird sie langsamer, tiefer und leiser.
 *
 * Effekte: Münzton (steigt bei schnell hintereinander eingesammelten Coins), Absturzsound, Start-Fanfare.
 */
class ChiptuneMusic {

    /** 0..1, wird vom Spiel passend zum Tempo gesetzt. */
    @Volatile var intensity = 0f

    /** 0..1: wie weit man in diesem Lauf schon gekommen ist. Mit der Strecke kommen neue Stimmen dazu. */
    @Volatile var progress = 0f

    /** 0..1 während des Countdowns. */
    @Volatile var countdownProgress = 0f

    /** Vom Spieler eingestellt: 1 = normal, 0 = stumm, 2 = doppelt so laut. */
    @Volatile var musicGain = 1f

    /** Wie musicGain, nur für den Coin-Ton. */
    @Volatile var coinGain = 1f

    @Volatile private var mood = MusicMood.READY
    @Volatile private var running = false
    @Volatile private var paused = false
    private var thread: Thread? = null

    // Anfragen vom Spiel an den Audio-Thread: [Art, Parameter]
    private val requests = ConcurrentLinkedQueue<FloatArray>()

    // Zustand, nur vom Audio-Thread benutzt
    private var sampleN = 0L
    private var pos = 0.0 // Position in 16tel-Noten
    private var volume = 0.3f
    private var tempo = 0.8f
    private var targetVolume = 0.3f
    private var targetTempo = 0.8f
    private var riserPhase = 0f
    private val voiceKind = IntArray(MAX_VOICES)
    private val voiceStart = LongArray(MAX_VOICES)
    private val voiceParam = FloatArray(MAX_VOICES)

    /** Effekte nur anmelden, wenn der Ton läuft (sonst würde die Warteschlange endlos wachsen). */
    private fun request(r: FloatArray) {
        if (running) requests.add(r)
    }

    fun setMood(m: MusicMood) {
        mood = m
    }

    /** Münzton; combo (0..7) hebt die Tonhöhe um Halbtöne, wenn mehrere Coins schnell nacheinander kommen. */
    fun playCoin(combo: Int) {
        request(floatArrayOf(KIND_COIN, 2.0.pow(combo.coerceIn(0, 7) / 12.0).toFloat()))
    }

    fun playDeath() {
        request(floatArrayOf(KIND_DEATH, 1f))
    }

    /** Neues Leben: kurze, helle Fanfare. */
    fun playLife() {
        request(floatArrayOf(KIND_LIFE, 1f))
    }

    fun playGo() {
        request(floatArrayOf(KIND_GO, 1f))
    }

    /** Bonus eingesammelt: schneller, heller Lauf nach oben. */
    fun playPower() {
        request(floatArrayOf(KIND_POWER, 1f))
    }

    /** Schild bricht bzw. Hindernis zerschmettert: kurzes Krachen. */
    fun playShieldBreak() {
        request(floatArrayOf(KIND_SHIELD, 1f))
    }

    /** Beschleunigungsstreifen: Rauschen, das nach oben zieht. */
    fun playBoost() {
        request(floatArrayOf(KIND_BOOST, 1f))
    }

    /** Abheben von der Schanze: steigender Ton. */
    fun playLaunch() {
        request(floatArrayOf(KIND_LAUNCH, 1f))
    }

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
        device.setVolume(0.6f)
        val buf = ShortArray(BUFFER)
        var rng = 0x2545F491
        try {
            while (running) {
                if (paused) {
                    Thread.sleep(40)
                    continue
                }
                updateTargets()
                drainRequests()
                for (i in buf.indices) {
                    rng = rng xor (rng shl 13)
                    rng = rng xor (rng ushr 17)
                    rng = rng xor (rng shl 5)
                    val noise = (rng and 0xFFFF) / 32768f - 1f
                    buf[i] = (render(noise).coerceIn(-1f, 1f) * 30000f).toInt().toShort()
                }
                device.writeSamples(buf, 0, buf.size)
            }
        } catch (_: InterruptedException) {
            // beendet
        } finally {
            device.dispose()
        }
    }

    private fun updateTargets() {
        when (mood) {
            // Die Musik soll im Hintergrund bleiben, die Effekte (Coins, Absturz) sind lauter
            MusicMood.READY -> { targetVolume = 0.16f; targetTempo = 0.80f }
            MusicMood.COUNTDOWN -> {
                val p = countdownProgress.coerceIn(0f, 1f)
                targetVolume = 0.16f + 0.24f * p
                targetTempo = 0.80f + 0.20f * p
            }
            // Im Lauf wird es mit der Strecke und dem Tempo schneller
            MusicMood.PLAYING -> {
                targetVolume = 0.42f
                targetTempo = 1.0f + 0.10f * progress.coerceIn(0f, 1f) + 0.06f * intensity.coerceIn(0f, 1f)
            }
            MusicMood.GAME_OVER -> { targetVolume = 0.09f; targetTempo = 0.50f }
        }
    }

    private fun drainRequests() {
        while (true) {
            val r = requests.poll() ?: break
            var slot = 0
            for (i in 0 until MAX_VOICES) {
                if (voiceKind[i] == 0) { slot = i; break }
            }
            voiceKind[slot] = r[0].toInt()
            voiceStart[slot] = sampleN
            voiceParam[slot] = r[1]
        }
    }

    private fun square(phase: Float): Float = if (phase - floor(phase) < 0.5f) 1f else -1f

    private fun triangle(phase: Float): Float = 4f * kotlin.math.abs(phase - floor(phase + 0.5f)) - 1f

    private fun pulse(phase: Float, duty: Float): Float = if (phase - floor(phase) < duty) 1f else -1f

    private fun render(noise: Float): Float {
        // Stimmung weich überblenden
        volume += (targetVolume - volume) * 0.00015f
        tempo += (targetTempo - tempo) * 0.00008f
        pos += tempo / STEP_SAMPLES
        val stepIdx = pos.toLong()
        val step = (stepIdx % 64).toInt()
        val t = (pos - stepIdx).toFloat() * STEP_SECONDS // Zeit seit Beginn der 16tel-Note
        val pitch = sqrt(tempo.coerceAtMost(1f)) // langsamer = tiefer, wie ein auslaufendes Band (schneller bleibt gleich hoch)
        val bar = step / 16
        val s16 = step % 16
        val inten = intensity
        val prog = progress
        // Stufen mit der Strecke: 1 = Melodie, 2 = dichteres Schlagzeug, 3 = treibender Bass
        val stage = when {
            mood != MusicMood.PLAYING && mood != MusicMood.GAME_OVER -> 0
            prog >= 0.75f -> 3
            prog >= 0.45f -> 2
            prog >= 0.15f -> 1
            else -> 0
        }
        val attack = (t * 400f).coerceAtMost(1f) // kurzes Einblenden gegen Knackser

        var music = 0f

        // Bass: Achtel, in jedem zweiten Takt-Halbteil mit Oktavsprung
        if (s16 % 2 == 0 || stage >= 3) {
            val octave = if (s16 % 8 == 6) 2f else 1f
            music += triangle(ROOTS[bar] * octave * pitch * t) * exp(-t * 5f) * attack * (if (s16 % 2 == 0) 0.30f else 0.18f)
        }

        // Melodie ab Stufe 1: Töne klingen bis zur nächsten Note nach
        if (stage >= 1) {
            var k = 0
            while (k < 4 && MELODY[(step - k + 64) % 64] == 0f) k++
            if (k < 4) {
                val tn = t + k * STEP_SECONDS
                val f = MELODY[(step - k + 64) % 64] * pitch
                val a2 = ((tn) * 400f).coerceAtMost(1f)
                music += (pulse(f * tn, 0.5f) * 0.6f + triangle(f * tn) * 0.4f) * exp(-tn * 3.5f) * a2 * 0.075f
            }
        }

        // Arpeggio über den Akkord, bei hohem Tempo eine Oktave höher in jeder zweiten Takthälfte
        val high = if ((inten > 0.5f || stage >= 3) && (s16 / 8) % 2 == 1) 2f else 1f
        val noteFreq = CHORDS[bar][ARP[s16 % 8]] * high * pitch
        music += pulse(noteFreq * t, 0.25f) * exp(-t * 11f) * attack * (0.045f + 0.03f * inten)

        // Schlagzeug
        if (s16 % 4 == 0) {
            val phase = 2f * PI.toFloat() * (45f * t + 90f * (1f - exp(-40f * t)) / 40f)
            music += sin(phase) * exp(-t * 16f) * 0.30f
        }
        if (s16 == 4 || s16 == 12 || (stage >= 2 && s16 == 14)) {
            music += (noise * exp(-t * 28f) * 0.5f + sin(2f * PI.toFloat() * 185f * t) * exp(-t * 35f) * 0.4f) * 0.14f
        }
        if (s16 % 2 == 1 || inten > 0.3f || stage >= 2) {
            music += noise * exp(-t * 90f) * (if (s16 % 2 == 1) 0.04f else 0.02f)
        }

        var out = music * volume * musicGain

        // Im Countdown steigt ein Ton an, der die neue Runde ankündigt
        if (mood == MusicMood.COUNTDOWN) {
            val p = countdownProgress.coerceIn(0f, 1f)
            riserPhase += (180f + 900f * p * p) / SAMPLE_RATE
            riserPhase -= floor(riserPhase)
            out += sin(2f * PI.toFloat() * riserPhase) * 0.12f * p * musicGain
        }

        out += effects(noise)
        sampleN++
        return out
    }

    private fun effects(noise: Float): Float {
        var out = 0f
        for (i in 0 until MAX_VOICES) {
            val kind = voiceKind[i]
            if (kind == 0) continue
            val age = (sampleN - voiceStart[i]) / SAMPLE_RATE.toFloat()
            val attack = (age * 600f).coerceAtMost(1f)
            when (kind) {
                KIND_COIN.toInt() -> {
                    // "Ding": zwei helle Töne kurz hintereinander, der zweite klingt nach
                    if (age > 0.5f) { voiceKind[i] = 0; continue }
                    val p = voiceParam[i]
                    val first = age < 0.065f
                    val f = (if (first) 987.77f else 1318.51f) * p
                    val env = if (first) 1f else exp(-(age - 0.065f) * 9f)
                    // leise, damit es bei vielen Coins nicht nervt
                    out += (pulse(f * age, 0.5f) * 0.025f + sin(2f * PI.toFloat() * f * 2f * age) * 0.015f) * env * attack * coinGain
                }
                KIND_DEATH.toInt() -> {
                    // Absturz: fallender Ton, dumpfer Schlag und Rauschen
                    if (age > 1.4f) { voiceKind[i] = 0; continue }
                    val cycles = 440f * (1f - exp(-3f * age)) / 3f
                    // gedämpft, damit der Absturz nicht erschreckt
                    out += square(cycles) * 0.06f * (1f - age / 1.4f) +
                        sin(2f * PI.toFloat() * 60f * age) * exp(-age * 4f) * 0.18f +
                        noise * exp(-age * 7f) * 0.10f
                }
                KIND_GO.toInt() -> {
                    // Start-Fanfare: kurzer aufsteigender Lauf
                    if (age > 0.7f) { voiceKind[i] = 0; continue }
                    val idx = (age / 0.07f).toInt().coerceAtMost(3)
                    val f = GO_NOTES[idx]
                    val local = age - idx * 0.07f
                    val env = exp(-local * (if (idx < 3) 12f else 4f))
                    out += pulse(f * age, 0.25f) * 0.18f * env * attack
                }
                KIND_POWER.toInt() -> {
                    if (age > 0.45f) { voiceKind[i] = 0; continue }
                    val idx = (age / 0.05f).toInt().coerceAtMost(POWER_NOTES.size - 1)
                    val f = POWER_NOTES[idx]
                    out += pulse(f * age, 0.5f) * 0.16f * exp(-(age - idx * 0.05f) * 10f) * attack
                }
                KIND_SHIELD.toInt() -> {
                    if (age > 0.5f) { voiceKind[i] = 0; continue }
                    out += noise * exp(-age * 9f) * 0.35f + square(220f * age * (1f - age)) * exp(-age * 8f) * 0.12f
                }
                KIND_BOOST.toInt() -> {
                    if (age > 0.5f) { voiceKind[i] = 0; continue }
                    val cycles = 300f * age + 900f * age * age
                    out += (noise * 0.18f + square(cycles) * 0.08f) * exp(-age * 5f) * attack
                }
                KIND_LAUNCH.toInt() -> {
                    if (age > 0.7f) { voiceKind[i] = 0; continue }
                    val cycles = 200f * age + 700f * age * age
                    out += pulse(cycles, 0.3f) * 0.14f * (1f - age / 0.7f) * attack
                }
                KIND_LIFE.toInt() -> {
                    if (age > 0.6f) { voiceKind[i] = 0; continue }
                    val idx = (age / 0.08f).toInt().coerceAtMost(LIFE_NOTES.size - 1)
                    val f = LIFE_NOTES[idx]
                    out += (pulse(f * age, 0.5f) * 0.14f + triangle(f * 2f * age) * 0.06f) * exp(-(age - idx * 0.08f) * 6f) * attack
                }
                else -> voiceKind[i] = 0
            }
        }
        return out
    }

    private companion object {
        const val SAMPLE_RATE = 22050
        const val BPM = 124
        const val BUFFER = 512
        const val MAX_VOICES = 8
        const val STEP_SECONDS = 60f / BPM / 4f // 16tel-Note
        const val STEP_SAMPLES = SAMPLE_RATE * STEP_SECONDS

        const val KIND_COIN = 1f
        const val KIND_DEATH = 2f
        const val KIND_GO = 3f
        const val KIND_POWER = 4f
        const val KIND_SHIELD = 5f
        const val KIND_BOOST = 6f
        const val KIND_LAUNCH = 7f
        const val KIND_LIFE = 8f

        // A5, C#6, E6, A6, E6, A6
        val LIFE_NOTES = floatArrayOf(880f, 1108.73f, 1318.5f, 1760f, 1318.5f, 1760f)

        // C6, E6, G6, C7, E7
        val POWER_NOTES = floatArrayOf(1046.5f, 1318.5f, 1568f, 2093f, 2637f)

        // Bass-Grundtöne Am, F, C, G (A2, F2, C3, G2)
        val ROOTS = floatArrayOf(110f, 87.31f, 130.81f, 98f)

        // Akkordtöne Am, F, C, G
        val CHORDS = arrayOf(
            floatArrayOf(220f, 261.63f, 329.63f, 440f),
            floatArrayOf(174.61f, 220f, 261.63f, 349.23f),
            floatArrayOf(261.63f, 329.63f, 392f, 523.25f),
            floatArrayOf(196f, 246.94f, 293.66f, 392f),
        )

        // Melodie über die vier Takte (A-Moll), 0 = Pause
        val MELODY = floatArrayOf(
            659.25f, 0f, 0f, 0f, 523.25f, 0f, 587.33f, 0f, 659.25f, 0f, 0f, 0f, 783.99f, 0f, 659.25f, 0f,
            698.46f, 0f, 0f, 0f, 659.25f, 0f, 523.25f, 0f, 440f, 0f, 0f, 0f, 523.25f, 0f, 0f, 0f,
            783.99f, 0f, 0f, 0f, 659.25f, 0f, 783.99f, 0f, 1046.5f, 0f, 0f, 0f, 987.77f, 0f, 783.99f, 0f,
            587.33f, 0f, 0f, 0f, 493.88f, 0f, 587.33f, 0f, 783.99f, 0f, 0f, 0f, 698.46f, 0f, 587.33f, 0f,
        )

        // Reihenfolge der Akkordtöne im Arpeggio
        val ARP = intArrayOf(0, 1, 2, 3, 2, 1, 2, 3)

        // C5, E5, G5, C6
        val GO_NOTES = floatArrayOf(523.25f, 659.25f, 783.99f, 1046.5f)
    }
}
