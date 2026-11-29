package com.example.tiltrunner.game

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GameWorldTest {

    private val frame = Frame()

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
        val centrifugal = frame.curvature * w.speed * w.speed * (if (frame.banked) GameWorld.BANK_RELIEF else 1f)

        // Zielspur: in Abzweigungen die weiterführende Spur, sonst die Mitte
        var target = w.track.targetU(w.s + 4f)

        // Teil-Lücke voraus, die auf der Zielspur liegt: auf der freien Seite vorbeifahren
        val partial = w.track.gaps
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
                ObstacleKind.PENDULUM -> {
                    // Auf die Seite, auf der die Pendelkugel bei der Ankunft nicht ist
                    val pu = ob.pendulumU(w.time + (ob.s - w.s) / w.speed)
                    target = if (pu >= 0f) -1.2f else 1.2f
                }
                ObstacleKind.BAR -> barAhead = ob.s - w.s in 0f..2.5f
            }
        }

        // Nie weiter hinaus als die Bahn in 3 m Entfernung breit ist
        val reachMin = w.track.uMinAt(w.s + 3f) + 0.5f
        val reachMax = w.track.uMaxAt(w.s + 3f) - 0.5f
        if (reachMin < reachMax) target = target.coerceIn(reachMin, reachMax)

        val steer = ((centrifugal + 20f * (target - w.u)) / GameWorld.STEER_ACCEL).coerceIn(-1f, 1f)
        val level = if (w.track.isOnLower(w.s, w.groundLevel)) w.track.lowGaps else w.track.gaps
        val next = level.filter { it.full && it.s1 > w.s }.minByOrNull { it.s0 }
        val jump = jumping && ((next != null && next.s0 - w.s in 0f..2.5f) || barAhead)
        return GameInput(steer = steer, throttle = throttle, jump = jump)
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
            for (g in t.gaps.filter { !it.full }) {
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
    }

    @Test
    fun dropOntoSideLaneAndHopBack() {
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(2500f)
            val lane = t.sideLanes.firstOrNull { it.s0 < 900f } ?: continue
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
            if (w.gameOver || !t.isOnSideLane(w.s, w.groundLevel)) continue
            assertTrue("Seed $seed: nicht auf der Seitenbahn", w.y <= t.mainOffsetAt(w.s) - 0.8f)
            // Dort darf man springen, auch wenn keine Lücke voraus liegt
            w.update(1f / 60f, GameInput(throttle = -1f, steer = -lane.side * 0.6f, jump = true))
            w.update(1f / 60f, GameInput(throttle = -1f, steer = -lane.side * 0.6f))
            assertTrue("Seed $seed: Sprung auf der Seitenbahn nicht möglich", w.y > t.sideOffsetAt(w.s) + 0.05f)
            tested++
        }
        assertTrue("Keine Seitenbahn getestet", tested > 0)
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
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            w.track.ensure(3000f)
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
    fun droppingOffTheEdgeLandsOnTheLowerDeck() {
        // Erst ein Doppeldecker-Abschnitt suchen, dann am Anfang seitlich über den Rand rollen
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(3000f)
            val deck = t.decks.firstOrNull { it.s0 < 1500f && it.spread == 0f } ?: continue
            // Bis kurz hinter den Anfang des Abschnitts normal fahren
            var time = 0f
            while (w.s < deck.s0 + 6f && !w.gameOver && time < 400f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            if (w.gameOver) continue
            // Dann nach rechts über den Rand rollen und fallen lassen
            // Über den Rand rollen und fallen lassen, unten dann wieder normal weiterfahren
            time = 0f
            while (time < 3f && !w.gameOver) {
                val over = w.grounded && w.groundLevel > -1f && w.u < 2.2f
                w.update(1f / 60f, if (over) GameInput(throttle = -1f, steer = 1f) else pilot(w)); time += 1f / 60f
            }
            if (!w.gameOver) {
                assertTrue("Seed $seed: Kugel nicht auf der unteren Bahn (y=${w.y})", w.y < -2f && w.groundLevel < -2f)
                tested++
            }
        }
        assertTrue("Kein Test lief durch", tested > 0)
    }

    @Test
    fun lowerTrackContinuesAsTheMainTrack() {
        // Von der oberen Bahn fallen, unten weiterfahren: die untere Bahn muss über den Abschnitt hinaus weiterlaufen
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(3000f)
            val deck = t.decks.firstOrNull { it.s0 < 1500f && it.spread == 0f } ?: continue
            var time = 0f
            while (w.s < deck.s0 + 6f && !w.gameOver && time < 400f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            if (w.gameOver) continue
            // Über den Rand rollen und fallen lassen, unten dann wieder normal weiterfahren
            time = 0f
            while (time < 3f && !w.gameOver) {
                val over = w.grounded && w.groundLevel > -1f && w.u < 2.2f
                w.update(1f / 60f, if (over) GameInput(throttle = -1f, steer = 1f) else pilot(w)); time += 1f / 60f
            }
            if (w.gameOver || w.groundLevel > -2f) continue
            // Unten mit dem Autopiloten weiter, bis weit hinter das Ende des Abschnitts
            time = 0f
            while (w.s < deck.s1 + 40f && !w.gameOver && time < 400f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            while (!w.grounded && !w.gameOver) w.update(1f / 60f, pilot(w))
            assertFalse("Seed $seed: unten gestorben bei s=${w.s}", w.gameOver)
            assertTrue("Seed $seed: nicht auf der Hauptbahn (y=${w.y}, soll=${t.mainOffsetAt(w.s)})",
                kotlin.math.abs(w.y - t.mainOffsetAt(w.s)) < 0.1f && w.grounded)
            // Und sie liegt dauerhaft tiefer als der Anfang
            assertTrue(t.mainOffsetAt(w.s) <= -deck.depth + 0.01f)
            tested++
        }
        assertTrue("Kein Test lief durch", tested > 0)
    }

    @Test
    fun staying_upstairs_drops_at_the_end_of_the_section() {
        var tested = 0
        for (seed in 1..10) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(3000f)
            val deck = t.decks.firstOrNull { it.s0 < 1500f && it.spread == 0f } ?: continue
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
    fun vDeckLanesCanBeReachedWithASideDrop() {
        var tested = 0
        for (seed in 1..12) {
            val w = GameWorld(Random(seed))
            val t = w.track
            t.ensure(4000f)
            val deck = t.decks.firstOrNull { it.spread > 0f && it.s0 < 2500f } ?: continue
            // Stelle, an der die Diagonalbahnen noch deutlich seitlich liegen
            val sDrop = (deck.s0.toInt()..deck.s1.toInt()).first { deck.spreadAt(it.toFloat()) < 3.6f }.toFloat()
            var time = 0f
            while (w.s < sDrop && !w.gameOver && time < 600f) {
                w.update(1f / 60f, pilot(w)); time += 1f / 60f
            }
            if (w.gameOver) continue
            assertTrue("Unter der Bahn sollte noch keine untere Bahn liegen", !t.lowerSolid(w.s, 0f))
            // Nach rechts über die Kante, in der Luft weiter nach rechts halten
            time = 0f
            while (time < 3f && !w.gameOver && !(w.grounded && t.isOnLower(w.s, w.groundLevel))) {
                val target = deck.spreadAt(w.s)
                val steer = if (w.y > w.groundLevel - 0.05f && w.grounded) 1f else ((target - w.u) * 3f).coerceIn(-1f, 1f)
                w.update(1f / 60f, GameInput(throttle = -1f, steer = steer)); time += 1f / 60f
            }
            assertFalse("Seed $seed: beim Sprung auf die Diagonalbahn gestorben", w.gameOver)
            assertTrue("Seed $seed: nicht auf der unteren Bahn gelandet", t.isOnLower(w.s, w.groundLevel))
            tested++
        }
        assertTrue("Keine V-Variante getestet", tested > 0)
    }

    @Test
    fun trackExtendsBehindTheStart() {
        val t = Track(Random(1))
        assertTrue(t.firstIndex < 0)
        assertTrue(t.isSolid(-50f, 0f))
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
