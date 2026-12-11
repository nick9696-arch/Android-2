package com.example.tiltrunner.game

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GameWorldTest {

    private val frame = Frame()
    private val laneLo = FloatArray(2)
    private val laneHi = FloatArray(2)

    /** Wählt die Seite, auf der genug Platz ist (mind. 0,9 m) und die der aktuellen Position am nächsten liegt. */
    private fun pickSide(u: Float, leftRoom: Float, rightRoom: Float, leftTarget: Float, rightTarget: Float): Float {
        val leftOk = leftRoom >= 0.9f
        val rightOk = rightRoom >= 0.9f
        return when {
            leftOk && rightOk -> if (kotlin.math.abs(u - leftTarget) <= kotlin.math.abs(u - rightTarget)) leftTarget else rightTarget
            leftOk -> leftTarget
            rightOk -> rightTarget
            leftRoom >= rightRoom -> leftTarget
            else -> rightTarget
        }
    }

    /**
     * Einfacher Autopilot: hält die Spur (inklusive Ausgleich der Fliehkraft), weicht Teil-Lücken aus
     * und springt vor jeder durchgehenden Lücke.
     */
    private fun pilot(w: GameWorld, jumping: Boolean = true, throttle: Float = -1f): GameInput {
        w.track.frame(w.s, frame)
        val centrifugal = frame.curvature * w.speed * w.speed * (if (frame.banked) GameWorld.BANK_RELIEF else 1f) *
            (if (w.turboTime > 0f) GameWorld.TURBO_GRIP else 1f) -
            (if (w.grounded) w.track.tiltSlopeAt(w.s, w.time) * GameWorld.TILT_PULL else 0f)
        val throttleNow = throttle

        // Zielspur: in Abzweigungen die weiterführende Spur, auf einer unteren Diagonalbahn deren Mitte, sonst die Mitte
        var target = w.track.targetU(w.s + 4f)
        if (w.track.isOnLower(w.s, w.groundLevel)) {
            val n = w.track.lowerLanesAt(w.s + 4f, laneLo, laneHi)
            var best = Float.NaN
            for (k in 0 until n) {
                val c = (laneLo[k] + laneHi[k]) / 2f
                if (best.isNaN() || kotlin.math.abs(c - w.u) < kotlin.math.abs(best - w.u)) best = c
            }
            if (!best.isNaN()) target = best
        }

        // Im Flug über Landebahnen (hinter einer Schanze): zur nächsten Landebahn lenken
        if (!w.grounded && w.track.hasDeckAt(w.s) && !w.track.isSolid(w.s + 8f, w.u)) {
            val n = w.track.lowerLanesAt(w.s + 15f, laneLo, laneHi)
            var best = Float.NaN
            for (k in 0 until n) {
                val c = (laneLo[k] + laneHi[k]) / 2f
                if (best.isNaN() || kotlin.math.abs(c - w.u) < kotlin.math.abs(best - w.u)) best = c
            }
            if (!best.isNaN()) target = best
        }

        // Teil-Lücke voraus, die auf der Zielspur liegt: auf der freien Seite vorbeifahren
        val partial = if (w.track.isOnLower(w.s, w.groundLevel)) null else w.track.gaps
            .filter { !it.full && it.s1 > w.s && it.s0 - w.s < 36f && target in (it.u0 - 0.9f)..(it.u1 + 0.9f) }
            .minByOrNull { it.s0 }
        if (partial != null) {
            val lo = w.track.uMinAt(partial.s0)
            val hi = w.track.uMaxAt(partial.s0)
            val leftRoom = partial.u0 - lo
            val rightRoom = hi - partial.u1
            target = pickSide(w.u, leftRoom, rightRoom, (lo + partial.u0) / 2f, (partial.u1 + hi) / 2f)
        }

        // Hindernis voraus
        // Hindernisse gibt es nur auf der Hauptbahn, nicht auf der unteren Bahn
        val onLowerNow = w.track.isOnLower(w.s, w.groundLevel)
        val ob = if (onLowerNow) null else w.track.obstacles.filter { it.s > w.s - 0.6f && it.s - w.s < 32f }.minByOrNull { it.s }
        var barAhead = false
        // Solange eine Teil-Lücke direkt voraus oder unter einem liegt, bleibt man auf der gewählten Seite
        val gapBlocksLaneChange = w.track.gaps.any { !it.full && it.s1 + 0.5f > w.s && it.s0 - w.s < 9f }
        if (ob != null && !gapBlocksLaneChange) {
            val lo = w.track.uMinAt(ob.s)
            val hi = w.track.uMaxAt(ob.s)
            when (ob.kind) {
                ObstacleKind.BLOCK -> if (target in (ob.u - ob.halfW - 0.9f)..(ob.u + ob.halfW + 0.9f)) {
                    val leftRoom = ob.u - ob.halfW - lo
                    val rightRoom = hi - (ob.u + ob.halfW)
                    target = pickSide(w.u, leftRoom, rightRoom, (lo + ob.u - ob.halfW) / 2f, (ob.u + ob.halfW + hi) / 2f)
                }
                ObstacleKind.PENDULUM, ObstacleKind.SLIDER -> {
                    // Auf die Seite, auf der Pendel oder Schiebeblock bei der Ankunft nicht ist
                    val pu = ob.currentU(w.time + (ob.s - w.s) / w.speed)
                    target = if (pu >= 0f) -1.2f else 1.2f
                }
                ObstacleKind.BAR -> barAhead = ob.s - w.s in 0f..2.5f
            }
        }

        // Nie weiter hinaus als die Bahn in 3 m Entfernung breit ist
        if (!w.track.isOnLower(w.s, w.groundLevel) && w.grounded) {
            val reachMin = w.track.uMinAt(w.s + 3f) + 0.5f
            val reachMax = w.track.uMaxAt(w.s + 3f) - 0.5f
            if (reachMin < reachMax) target = target.coerceIn(reachMin, reachMax)
        }

        val steer = ((centrifugal + 20f * (target - w.u)) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)
        val level = if (w.track.isOnLower(w.s, w.groundLevel)) w.track.lowGaps else w.track.gaps
        val next = level.filter { it.full && it.s1 > w.s }.minByOrNull { it.s0 }
        val jump = jumping && ((next != null && next.s0 - w.s in 0f..2.5f) || barAhead)
        return GameInput(steer = steer, throttle = throttleNow, jump = jump)
    }

    private fun run(w: GameWorld, seconds: Float, input: (GameWorld) -> GameInput) {
        var t = 0f
        while (t < seconds && !w.gameOver) {
            w.update(1f / 60f, input(w))
            t += 1f / 60f
        }
    }

    @Test
    fun autopilotSurvivesManySeeds() {
        for (seed in 1..8) {
            val w = GameWorld(Random(seed))
            run(w, 120f) { pilot(w) }
            assertFalse("Seed $seed ist bei s=${w.s} gestorben", w.gameOver)
            assertTrue("Seed $seed ist zu kurz gekommen: ${w.s}", w.s > 400f)
        }
    }

    @Test
    fun runningWithoutJumpingEndsInGap() {
        val w = GameWorld(Random(1))
        run(w, 120f) { pilot(w, jumping = false) }
        assertTrue(w.gameOver)
    }

    @Test
    fun jumpingIsOnlyPossibleBeforeFullGaps() {
        // In den ersten 30 m gibt es keine Lücke: der Sprung-Befehl muss wirkungslos bleiben
        val w = GameWorld(Random(1))
        repeat(60) { w.update(1f / 60f, GameInput(jump = true)) }
        assertTrue(w.y <= 0f)
        // Direkt vor einer durchgehenden Lücke geht der Sprung
        w.track.ensure(1500f)
        val full = w.track.gaps.first { it.full }
        while (full.s0 - w.s > 3f && !w.gameOver) w.update(1f / 60f, pilot(w, jumping = false))
        w.update(1f / 60f, GameInput(jump = true))
        assertTrue(w.y > w.groundLevel)
    }

    @Test
    fun partialGapsAlwaysLeaveAFreeStrip() {
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(3000f)
            for (g in t.gaps.filter { !it.full && it.s1 < 2700f }) {
                // Abzweigungen haben ihre eigene Breite und Spuren, dort gelten andere Regeln
                if (t.forks.any { g.s0 >= it.s0 - 1f && g.s1 <= it.s1 + 1f }) continue
                // Auf die Bahnbreite zugeschnitten: links und rechts der Lücke muss mindestens auf einer Seite Platz sein
                val c0 = maxOf(g.u0, -1.6f)
                val c1 = minOf(g.u1, 1.6f)
                if (c1 <= c0 || c1 - c0 > 2.2f) continue
                val room = maxOf(c0 - (-1.6f), 1.6f - c1)
                assertTrue("Seed $seed: nur $room m frei", room >= 0.7f)
            }
        }
    }

    @Test
    fun edgeGapsReachTheEdgeOfTheTrack() {
        // Randlücken laufen bis zum Rand der Bahn, es bleibt kein schmaler Reststreifen außen
        var edge = 0
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(3000f)
            for (g in t.gaps.filter { !it.full && it.u0 < -1.6f && it.u1 < 1.0f || !it.full && it.u1 > 1.6f && it.u0 > -1.0f }) edge++
            for (g in t.gaps.filter { !it.full }) {
                val outerLeft = g.u0 - (-1.6f)
                val outerRight = 1.6f - g.u1
                if (g.u0 > -1.6f && g.u0 < 0f) assertTrue("Reststreifen links: $outerLeft", outerLeft > 0.5f || g.u0 > -0.01f)
                if (g.u1 < 1.6f && g.u1 > 0f) assertTrue("Reststreifen rechts: $outerRight", outerRight > 0.5f || g.u1 > 1.59f)
            }
        }
        assertTrue("Keine Randlücken gefunden", edge > 0)
    }

    @Test
    fun sideLanesExistAndCarryCoins() {
        var lanes = 0
        var coins = 0
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(3000f)
            lanes += t.sideLanes.size
            coins += t.coins.count { it.layer == 2 }
        }
        assertTrue("Keine Seitenbahnen", lanes > 5)
        assertTrue("Keine Coins auf Seitenbahnen", coins > 0)
        // Jede Seitenbahn ist durchgehend mit Coins belegt
        for (seed in 1..5) {
            val t = Track(Random(seed))
            t.ensure(3000f)
            for (l in t.sideLanes.filter { it.s1 < 2800f }) {
                val n = t.coins.count { it.layer == 2 && it.s >= l.s0 && it.s <= l.s1 }
                assertTrue("Seed $seed: nur $n Coins auf ${l.s1 - l.s0} m Seitenbahn", n >= ((l.s1 - l.s0) / 2.5f).toInt())
            }
        }
    }

    @Test
    fun obstaclesExistOfAllKinds() {
        val kinds = HashSet<ObstacleKind>()
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(3000f)
            t.obstacles.forEach { kinds += it.kind }
        }
        assertTrue("Fehlende Hindernisarten: $kinds", kinds.size == ObstacleKind.values().size)
    }

    @Test
    fun obstaclesNeverSitInsideOrRightNextToGaps() {
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(3000f)
            for (o in t.obstacles) {
                assertTrue("Seed $seed: Hindernis bei ${o.s} nahe einer Lücke", t.gaps.none { o.s > it.s0 - 4f && o.s < it.s1 + 4f })
            }
        }
    }

    @Test
    fun driftingIntoABlockIsFatal() {
        var tested = 0
        for (seed in 1..40) {
            val w = GameWorld(Random(seed))
            w.track.ensure(3000f)
            w.track.powerUps.clear() // kein Schild oder Turbo, der den Aufprall abfängt
            // Block, vor dem 35 m lang keine Lücke und kein anderes Hindernis liegt
            val block = w.track.obstacles.firstOrNull { b ->
                b.kind == ObstacleKind.BLOCK && b.s < 900f &&
                    w.track.gaps.none { it.s1 > b.s - 32f && it.s0 < b.s + 3f } &&
                    w.track.obstacles.none { it !== b && it.s > b.s - 32f && it.s < b.s + 3f } &&
                    w.track.forks.none { it.s1 > b.s - 40f && it.s0 < b.s + 5f }
            } ?: continue
            // Wie der Autopilot fahren, aber ab 25 m vorher genau auf das Hindernis zielen
            var time = 0f
            while (w.s < block.s - 30f && !w.gameOver && time < 400f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            if (w.gameOver) continue
            while (w.s < block.s + 2f && !w.gameOver) {
                w.track.frame(w.s, frame)
                val centrifugal = frame.curvature * w.speed * w.speed * (if (frame.banked) GameWorld.BANK_RELIEF else 1f)
                val steer = ((centrifugal + (block.u - w.u) * 12f) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)
                w.update(1f / 60f, GameInput(throttle = -1f, steer = steer))
            }
            assertTrue("Seed $seed: Block nicht getroffen (s=${w.s}, u=${w.u}, block u=${block.u})", w.gameOver && w.crashed)
            tested++
        }
        assertTrue("Kein Block zum Testen gefunden", tested > 0)
    }

    @Test
    fun speedStaysFixedDuringAJump() {
        val w = GameWorld(Random(1))
        // Kurz vor der ersten durchgehenden Lücke springen, im Sprung Neigung nach hinten (bremsen)
        w.track.ensure(1500f)
        val gap = w.track.gaps.first { it.full }
        while (gap.s0 - w.s > 2f) w.update(1f / 60f, pilot(w, jumping = false, throttle = 1f))
        w.update(1f / 60f, GameInput(throttle = 1f, jump = true))
        val jumpSpeed = w.speed
        repeat(10) { w.update(1f / 60f, GameInput(throttle = -1f)) }
        assertTrue("Tempo im Sprung geändert: ${w.speed} statt $jumpSpeed", kotlin.math.abs(w.speed - jumpSpeed) < 0.01f)
        // Nach der Landung geht es wieder
        while (!w.grounded && !w.gameOver) w.update(1f / 60f, GameInput(throttle = -1f))
        assertFalse(w.gameOver)
        repeat(60) { w.update(1f / 60f, pilot(w, throttle = -1f)) }
        assertTrue(w.speed < jumpSpeed)
    }

    @Test
    fun steeringOffTheTrackIsFatal() {
        val w = GameWorld(Random(1))
        run(w, 20f) { GameInput(steer = 1f) }
        assertTrue(w.gameOver)
    }

    @Test
    fun tiltingForwardIsFasterThanBackward() {
        val fast = GameWorld(Random(1)).also { run(it, 2f) { _ -> GameInput(throttle = 1f) } }
        val slow = GameWorld(Random(1)).also { run(it, 2f) { _ -> GameInput(throttle = -1f) } }
        assertTrue(fast.speed > slow.speed)
    }

    @Test
    fun tooFastIntoTightCurveFliesOut() {
        // Voller Speed ohne Gegenlenken: spätestens in der ersten Kurve oder Lücke ist Schluss
        for (seed in 1..6) {
            val w = GameWorld(Random(seed))
            run(w, 90f) { GameInput(throttle = 1f, jump = false) }
            assertTrue("Seed $seed hat überlebt", w.gameOver)
        }
    }

    @Test
    fun trackIsContinuous() {
        val t = Track(Random(3))
        t.ensure(500f)
        for (i in 0 until 900) {
            val a = t.sampleAtIndex(i)
            val b = t.sampleAtIndex(i + 1)
            val dist = kotlin.math.hypot(b.x - a.x, b.z - a.z)
            assertTrue("Sprung bei $i: $dist", dist in 0.45f..0.55f)
        }
    }

    @Test
    fun forksExistAndDeadLanesEnd() {
        var forks = 0
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(2500f)
            forks += t.forks.size
            for (f in t.forks) {
                // Auf der weiterführenden Spur ist am Ende der Abzweigung Boden, daneben nicht
                assertTrue(t.isSolid(f.s1 - 5f, f.survivorU))
                val dead = if (f.survivorU > 0.1f) f.survivorU - 2.8f else f.survivorU + 2.8f
                assertFalse("Seed $seed: tote Spur hat Boden", t.isSolid(f.s1 - 5f, dead))
            }
        }
        assertTrue("Keine Abzweigung gefunden", forks > 0)
    }

    @Test
    fun decksExist() {
        var decks = 0
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(3000f)
            decks += t.decks.size
        }
        assertTrue("Kein Doppeldecker gefunden", decks > 0)
    }

    @Test
    fun staying_upstairs_drops_at_the_end_of_the_section() {
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(3000f)
            val deck = t.decks.firstOrNull { it.s0 < 2500f && !isLeap(t, it) } ?: continue
            var time = 0f
            while (w.s < deck.s1 + 25f && !w.gameOver && time < 600f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            if (w.gameOver) continue
            while (!w.grounded && !w.gameOver) w.update(1f / 60f, pilot(w))
            assertTrue("Seed $seed: nicht gelandet", w.grounded && kotlin.math.abs(w.y - t.mainOffsetAt(w.s)) < 0.1f)
            assertTrue(w.y <= -deck.depth + 0.1f)
            tested++
        }
        assertTrue("Kein Test lief durch", tested > 0)
    }

    @Test
    fun coinsExistAndCanBeCollected() {
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            w.track.ensure(300f)
            // Erster Boden-Coin, vor dem keine Lücke und kein Hindernis mehr liegt
            val blocker = (w.track.gaps.map { it.s0 } + w.track.obstacles.map { it.s }).minOrNull() ?: 1e9f
            val coin = w.track.coins.firstOrNull { it.layer == 0 && it.s > 30f && it.s < blocker - 6f && it.h < 0.6f } ?: continue
            var time = 0f
            while (w.s < coin.s + 4f && !w.gameOver && time < 60f) {
                w.track.frame(w.s, frame)
                val centrifugal = frame.curvature * w.speed * w.speed * (if (frame.banked) GameWorld.BANK_RELIEF else 1f)
                val steer = ((centrifugal + (coin.u - w.u) * 20f) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)
                w.update(1f / 60f, GameInput(steer = steer, throttle = -1f)); time += 1f / 60f
            }
            assertTrue("Seed $seed: Coin nicht eingesammelt", coin.taken && w.coinCount > 0)
            tested++
        }
        assertTrue("Keine Coins gefunden", tested > 0)
    }

    @Test
    fun aJumpRequestThatComesSlightlyEarlyIsKept() {
        val w = GameWorld(Random(1))
        w.track.ensure(1500f)
        val gap = w.track.gaps.first { it.full }
        // Ein Tipp, kurz bevor die Lücke in Reichweite kommt
        while (gap.s0 - w.s > GameWorld.JUMP_ALLOW_RANGE + 1f) w.update(1f / 60f, pilot(w, jumping = false))
        w.update(1f / 60f, GameInput(throttle = -1f, jump = true))
        assertTrue(w.y <= w.groundLevel)
        var jumped = false
        repeat(40) {
            w.update(1f / 60f, pilot(w, jumping = false))
            if (w.y > w.groundLevel + 0.05f) jumped = true
        }
        assertTrue("Gemerkter Sprung wurde nicht ausgeführt", jumped)
    }

    @Test
    fun rondellVariesBetweenLeftRightAndStraight() {
        var right = 0
        var left = 0
        var straight = 0
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(4000f)
            for (i in 0 until 8000) {
                val sm = t.sampleAtIndex(i)
                if (!sm.banked) continue
                when {
                    sm.curvature > 0.03f -> right++
                    sm.curvature < -0.03f -> left++
                    kotlin.math.abs(sm.curvature) < 0.005f -> straight++
                }
            }
        }
        assertTrue("Rechtskurven: $right", right > 0)
        assertTrue("Linkskurven: $left", left > 0)
        assertTrue("Gerade Stücke: $straight", straight > 0)
    }

    @Test
    fun forwardTiltIsTheOnlyWayToAccelerate() {
        val base = GameWorld(Random(1)).also { run(it, 3f) { _ -> GameInput(throttle = 0f) } }
        val back = GameWorld(Random(1)).also { run(it, 3f) { _ -> GameInput(throttle = -1f) } }
        val fast = GameWorld(Random(1)).also { run(it, 3f) { _ -> GameInput(throttle = 0.5f) } }
        assertTrue(kotlin.math.abs(base.speed - GameWorld.MIN_SPEED) < 0.1f)
        assertTrue("Zurücklehnen bremst unter das Grundtempo", back.speed >= GameWorld.MIN_SPEED - 0.01f)
        assertTrue(fast.speed > base.speed + 2f)
    }

    @Test
    fun fastBallStillFallsIntoGaps() {
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            w.track.ensure(2000f)
            val gap = w.track.gaps.firstOrNull { it.full && it.s0 < 900f } ?: continue
            w.track.powerUps.clear() // im Turbo schwebt man absichtlich über Lücken
            // Mit Höchsttempo ohne zu springen auf die Lücke zufahren
            var time = 0f
            while (w.s < gap.s1 + 2f && !w.gameOver && time < 200f) {
                w.update(1f / 60f, pilot(w, jumping = false, throttle = 1f)); time += 1f / 60f
            }
            if (w.gameOver && w.s < gap.s0 - 2f) continue // schon vorher an etwas anderem gescheitert
            assertTrue("Seed $seed: Kugel ist bei Tempo ${w.speed} über die Lücke gekommen",
                w.gameOver || !w.grounded || w.y < w.track.mainOffsetAt(w.s) - 0.3f)
            tested++
        }
        assertTrue("Keine Lücke getestet", tested > 0)
    }

    @Test
    fun rondellNeedsActiveSteering() {
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            w.track.ensure(2500f)
            // Erste Rechts- oder Linkskurve im Rondell
            val curve = (0 until 5000).map { w.track.sampleAtIndex(it) }
                .firstOrNull { it.banked && kotlin.math.abs(it.curvature) > 0.035f && it.s < 1800f } ?: continue
            var time = 0f
            while (w.s < curve.s - 5f && !w.gameOver && time < 400f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            if (w.gameOver) continue
            // Im Rondell nicht mehr lenken: die Fliehkraft trägt die Kugel hinaus
            time = 0f
            while (time < 10f && !w.gameOver) { w.update(1f / 60f, GameInput(throttle = -1f)); time += 1f / 60f }
            assertTrue("Seed $seed: Kugel blieb ohne Lenken im Rondell", w.gameOver)
            tested++
        }
        assertTrue("Kein Rondell getestet", tested > 0)
    }

    @Test
    fun wrongLaneInAForkCanBeLeftWithASideJump() {
        var tested = 0
        for (seed in 1..12) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(4000f)
            val fork = t.forks.firstOrNull { it.s0 < 2500f } ?: continue
            // absichtlich die falsche Spur neben der richtigen nehmen
            val wrong = if (fork.survivorU > 0.1f) fork.survivorU - 2.8f else fork.survivorU + 2.8f
            var time = 0f
            while (w.s < fork.s0 - 5f && !w.gameOver && time < 600f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            if (w.gameOver) continue
            // Auf die falsche Spur lenken und dort bleiben
            while (w.s < fork.s0 + 95f && !w.gameOver) {
                w.track.frame(w.s, frame)
                val cent = frame.curvature * w.speed * w.speed
                w.update(1f / 60f, GameInput(throttle = -1f, steer = ((cent + 20f * (wrong - w.u)) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)))
            }
            if (w.gameOver) continue
            assertTrue("Seed $seed: nicht auf der falschen Spur (u=${w.u})", kotlin.math.abs(w.u - wrong) < 0.6f)
            // Seitensprung Richtung richtige Spur: beim Absprung kippen, kurz halten, dann normal weiter
            val dir = if (fork.survivorU > w.u) 1f else -1f
            w.update(1f / 60f, GameInput(throttle = -1f, steer = dir, jump = true))
            assertFalse("Seed $seed: Sprung in der Abzweigung nicht möglich", w.grounded)
            repeat(10) { w.update(1f / 60f, GameInput(throttle = -1f, steer = dir)) }
            while (!w.grounded && !w.gameOver) w.update(1f / 60f, GameInput(throttle = -1f))
            time = 0f
            while (w.s < fork.s1 + 20f && !w.gameOver && time < 60f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            assertFalse("Seed $seed: nach dem Spurwechsel gestorben bei s=${w.s}", w.gameOver)
            tested++
        }
        assertTrue("Keine Abzweigung getestet", tested > 0)
    }

    @Test
    fun trackExtendsBehindTheStart() {
        val t = Track(Random(1))
        assertTrue(t.firstIndex < 0)
        assertTrue(t.isSolid(-50f, 0f))
    }

    /**
     * Fährt bis zu der Stelle, an der die Diagonalbahn noch seitlich neben der Hauptbahn liegt, rollt über den Rand
     * und lässt sich darauf fallen. Gibt false zurück, wenn der Weg dorthin schon scheitert.
     */
    private fun dropOntoDiagonal(w: GameWorld, deck: Deck): Boolean {
        val t = w.track
        val side = if (deck.side == 0) 1 else deck.side
        val sDrop = (deck.s0.toInt()..deck.s1.toInt()).first { deck.spreadAt(it.toFloat()) < 3.6f }.toFloat()
        var time = 0f
        while (w.s < sDrop && !w.gameOver && time < 600f) {
            w.update(1f / 60f, pilot(w)); time += 1f / 60f
        }
        if (w.gameOver) return false
        assertTrue("Unter der Bahn sollte noch keine untere Bahn liegen", !t.lowerSolid(w.s, 0f))
        time = 0f
        while (time < 3f && !w.gameOver && !(w.grounded && t.isOnLower(w.s, w.groundLevel))) {
            val target = side * deck.spreadAt(w.s)
            val steer = if (w.grounded && w.y > w.groundLevel - 0.05f) side.toFloat() else ((target - w.u) * 3f).coerceIn(-1f, 1f)
            w.update(1f / 60f, GameInput(throttle = -1f, steer = steer)); time += 1f / 60f
        }
        return !w.gameOver
    }

    @Test
    fun diagonalLanesCanBeReachedWithASideDrop() {
        var tested = 0
        for (seed in 1..12) {
            val w = GameWorld(Random(seed))
            w.track.ensure(4000f)
            val deck = w.track.decks.firstOrNull { it.s0 < 2500f && !isLeap(w.track, it) } ?: continue
            val ok = dropOntoDiagonal(w, deck)
            assertTrue("Seed $seed: beim Fall auf die Diagonalbahn gestorben", ok)
            assertTrue("Seed $seed: nicht auf der unteren Bahn gelandet", w.track.isOnLower(w.s, w.groundLevel))
            tested++
        }
        assertTrue("Kein Doppeldecker getestet", tested > 0)
    }

    @Test
    fun lowerTrackContinuesAsTheMainTrack() {
        var tested = 0
        for (seed in 1..12) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(4000f)
            val deck = t.decks.firstOrNull { it.s0 < 2500f && !isLeap(t, it) } ?: continue
            if (!dropOntoDiagonal(w, deck)) continue
            // Unten mit dem Autopiloten weiter, bis weit hinter das Ende des Abschnitts
            var time = 0f
            while (w.s < deck.s1 + 40f && !w.gameOver && time < 400f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            while (!w.grounded && !w.gameOver) w.update(1f / 60f, pilot(w))
            assertFalse("Seed $seed: unten gestorben bei s=${w.s}", w.gameOver)
            assertTrue("Seed $seed: nicht auf der Hauptbahn (y=${w.y}, soll=${t.mainOffsetAt(w.s)})",
                kotlin.math.abs(w.y - t.mainOffsetAt(w.s)) < 0.1f && w.grounded)
            assertTrue(t.mainOffsetAt(w.s) <= -deck.depth + 0.01f)
            tested++
        }
        assertTrue("Kein Test lief durch", tested > 0)
    }

    @Test
    fun lowerLaneIsNeverLongUnderTheUpperTrack() {
        // Die Diagonalbahnen laufen erst am Ende unter die Hauptbahn: bis kurz davor liegt unter der Mitte nichts
        for (seed in 1..10) {
            val t = Track(Random(seed))
            t.ensure(3000f)
            for (d in t.decks) {
                if (isLeap(t, d)) continue
                val sCheck = d.s0 + (d.s1 - d.s0) * 0.75f
                assertFalse("Seed $seed: untere Bahn schon bei 75 % unter der Mitte", t.lowerSolid(sCheck, 0f))
            }
        }
    }

    @Test
    fun dropOntoSideLaneAndHopBack() {
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(2500f)
            val lane = t.sideLanes.firstOrNull { it.s0 < 900f && it.s1 - it.s0 > 40f } ?: continue
            var time = 0f
            while (w.s < lane.s0 + 3f && !w.gameOver && time < 400f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            if (w.gameOver) continue
            // Über den Rand zur Seitenbahn rollen
            time = 0f
            while (time < 3f && !w.gameOver && !(w.grounded && t.isOnSideLane(w.s, w.groundLevel))) {
                w.update(1f / 60f, GameInput(throttle = -1f, steer = lane.side.toFloat())); time += 1f / 60f
            }
            if (w.gameOver || !t.isOnSideLane(w.s, w.groundLevel) || w.s > lane.s1 - 20f) continue
            // Ohne zu kippen springen: der Spursprung bringt die Kugel zurück auf die Hauptbahn
            w.update(1f / 60f, GameInput(throttle = -1f, jump = true))
            assertFalse("Seed $seed: Sprung auf der Seitenbahn nicht möglich", w.grounded)
            time = 0f
            while (!w.grounded && !w.gameOver && time < 3f) { w.update(1f / 60f, GameInput(throttle = -1f)); time += 1f / 60f }
            assertFalse("Seed $seed: beim Zurückspringen gestorben", w.gameOver)
            assertTrue("Seed $seed: nicht auf der Hauptbahn gelandet (y=${w.y}, u=${w.u})",
                kotlin.math.abs(w.groundLevel - t.mainOffsetAt(w.s)) < 0.05f && kotlin.math.abs(w.u) <= 1.6f)
            tested++
        }
        assertTrue("Keine Seitenbahn getestet", tested > 0)
    }

    // ------------------------------------------------------------ Boni und neue Abschnitte

    /** Sucht über mehrere Zufallswerte eine Welt mit einem passenden Abschnitt. */
    private fun worldWithZone(kind: ZoneKind, maxS: Float = 2500f): Pair<GameWorld, Zone>? {
        for (seed in 1..60) {
            val w = GameWorld(Random(seed))
            w.track.ensure(maxS + 300f)
            val z = w.track.zones.firstOrNull { it.kind == kind && it.s0 < maxS && it.s0 > 60f } ?: continue
            return Pair(w, z)
        }
        return null
    }

    private fun driveTo(w: GameWorld, sTarget: Float): Boolean {
        var time = 0f
        while (w.s < sTarget && !w.gameOver && time < 600f) {
            w.update(1f / 60f, pilot(w)); time += 1f / 60f
        }
        return !w.gameOver
    }

    @Test
    fun allPowerUpsAndZonesExist() {
        val powers = HashSet<PowerKind>()
        val zones = HashSet<ZoneKind>()
        val obstacles = HashSet<ObstacleKind>()
        for (seed in 1..20) {
            val t = Track(Random(seed))
            t.ensure(5000f)
            t.powerUps.forEach { powers += it.kind }
            t.zones.forEach { zones += it.kind }
            t.obstacles.forEach { obstacles += it.kind }
        }
        assertTrue("Boni fehlen: $powers", powers.size == PowerKind.values().size)
        assertTrue("Abschnitte fehlen: $zones", zones.size == ZoneKind.values().size)
        assertTrue("Schiebeblock fehlt", ObstacleKind.SLIDER in obstacles)
    }

    @Test
    fun slidersMoveSideways() {
        val o = Obstacle(ObstacleKind.SLIDER, 100f, 0f, 0.5f, 0.5f, 0.9f, phase = 0f)
        assertTrue(kotlin.math.abs(o.currentU(0f) - o.currentU(Obstacle.SLIDER_PERIOD / 4f)) > 0.8f)
    }

    @Test
    fun turboFloatsOverGaps() {
        var tested = 0
        for (seed in 1..20) {
            val w = GameWorld(Random(seed))
            w.track.ensure(2000f)
            w.track.powerUps.clear()
            val gap = w.track.gaps.firstOrNull { it.full && it.s0 > 200f && it.s0 < 1500f } ?: continue
            if (!driveTo(w, gap.s0 - 40f)) continue
            w.activatePower(PowerKind.TURBO)
            while (w.s < gap.s1 + 3f && !w.gameOver) w.update(1f / 60f, pilot(w, jumping = false))
            assertFalse("Seed $seed: im Turbo in die Lücke gefallen", w.gameOver)
            assertTrue("Seed $seed: im Turbo abgesackt (y=${w.y})", w.y > w.track.mainOffsetAt(w.s) - 0.3f)
            tested++
        }
        assertTrue("Keine Lücke getestet", tested > 0)
    }

    @Test
    fun shieldAbsorbsOneHit() {
        var tested = 0
        for (seed in 1..40) {
            val w = GameWorld(Random(seed))
            w.track.ensure(2000f)
            w.track.powerUps.clear()
            val block = w.track.obstacles.firstOrNull { b ->
                b.kind == ObstacleKind.BLOCK && b.s < 1500f &&
                    w.track.gaps.none { it.s1 > b.s - 32f && it.s0 < b.s + 3f } &&
                    w.track.obstacles.none { it !== b && it.s > b.s - 32f && it.s < b.s + 3f } &&
                    w.track.forks.none { it.s1 > b.s - 40f && it.s0 < b.s + 5f }
            } ?: continue
            if (!driveTo(w, block.s - 30f)) continue
            w.activatePower(PowerKind.SHIELD)
            while (w.s < block.s + 2f && !w.gameOver) {
                w.track.frame(w.s, frame)
                val cent = frame.curvature * w.speed * w.speed
                w.update(1f / 60f, GameInput(throttle = -1f, steer = ((cent + (block.u - w.u) * 20f) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)))
            }
            assertFalse("Seed $seed: trotz Schild gestorben", w.gameOver)
            assertTrue("Seed $seed: Schild nicht verbraucht", !w.hasShield && block.smashed && w.shieldBreaks == 1)
            tested++
            if (tested >= 3) break
        }
        assertTrue("Kein Block gefunden", tested > 0)
    }

    @Test
    fun magnetPullsCoinsFromTheSide() {
        var tested = 0
        for (seed in 1..30) {
            val w = GameWorld(Random(seed))
            w.track.ensure(1500f)
            w.track.powerUps.clear()
            // Coin-Reihe am Rand, vor der es ruhig ist
            val coin = w.track.coins.firstOrNull { c ->
                c.layer == 0 && c.h < 0.6f && kotlin.math.abs(c.u) > 0.5f && c.s > 150f && c.s < 1200f &&
                    w.track.gaps.none { it.s1 > c.s - 40f && it.s0 < c.s + 5f } &&
                    w.track.obstacles.none { it.s > c.s - 40f && it.s < c.s + 5f } &&
                    w.track.zones.none { it.s1 > c.s - 40f && it.s0 < c.s + 5f } &&
                    w.track.forks.none { it.s1 > c.s - 60f && it.s0 < c.s + 5f }
            } ?: continue
            if (!driveTo(w, coin.s - 25f)) continue
            w.activatePower(PowerKind.MAGNET)
            // auf der anderen Seite der Bahn vorbeifahren, deutlich außerhalb der normalen Reichweite
            val side = if (coin.u > 0f) -1.2f else 1.2f
            while (w.s < coin.s + 3f && !w.gameOver) {
                w.track.frame(w.s, frame)
                val cent = frame.curvature * w.speed * w.speed
                w.update(1f / 60f, GameInput(throttle = -1f, steer = ((cent + (side - w.u) * 20f) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)))
            }
            if (w.gameOver) continue
            assertTrue("Seed $seed: Magnet hat den Coin nicht geholt (Abstand ${coin.u - side})", coin.taken)
            tested++
            if (tested >= 3) break
        }
        assertTrue("Keine Coins getestet", tested > 0)
    }

    @Test
    fun doubleCoinsAreWorthTwice() {
        val w = GameWorld(Random(1))
        w.activatePower(PowerKind.DOUBLE)
        assertTrue(w.doubleTime > 0f)
        w.track.ensure(400f)
        val coin = w.track.coins.first { it.layer == 0 && it.s > 30f && it.h < 0.6f }
        val before = w.points
        driveTo(w, coin.s - 20f)
        // genau auf den Coin zielen
        while (w.s < coin.s + 2f && !w.gameOver) {
            w.update(1f / 60f, GameInput(throttle = -1f, steer = ((coin.u - w.u) * 20f / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)))
        }
        assertTrue(coin.taken)
        assertTrue(w.points - before > GameWorld.COIN_POINTS * 2 - 1)
    }

    @Test
    fun magnetCoinsNeverTrailBehind() {
        // Angezogene Coins werden immer schnell eingesammelt, auch bei Vollgas (früher hingen sie hinterher)
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            var t = 0f
            val since = HashMap<Coin, Float>()
            while (t < 40f && !w.gameOver) {
                if (w.magnetTime <= 0f) w.activatePower(PowerKind.MAGNET)
                w.update(1f / 60f, pilot(w, throttle = if (seed % 2 == 0) 1f else -1f)); t += 1f / 60f
                for (c in w.track.coins) if (c.attracted && !c.taken) {
                    val t0 = since.getOrPut(c) { t }
                    assertTrue("Seed $seed: Coin hängt seit ${t - t0} s hinter der Kugel (ds=${c.s - w.s})", t - t0 < 0.6f)
                }
            }
        }
    }

    @Test
    fun tunnelLetsYouDriveOnTheCeiling() {
        val (w, z) = worldWithZone(ZoneKind.TUNNEL) ?: throw AssertionError("Kein Tunnel")
        assertTrue(driveTo(w, z.s0 + 5f))
        val ceiling = Math.PI.toFloat() * Track.TUNNEL_RADIUS
        var maxAbs = 0f
        while (w.s < z.s0 + 40f && !w.gameOver) {
            w.update(1f / 60f, GameInput(throttle = -1f, steer = 1f))
            maxAbs = maxOf(maxAbs, kotlin.math.abs(w.u))
        }
        assertFalse(w.gameOver)
        assertTrue("Decke nicht erreicht (max |u|=$maxAbs, Decke bei $ceiling)", maxAbs > ceiling * 0.9f)
    }

    @Test
    fun minimumSpeedRisesEvery5000mAndEverythingStaysBelow180() {
        val w = GameWorld(Random(1))
        assertTrue(kotlin.math.abs(w.minSpeed * 3.6f - 110f) < 0.01f)
        // Mindesttempo über die Strecke (ohne zu fahren: nur die Formel)
        val f = GameWorld::class.java.getDeclaredField("s").apply { isAccessible = true }
        f.setFloat(w, 5000f); assertTrue(kotlin.math.abs(w.minSpeed * 3.6f - 115f) < 0.01f)
        f.setFloat(w, 14999f); assertTrue(kotlin.math.abs(w.minSpeed * 3.6f - 120f) < 0.01f)
        f.setFloat(w, 1e6f); assertTrue(kotlin.math.abs(w.minSpeed * 3.6f - 180f) < 0.01f)
        // Vollgas mit Turbo und Boost: nie über 180
        val v = GameWorld(Random(2))
        var t = 0f
        while (t < 30f && !v.gameOver) {
            if (v.turboTime <= 0f) v.activatePower(PowerKind.TURBO)
            v.update(1f / 60f, pilot(v, throttle = 1f)); t += 1f / 60f
            assertTrue("zu schnell: ${v.speed * 3.6f}", v.speed * 3.6f <= 180.01f)
        }
    }

    @Test
    fun coinsResetAfterEveryCrash() {
        val w = GameWorld(Random(3))
        var t = 0f
        while (w.coinCount < 5 && t < 60f) { w.update(1f / 60f, pilot(w)); t += 1f / 60f }
        assertTrue(w.coinCount >= 5)
        while (!w.gameOver && t < 200f) { w.update(1f / 60f, GameInput()); t += 1f / 60f }
        w.revive()
        assertTrue(w.coinCount == 0)
    }

    @Test
    fun tunnelWallsCarryTheBall() {
        val (w, z) = worldWithZone(ZoneKind.TUNNEL) ?: throw AssertionError("Kein Tunnel")
        assertTrue(driveTo(w, z.s0 + 5f))
        // Voll nach rechts lenken: man fährt die Wand hoch, fällt aber nicht hinaus
        var maxU = 0f
        while (w.s < z.s0 + 45f && !w.gameOver && maxU < 3f) {
            w.update(1f / 60f, GameInput(throttle = -1f, steer = 1f))
            maxU = maxOf(maxU, w.u)
        }
        assertFalse(w.gameOver)
        assertTrue("Kugel sollte die Wand hinauffahren (u=$maxU)", maxU > 2.5f)
        // loslassen: die Schwerkraft holt sie zurück
        while (w.s < z.s1 - 5f && !w.gameOver) w.update(1f / 60f, GameInput(throttle = -1f))
        assertTrue("Kugel sollte zurück zur Mitte rollen (u=${w.u})", kotlin.math.abs(w.u) < 1.5f)
        assertTrue(driveTo(w, z.s1 + 20f))
    }

    @Test
    fun rampLaunchesOverTheGap() {
        val (w, z) = worldWithZone(ZoneKind.RAMP) ?: throw AssertionError("Keine Schanze")
        assertTrue(driveTo(w, z.s0 - 5f))
        val launchesBefore = w.launches
        assertTrue("Über die Schanze gestorben", driveTo(w, z.s1 + 40f))
        assertTrue(w.launches == launchesBefore + 1)
    }

    private fun isLeap(t: Track, d: Deck) = t.zones.any { it.kind == ZoneKind.RAMP && kotlin.math.abs(d.s0 - it.s1) < 6f }

    @Test
    fun forkHopNeedsTilt() {
        val t = Track(Random(1))
        t.ensure(4000f)
        val f = t.forks.first()
        // Ohne Neigung bleibt die Kugel in ihrer Spur (springt nur hoch), mit Neigung geht es in diese Richtung
        assertTrue(t.forkHopTarget(f, 0f, 0f) == 0f)
        assertTrue(t.forkHopTarget(f, 0f, 0.15f) == 0f)
        val right = t.forkHopTarget(f, -2f, 0.6f)
        val left = t.forkHopTarget(f, 2f, -0.6f)
        assertTrue(right > -2f && left < 2f)
    }

    @Test
    fun rampNeedsSteeringOntoALandingLane() {
        var tested = 0
        for (seed in 1..40) {
            val w = GameWorld(Random(seed))
            w.track.ensure(2800f)
            val z = w.track.zones.firstOrNull { it.kind == ZoneKind.RAMP && it.s0 > 60f && it.s0 < 2500f } ?: continue
            if (!driveTo(w, z.s0 - 5f)) continue
            // Ohne zu lenken fliegt man zwischen den Landebahnen hindurch
            val lazy = GameWorld(Random(seed))
            assertTrue(driveTo(lazy, z.s0 - 5f))
            var time = 0f
            while (!lazy.gameOver && lazy.s < z.s1 + 200f && time < 30f) {
                val p = pilot(lazy)
                val inp = if (lazy.s > z.s0 - 3f) GameInput(steer = 0f, throttle = -1f) else p
                lazy.update(1f / 60f, inp); time += 1f / 60f
            }
            assertTrue("Seed $seed: ohne Lenken trotzdem gelandet", lazy.gameOver)
            // Mit Lenken im Flug landet man unten und rollt weiter
            assertTrue("Seed $seed: trotz Lenken nicht gelandet", driveTo(w, z.s1 + 170f))
            tested++
        }
        assertTrue("Keine Schanze getestet", tested > 0)
    }

    @Test
    fun boostStripGivesSpeed() {
        val (w, z) = worldWithZone(ZoneKind.BOOST) ?: throw AssertionError("Kein Beschleunigungsstreifen")
        assertTrue(driveTo(w, z.s0 - 3f))
        val before = w.boostsTaken
        while (w.s < z.s1 + 1f && !w.gameOver) {
            w.track.frame(w.s, frame)
            val cent = frame.curvature * w.speed * w.speed
            w.update(1f / 60f, GameInput(throttle = -1f, steer = ((cent - 20f * w.u) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)))
        }
        assertTrue(w.boostsTaken == before + 1)
        assertTrue("Kein Tempostoß: ${w.speed}", w.speed >= GameWorld.BOOST_SPEED - 0.5f)
        // Der Schub hält spürbar an, auch ohne Gas
        var t = 0f
        while (t < 2f && !w.gameOver) {
            w.track.frame(w.s, frame)
            val cent = frame.curvature * w.speed * w.speed
            w.update(1f / 60f, GameInput(throttle = -1f, steer = ((cent - 20f * w.u) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)))
            t += 1f / 60f
        }
        assertTrue("Boost zu kurz: ${w.speed * 3.6f} km/h", w.speed * 3.6f > 150f)
    }

    @Test
    fun reviveContinuesOnSafeTrack() {
        for (seed in 1..8) {
            val w = GameWorld(Random(seed))
            // ohne Lenken und Springen fliegt man früher oder später ab
            var time = 0f
            while (!w.gameOver && time < 120f) { w.update(1f / 60f, GameInput()); time += 1f / 60f }
            assertTrue(w.gameOver)
            val deathS = w.s
            w.revive()
            assertTrue(!w.gameOver && w.grounded && w.s >= deathS)
            assertTrue("nicht sicher bei s=${w.s}", w.track.isSolid(w.s, w.u))
            // Die ersten Meter danach sind frei: geradeaus rollen überlebt man
            val start = w.s
            while (w.s < start + 30f && !w.gameOver) {
                w.track.frame(w.s, frame)
                val cent = frame.curvature * w.speed * w.speed
                val du = w.track.targetU(w.s) - w.u
                w.update(1f / 60f, GameInput(steer = ((cent + 20f * du - 6f * w.vu) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)))
            }
            assertTrue("nach dem Weiterspielen sofort tot (seed $seed)", !w.gameOver)
            assertTrue(w.revives == 1)
        }
    }

    @Test
    fun tiltTrackPullsSideways() {
        val (w, z) = worldWithZone(ZoneKind.TILT) ?: throw AssertionError("Keine Kippbahn")
        assertTrue(driveTo(w, z.s0 + 10f))
        // ohne Lenken treibt die Kugel ab
        var maxDrift = 0f
        while (w.s < z.s0 + 50f && !w.gameOver) {
            w.update(1f / 60f, GameInput(throttle = -1f))
            maxDrift = maxOf(maxDrift, kotlin.math.abs(w.u))
        }
        assertTrue("Kippbahn zieht nicht (max u=$maxDrift)", maxDrift > 0.8f)
    }

    @Test
    fun rondellExistsAndIsGapFree() {
        val t = Track(Random(5))
        t.ensure(1500f)
        var banked = 0
        for (i in 0 until 3000) {
            val sm = t.sampleAtIndex(i)
            if (sm.banked) {
                banked++
                assertTrue(t.gaps.none { sm.s in it.s0..it.s1 })
            }
        }
        assertTrue("Kein Rondell in 1500 m", banked > 0)
    }
}
