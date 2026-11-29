package com.example.tiltrunner.game

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** Eingaben pro Frame. steer und throttle liegen jeweils in -1..1. */
data class GameInput(val steer: Float = 0f, val throttle: Float = 0f, val jump: Boolean = false)

/**
 * Reine Spiellogik ohne Android- und libGDX-Abhängigkeiten.
 * Die Kugel bewegt sich entlang der Strecke: s = Strecke, u = seitlicher Abstand von der Mitte
 * (positiv = rechts), y = absolute Höhe relativ zur Streckenmittellinie. Bahnen haben einen Höhenversatz,
 * der nach jedem Doppeldecker-Abschnitt eine Stufe tiefer liegt (siehe Track.mainOffsetAt).
 */
class GameWorld(random: Random = Random.Default) {

    val track = Track(random)

    var s = 0f; private set
    var u = 0f; private set
    var vu = 0f; private set
    var y = 0f; private set
    var speed = MIN_SPEED; private set
    var gameOver = false; private set
    var inRondell = false; private set
    var rollAngle = 0f; private set
    var points = 0f; private set

    /** Eingesammelte Coins. */
    var coinCount = 0; private set

    /** Spielzeit in Sekunden (die Pendel schwingen danach). */
    var time = 0f; private set

    /** Wurde das Spiel durch ein Hindernis beendet? */
    var crashed = false; private set

    /** true, wenn die Kugel auf einer Bahn rollt (nicht springt oder fällt). */
    var grounded = true; private set

    /** Höhe der Bahn, auf der die Kugel zuletzt stand. */
    var groundLevel = 0f; private set

    /** Höhe der nächsten Bahn direkt unter der Kugel, oder NaN, wenn dort nichts mehr ist. */
    var supportBelow = Float.NaN; private set

    /** 0..1: wie weit die Kugel unter alle Bahnen ins Leere gefallen ist. */
    var deathProgress = 0f; private set

    private var vh = 0f
    private var sideJump = false // läuft gerade ein Seitensprung?
    private var fallFrom = Float.NaN // Höhe der Bahn, von der die Kugel gerade abgerollt ist
    private var lockedSpeed = 0f // Tempo, das während eines Sprungs gehalten wird (0 = nicht gesperrt)
    private var jumpBuffer = 0f // merkt sich einen Sprungwunsch kurz, falls er einen Moment zu früh kommt
    private var gravity = FALL_GRAVITY
    private val f = Frame()

    val score: Int get() = points.toInt()

    /** Wächst mit der Strecke: macht die Kugel etwas schneller. */
    val difficulty: Float get() = min(s / 4000f, 0.3f)

    fun update(dt: Float, input: GameInput) {
        if (gameOver) return
        val d = min(dt, 0.05f) // Aussetzer (z. B. nach Pause) nicht in einen Riesenschritt verwandeln

        val prevS = s
        track.frame(s, f)
        inRondell = f.banked

        // Tempo: Grundtempo ist 70 km/h, Zurücklehnen bremst nicht darunter. Nur nach vorn neigen beschleunigt.
        // Beschleunigt wird zügig, abgebremst (Gas wegnehmen) sanft.
        time += d
        val throttle = input.throttle.coerceIn(-1f, 1f)
        val target = if (lockedSpeed > 0f) {
            lockedSpeed
        } else {
            MIN_SPEED + (MAX_SPEED - MIN_SPEED) * (1f + difficulty) * max(0f, throttle)
        }
        val rate = if (target > speed) SPEED_RESPONSE_UP else SPEED_RESPONSE_DOWN
        if (lockedSpeed > 0f) speed = lockedSpeed else speed += (target - speed) * min(1f, d * rate)
        s += speed * d
        // Schneller fahren bringt mehr Punkte
        points += speed * speed * d / 40f
        rollAngle += speed * d / BALL_RADIUS

        // Seitlich: Neigung beschleunigt, Dämpfung bremst. In Kurven drückt die Fliehkraft nach außen
        // (Rechtskurve = nach links). Die Schräglage im Rondell mildert das, man muss aber selbst lenken.
        // Bei einem Seitensprung (Abzweigung, Seitenbahn) lenkt man in der Luft schwächer, wird aber kaum gebremst:
        // so trägt er weit. Bei normalen Sprüngen über Lücken bleibt alles wie am Boden.
        val airSide = !grounded && sideJump
        val steerGain = if (airSide) AIR_STEER else 1f
        val damping = if (airSide) LATERAL_DAMPING_AIR else LATERAL_DAMPING
        var a = input.steer.coerceIn(-1f, 1f) * STEER_ACCEL * steerGain - vu * damping
        a -= f.curvature * speed * speed * (if (inRondell) BANK_RELIEF else 1f)
        vu += a * d
        u += vu * d

        // Sprung: Der Wunsch wird kurz gemerkt, damit ein etwas zu früher Tipp oder Ruck nicht verloren geht
        jumpBuffer = if (input.jump) JUMP_BUFFER else max(0f, jumpBuffer - d)
        if (jumpBuffer > 0f && grounded && jumpAllowed()) {
            jumpBuffer = 0f
            // Sprungweite ist unabhängig vom Tempo, damit Lücken immer gleich überspringbar sind
            val airTime = JUMP_DISTANCE / max(speed, MIN_SPEED)
            vh = 4f * JUMP_HEIGHT / airTime
            gravity = 8f * JUMP_HEIGHT / (airTime * airTime)
            grounded = false
            // Im Sprung bleibt das Tempo gleich, sonst käme man bei Neigungsänderung nicht auf die andere Seite
            lockedSpeed = speed
            // Seitensprung: wer in einer Abzweigung oder auf einer Seitenbahn beim Absprung kippt, springt schräg
            sideJump = track.forks.any { s >= it.s0 && s <= it.s1 } || track.isOnSideLane(s, groundLevel)
            if (sideJump) vu += input.steer.coerceIn(-1f, 1f) * JUMP_SIDE_BOOST
        }

        // Vertikal: Schwerkraft, dann Landung auf der obersten Bahn, die die Kugel von oben durchquert hat
        val prevY = y
        val wasGrounded = grounded
        vh -= gravity * d
        y += vh * d
        if (vh <= 0f) {
            var best = Float.NaN
            if (track.isSolid(s, u)) best = considerSupport(best, track.mainOffsetAt(s), prevY)
            if (track.lowerSolid(s, u)) best = considerSupport(best, track.lowerOffsetAt(s), prevY)
            if (track.sideSolid(s, u)) best = considerSupport(best, track.sideOffsetAt(s), prevY)
            if (!best.isNaN()) {
                y = best
                vh = 0f
                grounded = true
                groundLevel = best
                gravity = FALL_GRAVITY
                lockedSpeed = 0f
                // Die Landung nach einem Seitensprung fängt den Großteil der Seitwärtsbewegung ab,
                // damit man nicht über die Spur hinausrollt
                if (!wasGrounded && sideJump) vu *= LANDING_GRIP
                sideJump = false
                fallFrom = Float.NaN
            } else {
                // Von der Kante gerollt: ab jetzt zählt nur eine Bahn, die deutlich tiefer liegt. Sonst würde die
                // Kugel bei hohem Tempo auf der anderen Seite einer Lücke wieder aufsetzen, bevor sie gefallen ist.
                if (wasGrounded) fallFrom = groundLevel
                grounded = false
            }
        } else {
            grounded = false
        }

        updateSupportBelow()
        checkObstacles(prevS)
        collectCoins()

        // Ganz ins Leere gefallen: unter alle Bahnen
        val lowest = track.lowestAt(s)
        deathProgress = ((lowest - y) / -FALL_DEATH_DEPTH).coerceIn(0f, 1f)
        if (y < lowest + FALL_DEATH_DEPTH) gameOver = true

        track.ensure(s + Track.LOOKAHEAD)
        track.prune(s)
    }

    /** Eine Bahn auf Höhe level trägt die Kugel, wenn sie von oben (höchstens STEP darunter) kam und jetzt darunter ist. */
    private fun considerSupport(best: Float, level: Float, prevY: Float): Float {
        if (level > prevY + STEP || level < y) return best
        if (!fallFrom.isNaN() && level > fallFrom - FALL_CATCH_DEPTH) return best
        return if (best.isNaN() || level > best) level else best
    }

    /** Kollision mit Hindernissen auf der Hauptbahn. */
    private fun checkObstacles(prevS: Float) {
        if (track.isOnLower(s, groundLevel)) return // unten gibt es keine Hindernisse
        for (o in track.obstacles) {
            // Auch Hindernisse treffen, die zwischen zwei Frames übersprungen würden
            if (o.s < min(prevS, s) - 1.2f || o.s > max(prevS, s) + 1.2f) continue
            val rel = y - track.mainOffsetAt(o.s) // Höhe über der Bahn des Hindernisses
            val hit = when (o.kind) {
                ObstacleKind.BLOCK, ObstacleKind.BAR ->
                    o.s + o.halfLen + BALL_RADIUS * 0.5f > min(prevS, s) && o.s - o.halfLen - BALL_RADIUS * 0.5f < max(prevS, s) &&
                        abs(o.u - u) < o.halfW + BALL_RADIUS * 0.8f &&
                        rel < o.height - 0.02f && rel > -0.5f
                ObstacleKind.PENDULUM -> {
                    val pu = o.pendulumU(time)
                    o.s + Obstacle.PENDULUM_RADIUS > min(prevS, s) && o.s - Obstacle.PENDULUM_RADIUS < max(prevS, s) &&
                        hypot(u - pu, rel + BALL_RADIUS - Obstacle.PENDULUM_HEIGHT) < Obstacle.PENDULUM_RADIUS + BALL_RADIUS
                }
            }
            if (hit) {
                crashed = true
                gameOver = true
                return
            }
        }
    }

    private fun collectCoins() {
        for (c in track.coins) {
            if (c.taken || abs(c.s - s) > 1.2f) continue
            val surface = when (c.layer) {
                0 -> track.mainOffsetAt(c.s)
                1 -> track.lowerOffsetAt(c.s)
                else -> track.sideOffsetAt(c.s)
            }
            val dy = surface + c.h - (y + BALL_RADIUS)
            val ds = c.s - s
            val du = c.u - u
            if (ds * ds + du * du + dy * dy < COIN_PICKUP_RADIUS * COIN_PICKUP_RADIUS) {
                c.taken = true
                coinCount++
                points += COIN_POINTS
            }
        }
    }

    private fun updateSupportBelow() {
        var best = Float.NaN
        if (track.isSolid(s, u)) {
            val lvl = track.mainOffsetAt(s)
            if (lvl <= y + 0.05f) best = lvl
        }
        if (track.sideSolid(s, u)) {
            val lvl = track.sideOffsetAt(s)
            if (lvl <= y + 0.05f && (best.isNaN() || lvl > best)) best = lvl
        }
        if (track.lowerSolid(s, u)) {
            val lvl = track.lowerOffsetAt(s)
            if (lvl <= y + 0.05f && (best.isNaN() || lvl > best)) best = lvl
        }
        supportBelow = best
    }

    /** Springen geht nur kurz vor einer komplett unterbrochenen Bahn, nicht bei Teil-Lücken oder Abzweigungen. */
    private fun jumpAllowed(): Boolean {
        // Auf der Seitenbahn darf man immer springen, um wieder auf die Hauptbahn zu kommen
        if (track.isOnSideLane(s, groundLevel)) return true
        // In Abzweigungen darf man auf eine andere Spur springen, falls man auf der falschen ist
        if (track.forks.any { s >= it.s0 && s <= it.s1 }) return true
        val range = max(JUMP_ALLOW_RANGE, speed * 0.7f)
        if (track.isOnLower(s, groundLevel)) return track.lowGaps.any { it.full && it.s1 > s && it.s0 - s <= range }
        return track.gaps.any { it.full && it.s1 > s && it.s0 - s <= range } ||
            track.obstacles.any { it.kind == ObstacleKind.BAR && it.s + 0.5f > s && it.s - s <= range }
    }

    companion object {
        const val MIN_SPEED = 110f / 3.6f // Grundtempo: 110 km/h
        const val MAX_SPEED = 150f / 3.6f // Höchsttempo ohne Schwierigkeitszuschlag
        const val SPEED_RESPONSE_UP = 12f
        const val SPEED_RESPONSE_DOWN = 2.2f
        const val BANK_RELIEF = 0.45f // Anteil der Fliehkraft, der in der schrägen Rondell-Bahn übrig bleibt
        const val STEER_ACCEL = 40f
        const val LATERAL_DAMPING = 7f
        const val LATERAL_DAMPING_AIR = 1.5f
        const val AIR_STEER = 0.5f
        const val JUMP_SIDE_BOOST = 5f
        const val LANDING_GRIP = 0.35f
        const val JUMP_ALLOW_RANGE = 32f
        const val JUMP_BUFFER = 0.3f
        const val JUMP_DISTANCE = 13f
        const val JUMP_HEIGHT = 1.1f
        const val FALL_GRAVITY = 25f
        const val FALL_DEATH_DEPTH = -6f
        const val STEP = 0.1f
        const val FALL_CATCH_DEPTH = 0.5f
        const val BALL_RADIUS = 0.22f
        const val COIN_PICKUP_RADIUS = 0.8f
        const val COIN_POINTS = 50
    }
}
