package com.example.tiltrunner.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import com.example.tiltrunner.gl.GameControls
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Liest Neigung und Ruck aus den Sensoren.
 *
 * - Neigung: Schwerkraftvektor (TYPE_GRAVITY, Fallback: Tiefpass auf dem Beschleunigungssensor).
 * - Ruck: lineare Beschleunigung ohne Schwerkraft, projiziert auf "oben" (Gegenrichtung der Schwerkraft).
 *   So zählt der Ruck nach oben unabhängig davon, wie schräg das Handy gehalten wird,
 *   und Neigen löst keinen Sprung aus.
 */
class MotionInput(context: Context) : SensorEventListener, GameControls {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val linearSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val useDedicatedSensors = gravitySensor != null && linearSensor != null

    /** Ab dieser Beschleunigung nach oben (m/s²) zählt ein Ruck als Sprung. */
    @Volatile var jumpThreshold = 3.5f

    override val hasSensors: Boolean get() = useDedicatedSensors || accelSensor != null

    // Gefilterte Schwerkraft (zeigt in der Messkonvention von Android nach oben)
    private var gx = 0f
    private var gy = 9.81f
    private var gz = 0f
    private var haveGravity = false

    // Neigung relativ zur kalibrierten Haltung (0 = Haltung beim Start). Funktioniert in jeder Lage,
    // z. B. auch im Liegen mit dem Handy schräg über dem Kopf.
    @Volatile private var roll = 0f
    @Volatile private var pitch = 0f

    // Grundlinie fürs Gas: folgt einer aufrechteren Haltung schnell, einer nach vorn gekippten nur sehr langsam.
    // So bleibt das Gas angenehm, wenn man sich nach dem Start anders hinsetzt oder das Handy anders hält.
    @Volatile private var pitchBase = 0f

    // Bezugssystem aus der Kalibrierung, in Gerätekoordinaten:
    // up = Richtung "oben" in neutraler Haltung, right = Geräte-x-Achse waagerecht gemacht,
    // forward = right x up (bei aufrechtem Handy: Oberkante vom Körper weg).
    private var upX = 0f; private var upY = 1f; private var upZ = 0f
    private var rightX = 1f; private var rightY = 0f; private var rightZ = 0f
    private var fwdX = 0f; private var fwdY = 0f; private var fwdZ = 1f

    private val jumpFlag = AtomicBoolean(false)
    private val calibrateRequested = AtomicBoolean(false)

    // Richtung "Bildschirm rechts" in Gerätekoordinaten. Bei Handys ist das die x-Achse; bei Tablets, deren
    // Grundausrichtung quer ist, liegt sie im Hochformat auf der y-Achse.
    private val screenRight: FloatArray = run {
        @Suppress("DEPRECATION")
        val rotation = (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.rotation
            ?: Surface.ROTATION_0
        when (rotation) {
            Surface.ROTATION_90 -> floatArrayOf(0f, 1f, 0f)
            Surface.ROTATION_180 -> floatArrayOf(-1f, 0f, 0f)
            Surface.ROTATION_270 -> floatArrayOf(0f, -1f, 0f)
            else -> floatArrayOf(1f, 0f, 0f)
        }
    }
    private var lastJumpNs = 0L

    fun start() {
        haveGravity = false
        if (useDedicatedSensors) {
            sensorManager.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_GAME)
            sensorManager.registerListener(this, linearSensor, SensorManager.SENSOR_DELAY_GAME)
        } else if (accelSensor != null) {
            sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() = sensorManager.unregisterListener(this)

    /**
     * Aktuelle Handyhaltung als "neutral" (geradeaus, Grundtempo) merken. Wird vom Spiel-Thread aufgerufen;
     * die eigentliche Rechnung passiert beim nächsten Sensorwert im Sensor-Thread, damit sich beide nicht stören.
     */
    override fun calibrate() {
        roll = 0f
        pitch = 0f
        pitchBase = 0f
        jumpFlag.set(false)
        calibrateRequested.set(true)
    }

    private fun applyCalibration() {
        val n = sqrt(gx * gx + gy * gy + gz * gz)
        if (haveGravity && n > 1f) {
            upX = gx / n; upY = gy / n; upZ = gz / n
            // "Bildschirm rechts" senkrecht zu "oben" machen
            val sx = screenRight[0]; val sy = screenRight[1]; val sz = screenRight[2]
            val dot = sx * upX + sy * upY + sz * upZ
            var rx = sx - dot * upX
            var ry = sy - dot * upY
            var rz = sz - dot * upZ
            val rn = sqrt(rx * rx + ry * ry + rz * rz)
            if (rn > 0.1f) { // sonst läge das Handy auf der Seite (Quermodus), das ist nicht vorgesehen
                rx /= rn; ry /= rn; rz /= rn
                rightX = rx; rightY = ry; rightZ = rz
                // forward = right x up
                fwdX = ry * upZ - rz * upY
                fwdY = rz * upX - rx * upZ
                fwdZ = rx * upY - ry * upX
            }
        }
        roll = 0f
        pitch = 0f
        pitchBase = 0f
    }

    /** -1 (links) .. 1 (rechts). */
    override fun steer(): Float = scaled(roll, deadzone = DEADZONE, full = STEER_FULL)

    /** -1 (zurück, langsamer) .. 1 (nach vorn, schneller). */
    override fun throttle(): Float {
        val v = scaled(pitch - pitchBase, deadzone = THROTTLE_DEADZONE, full = THROTTLE_FULL)
        // Gekrümmte Kennlinie: schon eine kleine Neigung bringt spürbar mehr Tempo
        return if (v > 0f) v.pow(0.7f) else v
    }

    /** true, wenn seit dem letzten Aufruf ein Ruck erkannt wurde. */
    override fun consumeJump(): Boolean = jumpFlag.getAndSet(false)

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GRAVITY -> updateGravity(e.values[0], e.values[1], e.values[2], smooth = SMOOTH)
            Sensor.TYPE_LINEAR_ACCELERATION -> detectJerk(e.values[0], e.values[1], e.values[2], e.timestamp)
            Sensor.TYPE_ACCELEROMETER -> {
                // Fallback: Schwerkraft per Tiefpass herausfiltern, Rest ist die lineare Beschleunigung
                val a = FALLBACK_LOWPASS
                val fx = if (haveGravity) a * gx + (1 - a) * e.values[0] else e.values[0]
                val fy = if (haveGravity) a * gy + (1 - a) * e.values[1] else e.values[1]
                val fz = if (haveGravity) a * gz + (1 - a) * e.values[2] else e.values[2]
                updateGravity(fx, fy, fz, smooth = 1f)
                detectJerk(e.values[0] - gx, e.values[1] - gy, e.values[2] - gz, e.timestamp)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateGravity(x: Float, y: Float, z: Float, smooth: Float) {
        if (!haveGravity) {
            gx = x; gy = y; gz = z; haveGravity = true
        } else {
            gx += (x - gx) * smooth
            gy += (y - gy) * smooth
            gz += (z - gz) * smooth
        }
        if (calibrateRequested.getAndSet(false)) applyCalibration()
        val norm = sqrt(gx * gx + gy * gy + gz * gz)
        if (norm < 1f) return
        // Die Sensoren messen die Gegenkraft zur Schwerkraft (Vektor zeigt nach oben). Zerlegt in das
        // Bezugssystem der Kalibrierung: cr = nach rechts, cf = nach vorn, cu = nach oben.
        // Ist die linke Seite tiefer, zeigt "rechts" nach oben und cr wird positiv: Minus = links.
        val cr = (gx * rightX + gy * rightY + gz * rightZ) / norm
        val cf = (gx * fwdX + gy * fwdY + gz * fwdZ) / norm
        val cu = (gx * upX + gy * upY + gz * upZ) / norm
        roll = -atan2(cr, cu)
        // Vorneigung unabhängig von der Seitenneigung messen: Beim kräftigen Lenken (Kippbahn, Kurven) würde sonst
        // auch der Vorwärtswinkel wachsen und ungewollt Gas geben.
        pitch = atan2(cf, sqrt(cu * cu + cr * cr))
        // Aufrechter gehalten als bisher: die Grundlinie zieht schnell mit. Weiter nach vorn gekippt: bleibt die Neigung
        // eine Weile als Gas erhalten und verfällt dann langsam, damit sich keine Dauer-Vollgas-Haltung einschleicht.
        pitchBase += (pitch - pitchBase) * (if (pitch < pitchBase) BASE_FOLLOW_DOWN else BASE_FOLLOW_UP)
    }

    private fun detectJerk(lx: Float, ly: Float, lz: Float, timestampNs: Long) {
        if (!haveGravity) return
        val norm = sqrt(gx * gx + gy * gy + gz * gz)
        if (norm < 1f) return
        val up = (lx * gx + ly * gy + lz * gz) / norm
        if (up > jumpThreshold && timestampNs - lastJumpNs > JUMP_COOLDOWN_NS) {
            lastJumpNs = timestampNs
            jumpFlag.set(true)
        }
    }

    private fun scaled(angle: Float, deadzone: Float, full: Float): Float {
        val a = Math.abs(angle)
        if (a < deadzone) return 0f
        val v = ((a - deadzone) / (full - deadzone)).coerceIn(0f, 1f)
        return if (angle < 0) -v else v
    }

    private companion object {
        const val SMOOTH = 0.3f
        const val BASE_FOLLOW_DOWN = 0.06f // pro Sensorwert, ca. 0,3 s bis zur neuen Haltung
        const val BASE_FOLLOW_UP = 0.0012f // ca. 15 Sekunden
        const val FALLBACK_LOWPASS = 0.9f
        const val JUMP_COOLDOWN_NS = 350_000_000L
        val DEADZONE = Math.toRadians(2.0).toFloat()
        val STEER_FULL = Math.toRadians(18.0).toFloat()
        val THROTTLE_DEADZONE = Math.toRadians(2.0).toFloat()
        val THROTTLE_FULL = Math.toRadians(9.0).toFloat()
    }
}
