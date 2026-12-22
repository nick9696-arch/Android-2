package com.example.tiltrunner.game

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Eingaben pro Frame. steer liegt in -1..1. */
data class GameInput(val steer: Float = 0f, val jump: Boolean = false)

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

    // Boni: Restzeit in Sekunden (0 = aus) bzw. Schild vorhanden
    var magnetTime = 0f; private set
    var turboTime = 0f; private set
    var doubleTime = 0f; private set

    /** Restzeit des Tempostoßes vom Beschleunigungsstreifen. */
    var boostTime = 0f; private set

    /** Wie oft in diesem Lauf schon weitergespielt wurde (zweites Leben). */
    var revives = 0; private set
    var hasShield = false; private set

    /** Kurz unverwundbar, nachdem der Schild einen Aufprall abgefangen hat. */
    var invulnTime = 0f; private set

    // Zähler für Ereignisse, damit das Spiel passende Töne abspielen kann
    var powerUpsCollected = 0; private set
    var lastPower: PowerKind? = null; private set
    var shieldBreaks = 0; private set
    var boostsTaken = 0; private set
    var livesFound = 0; private set
    var launches = 0; private set
    var smashes = 0; private set

    private var vh = 0f
    private var hopping = false // läuft gerade ein Spursprung?
    private var fallFrom = Float.NaN // Höhe der Bahn, von der die Kugel gerade abgerollt ist
    private var lockedSpeed = 0f // Tempo, das während eines Sprungs gehalten wird (0 = nicht gesperrt)
    private var jumpBuffer = 0f // merkt sich einen Sprungwunsch kurz, falls er einen Moment zu früh kommt
    private var gravity = FALL_GRAVITY
    private val f = Frame()

    val score: Int get() = points.toInt()

    /**
     * Grundtempo: 110 km/h und dann gleichmäßig schneller, 5 km/h je 5000 m, höchstens 180 km/h.
     * Die Kugel beschleunigt nur noch von selbst (und kurz durch Boost oder Turbo).
     */
    val minSpeed: Float get() = min(MIN_SPEED + MIN_SPEED_STEP * max(0f, s) / MIN_SPEED_EVERY, MAX_SPEED)

    /** Lenkkraft bei voller Neigung. Wächst etwas mit dem Tempo, damit man auch schnell noch rechtzeitig ausweicht. */
    val steerAccel: Float get() = STEER_ACCEL * (1f + STEER_SPEED_GAIN * max(0f, speed / MIN_SPEED - 1f))

    /**
     * Tempo, mit dem die Fliehkraft in Kurven rechnet. Es wächst nur zum Teil mit dem echten Tempo: Sonst wären
     * die Kurven bei hohem Tempo auch mit voller Neigung nicht mehr zu halten.
     */
    val curveSpeed: Float get() = MIN_SPEED + (speed - MIN_SPEED) * CURVE_SPEED_SHARE

    fun update(dt: Float, input: GameInput) {
        if (gameOver) return
        val d = min(dt, 0.05f) // Aussetzer (z. B. nach Pause) nicht in einen Riesenschritt verwandeln

        val prevS = s
        track.frame(s, f)
        inRondell = f.banked
        magnetTime = max(0f, magnetTime - d)
        turboTime = max(0f, turboTime - d)
        doubleTime = max(0f, doubleTime - d)
        boostTime = max(0f, boostTime - d)
        invulnTime = max(0f, invulnTime - d)

        // Tempo: läuft von selbst gleichmäßig hoch (siehe minSpeed). Boost und Turbo geben kurz mehr, danach geht es
        // sanft zurück.
        time += d
        val target = when {
            lockedSpeed > 0f -> lockedSpeed
            turboTime > 0f -> max(TURBO_SPEED, minSpeed)
            boostTime > 0f -> max(minSpeed, BOOST_SPEED)
            else -> minSpeed
        }
        val rate = if (target > speed) SPEED_RESPONSE_UP else SPEED_RESPONSE_DOWN
        if (lockedSpeed > 0f) speed = lockedSpeed else speed += (target - speed) * min(1f, d * rate)
        speed = speed.coerceAtMost(MAX_SPEED)
        s += speed * d
        // Beschleunigungsstreifen: sofort auf Boost-Tempo, das ein paar Sekunden hält und dann sanft abklingt
        for (z in track.zones) {
            if (z.kind == ZoneKind.BOOST && prevS < z.s1 && s >= z.s0 && !z.triggered && y > groundLevel - 0.3f) {
                z.triggered = true
                boostTime = BOOST_TIME
                speed = min(max(speed, BOOST_SPEED), MAX_SPEED)
                boostsTaken++
            }
        }
        // Schneller fahren bringt mehr Punkte
        points += speed * speed * d / 40f
        rollAngle += speed * d / BALL_RADIUS

        // Seitlich: Neigung beschleunigt, Dämpfung bremst. In Kurven drückt die Fliehkraft nach außen
        // (Rechtskurve = nach links). Die Schräglage im Rondell mildert das, man muss aber selbst lenken.
        // Ein Spursprung (Abzweigung, Seitenbahn) fliegt auf fester Bahn genau zur Zielspur, ohne Lenken.
        val inTunnel = track.zoneAt(s, ZoneKind.TUNNEL) != null
        if (!(hopping && !grounded)) {
            var a = input.steer.coerceIn(-1f, 1f) * steerAccel - vu * LATERAL_DAMPING
            // Im Turbo hält die Kugel in Kurven deutlich besser
            a -= f.curvature * curveSpeed * curveSpeed * (if (inRondell || abs(f.bank) > BANKED_FROM) BANK_RELIEF else 1f) * (if (turboTime > 0f) TURBO_GRIP else 1f)
            // Kippbahn zieht zur tieferen Seite
            if (grounded) a += track.tiltSlopeAt(s, time) * TILT_PULL
            // In der Röhre zieht die Schwerkraft von der Wand zurück nach unten
            if (inTunnel) a -= TUBE_GRAVITY * sin(u / Track.TUNNEL_RADIUS)
            vu += a * d
        }
        u += vu * d
        if (inTunnel && abs(u) > Track.TUNNEL_LIMIT) {
            u = if (u > 0f) Track.TUNNEL_LIMIT else -Track.TUNNEL_LIMIT
            vu = 0f
        }

        // Sprung: Der Wunsch wird kurz gemerkt, damit ein etwas zu früher Tipp oder Ruck nicht verloren geht
        jumpBuffer = if (input.jump) JUMP_BUFFER else max(0f, jumpBuffer - d)
        if (jumpBuffer > 0f && grounded && jumpAllowed()) {
            jumpBuffer = 0f
            // Sprungweite ist unabhängig vom Tempo, damit Lücken immer gleich überspringbar sind
            val airTime = JUMP_DISTANCE / max(speed, MIN_SPEED)
            // Spursprung: von der Seitenbahn zurück auf die Hauptbahn (höher, damit die Stufe sicher klappt)
            // oder in einer Abzweigung auf die Nachbarspur in Kipprichtung
            var height = JUMP_HEIGHT
            var hopTarget = Float.NaN
            var rise = 0f
            val lane = track.sideLaneAt(s)
            val fork = track.forkAt(s)
            if (lane != null && track.isOnSideLane(s, groundLevel)) {
                hopTarget = if (lane.side > 0) track.uMaxAt(s) - HOP_EDGE_MARGIN else track.uMinAt(s) + HOP_EDGE_MARGIN
                height = SIDE_HOP_HEIGHT
                rise = track.mainOffsetAt(s) - groundLevel
            } else if (fork != null) {
                hopTarget = track.forkHopTarget(fork, u, input.steer)
            }
            vh = 4f * height / airTime
            gravity = 8f * height / (airTime * airTime)
            grounded = false
            // Im Sprung bleibt das Tempo gleich, sonst käme man bei Neigungsänderung nicht auf die andere Seite
            lockedSpeed = speed
            if (!hopTarget.isNaN()) {
                // Anteil der Flugzeit bis zur Landung auf der (evtl. höheren) Zielbahn
                val landAt = (1f + sqrt(max(0f, 1f - rise / height))) / 2f
                vu = (hopTarget - u) / (landAt * airTime)
                hopping = true
            }
        }

        // Vertikal: Schwerkraft, dann Landung auf der obersten Bahn, die die Kugel von oben durchquert hat
        val prevY = y
        val wasGrounded = grounded
        vh -= gravity * d
        y += vh * d
        if (vh <= 0f) {
            var best = Float.NaN
            // Im Turbo schwebt die Kugel über Lücken hinweg; auf der Schanze steigt der Boden an
            val mainOk = track.isSolid(s, u) || (turboTime > 0f && track.withinEdges(s, u))
            if (mainOk) best = considerSupport(best, track.mainOffsetAt(s) + track.rampHeightAt(s, u), prevY)
            if (track.lowerSolid(s, u)) best = considerSupport(best, track.lowerOffsetAt(s), prevY)
            if (track.sideSolid(s, u)) best = considerSupport(best, track.sideOffsetAt(s), prevY)
            if (!best.isNaN()) {
                y = best
                vh = 0f
                grounded = true
                groundLevel = best
                gravity = FALL_GRAVITY
                lockedSpeed = 0f
                // Nach einem Spursprung bleibt man in der Zielspur stehen statt weiterzurollen
                if (!wasGrounded && hopping) vu = 0f
                hopping = false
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

        // Sprungschanze: wer oben über die Kante fährt, wird hoch und weit geschleudert
        val rampLeft = track.zones.firstOrNull { it.kind == ZoneKind.RAMP && prevS <= it.s1 && s > it.s1 }
        if (rampLeft != null && y > track.mainOffsetAt(s) + Track.RAMP_HEIGHT * 0.5f && track.withinEdges(s, u)) {
            grounded = false
            vh = Track.RAMP_LAUNCH
            gravity = Track.RAMP_GRAVITY
            lockedSpeed = speed
            fallFrom = Float.NaN
            launches++
        }

        updateSupportBelow()
        checkObstacles(prevS)
        collectCoins(d, s - prevS)
        collectPowerUps()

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

    /**
     * Zweites Leben: Die Kugel wird ein Stück weiter vorn auf eine sichere, gerade Stelle der Hauptbahn
     * gesetzt (keine Lücken, Hindernisse oder Sonderabschnitte) und ist kurz unverwundbar.
     */
    fun revive() {
        var target = s + 5f
        while (!safeRestart(target) && target < s + 800f) target += 2f
        track.ensure(target + Track.LOOKAHEAD)
        s = target
        u = track.targetU(s)
        vu = 0f
        vh = 0f
        y = track.mainOffsetAt(s)
        groundLevel = y
        grounded = true
        gravity = FALL_GRAVITY
        lockedSpeed = 0f
        hopping = false
        fallFrom = Float.NaN
        jumpBuffer = 0f
        speed = minSpeed
        // Laufende Boni enden mit dem Absturz (der Schild bleibt, er wurde nicht verbraucht)
        magnetTime = 0f
        turboTime = 0f
        doubleTime = 0f
        boostTime = 0f
        coinCount = 0 // nach jedem Absturz fängt der Coin-Zähler von vorn an
        gameOver = false
        crashed = false
        deathProgress = 0f
        invulnTime = REVIVE_GRACE
        revives++
        updateSupportBelow()
    }

    private fun safeRestart(at: Float): Boolean {
        val a = at - 5f
        val b = at + REVIVE_CLEAR
        track.ensure(b + 10f)
        if (track.gaps.any { it.s1 >= a && it.s0 <= b }) return false
        if (track.forks.any { it.s1 >= a && it.s0 <= b }) return false
        if (track.decks.any { it.s1 >= a && it.s0 <= b }) return false
        if (track.zones.any { it.s1 >= a && it.s0 <= b }) return false
        if (track.obstacles.any { it.s >= a && it.s <= b }) return false
        var x = a
        while (x <= b) {
            if (track.sampleAtIndex(track.indexOf(x)).banked) return false
            x += 2f
        }
        return true
    }

    /** Nur für Tests: Bonus direkt auslösen. */
    internal fun activatePower(kind: PowerKind) = applyPower(kind)

    private fun applyPower(kind: PowerKind) {
        when (kind) {
            PowerKind.MAGNET -> magnetTime = MAGNET_TIME
            PowerKind.SHIELD -> hasShield = true
            PowerKind.TURBO -> turboTime = TURBO_TIME
            PowerKind.DOUBLE -> doubleTime = DOUBLE_TIME
            PowerKind.LIFE -> livesFound++
        }
        lastPower = kind
        powerUpsCollected++
    }

    private fun collectPowerUps() {
        for (p in track.powerUps) {
            if (p.taken || abs(p.s - s) > 1.5f) continue
            val dy = track.mainOffsetAt(p.s) + POWER_HEIGHT - (y + BALL_RADIUS)
            val ds = p.s - s
            val du = p.u - u
            if (ds * ds + du * du + dy * dy < POWER_PICKUP_RADIUS * POWER_PICKUP_RADIUS) {
                p.taken = true
                applyPower(p.kind)
            }
        }
    }

    /** Kollision mit Hindernissen auf der Hauptbahn. Schild und Turbo zerschmettern sie. */
    private fun checkObstacles(prevS: Float) {
        if (track.isOnLower(s, groundLevel)) return // unten gibt es keine Hindernisse
        for (o in track.obstacles) {
            if (o.smashed) continue
            // Auch Hindernisse treffen, die zwischen zwei Frames übersprungen würden
            if (o.s < min(prevS, s) - 1.2f || o.s > max(prevS, s) + 1.2f) continue
            val rel = y - track.mainOffsetAt(o.s) // Höhe über der Bahn des Hindernisses
            val hit = when (o.kind) {
                ObstacleKind.BLOCK, ObstacleKind.BAR, ObstacleKind.SLIDER ->
                    o.s + o.halfLen + BALL_RADIUS * 0.5f > min(prevS, s) && o.s - o.halfLen - BALL_RADIUS * 0.5f < max(prevS, s) &&
                        abs(o.currentU(time) - u) < o.halfW + BALL_RADIUS * 0.8f &&
                        rel < o.height - 0.02f && rel > -0.5f
                ObstacleKind.PENDULUM -> {
                    val pu = o.pendulumU(time)
                    o.s + Obstacle.PENDULUM_RADIUS > min(prevS, s) && o.s - Obstacle.PENDULUM_RADIUS < max(prevS, s) &&
                        hypot(u - pu, rel + BALL_RADIUS - Obstacle.PENDULUM_HEIGHT) < Obstacle.PENDULUM_RADIUS + BALL_RADIUS
                }
            }
            if (hit) {
                when {
                    turboTime > 0f || invulnTime > 0f -> {
                        o.smashed = true
                        smashes++
                    }
                    hasShield -> {
                        // Der Schild fängt den Aufprall ab und ist dann verbraucht
                        hasShield = false
                        o.smashed = true
                        invulnTime = SHIELD_GRACE
                        shieldBreaks++
                    }
                    else -> {
                        crashed = true
                        gameOver = true
                        return
                    }
                }
            }
        }
    }

    private fun collectCoins(d: Float, step: Float) {
        for (c in track.coins) {
            if (c.taken) continue
            val surface = when (c.layer) {
                0 -> track.mainOffsetAt(c.s)
                1 -> track.lowerOffsetAt(c.s)
                else -> track.sideOffsetAt(c.s)
            }
            // Magnet: Coins in der Nähe fliegen zur Kugel
            if (magnetTime > 0f && !c.attracted && c.s - s in -1f..MAGNET_REACH && abs(c.u - u) < MAGNET_WIDTH &&
                abs(surface + c.h - y) < 6f
            ) {
                c.attracted = true
            }
            if (c.attracted) {
                // Mit der Kugel mitbewegen und dabei heranziehen. Sonst bleibt der Coin bei hohem Tempo
                // ein Stück hinter der Kugel hängen und wird nie eingesammelt.
                c.s += step
                val keep = 1f - min(1f, d * MAGNET_PULL)
                c.s = s + (c.s - s) * keep
                c.u = u + (c.u - u) * keep
                val hBall = y + BALL_RADIUS - surface
                c.h = hBall + (c.h - hBall) * keep
            }
            if (abs(c.s - s) > 1.2f) continue
            val dy = surface + c.h - (y + BALL_RADIUS)
            val ds = c.s - s
            val du = c.u - u
            // Vom Magneten geholte Coins zählen, sobald sie bei der Kugel sind (Höhe egal, z. B. an der Röhrenwand)
            val dh = if (c.attracted) 0f else dy
            if (ds * ds + du * du + dh * dh < COIN_PICKUP_RADIUS * COIN_PICKUP_RADIUS) {
                c.taken = true
                val worth = if (doubleTime > 0f) 2 else 1
                coinCount += worth
                points += COIN_POINTS * worth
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
        // Auf der Schanze übernimmt die Schanze den Sprung
        if (track.zoneAt(s, ZoneKind.RAMP) != null) return false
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
        const val BOOST_SPEED = 165f / 3.6f // Tempo nach dem Beschleunigungsstreifen
        const val BOOST_TIME = 2.5f
        const val REVIVE_GRACE = 2.5f // so lange ist man nach dem Weiterspielen unverwundbar
        const val REVIVE_CLEAR = 45f // so viel freie Bahn liegt nach dem Weiterspielen vor einem
        const val MIN_SPEED = 110f / 3.6f // Grundtempo: 110 km/h
        const val MAX_SPEED = 180f / 3.6f // Höchsttempo, auch mit Neigung und Boost nicht mehr
        const val MIN_SPEED_STEP = 5f / 3.6f // so viel steigt das Mindesttempo ...
        const val MIN_SPEED_EVERY = 5000f // ... alle so viele Meter
        const val SPEED_RESPONSE_UP = 12f
        const val SPEED_RESPONSE_DOWN = 2.2f
        const val BANKED_FROM = 0.1f // ab dieser Schräglage zählt die Bahn als geneigt
        const val BANK_RELIEF = 0.45f // Anteil der Fliehkraft, der in der schrägen Rondell-Bahn übrig bleibt
        const val STEER_ACCEL = 46f
        const val STEER_SPEED_GAIN = 0.35f
        const val CURVE_SPEED_SHARE = 0.25f
        const val LATERAL_DAMPING = 7f
        const val SIDE_HOP_HEIGHT = 1.9f
        const val HOP_EDGE_MARGIN = 0.9f
        const val JUMP_ALLOW_RANGE = 32f
        const val JUMP_BUFFER = 0.3f
        const val JUMP_DISTANCE = 13f
        const val JUMP_HEIGHT = 1.1f
        const val FALL_GRAVITY = 25f
        const val FALL_DEATH_DEPTH = -6f
        const val STEP = 0.4f // so viel darf die Bahn von einem Frame zum nächsten ansteigen (Schanze)
        const val TURBO_SPEED = 170f / 3.6f
        const val TURBO_TIME = 3f
        const val TURBO_GRIP = 0.35f
        const val MAGNET_TIME = 8f
        const val MAGNET_REACH = 14f
        const val MAGNET_WIDTH = 7f
        const val MAGNET_PULL = 9f
        const val DOUBLE_TIME = 10f
        const val SHIELD_GRACE = 0.8f
        const val POWER_HEIGHT = 0.6f
        const val POWER_PICKUP_RADIUS = 1.0f
        const val TILT_PULL = 34f
        const val TUBE_GRAVITY = 26f
        const val FALL_CATCH_DEPTH = 0.5f
        const val BALL_RADIUS = 0.22f
        const val COIN_PICKUP_RADIUS = 0.8f
        const val COIN_POINTS = 50
    }
}
