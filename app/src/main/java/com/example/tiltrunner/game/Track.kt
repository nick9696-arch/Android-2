package com.example.tiltrunner.game

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ein Punkt der Streckenmittellinie (alle 0,5 m).
 * Welt: Y ist oben. Laufrichtung in der XZ-Ebene ist (cos yaw, sin yaw), "rechts" ist (-sin yaw, cos yaw).
 * curvature > 0 = Rechtskurve (1/Radius), bank = Höhenabfall pro Meter nach rechts (Schräglage).
 */
class Sample(
    val s: Float,
    val x: Float,
    val y: Float,
    val z: Float,
    val yaw: Float,
    val curvature: Float,
    val bank: Float,
    val uMin: Float,
    val uMax: Float,
    val banked: Boolean,
) {
    val dirX = cos(yaw)
    val dirZ = sin(yaw)
    val rightX = -sin(yaw)
    val rightZ = cos(yaw)
}

/**
 * Lücke in der Strecke: Bereich s0..s1 entlang der Strecke, u0..u1 quer (u > 0 = rechts von der Mitte).
 * full = die Bahn ist komplett unterbrochen: nur dann ist Springen möglich. Sonst muss man auf der
 * durchgehenden Bahn bleiben.
 */
class Gap(val s0: Float, val s1: Float, val u0: Float, val u1: Float, val full: Boolean = false)

/** Zwischen zwei Samples interpolierter Zustand der Strecke (wiederverwendbar, um Speicher zu sparen). */
class Frame {
    var x = 0f; var y = 0f; var z = 0f
    var dirX = 1f; var dirZ = 0f
    var rightX = 0f; var rightZ = 1f
    var bank = 0f
    var uMin = 0f
    var uMax = 0f
    var curvature = 0f
    var banked = false
}

/**
 * Seitenbahn: läuft von s0 bis s1 neben der Hauptbahn (side = 1 rechts, -1 links), SIDE_DEPTH tiefer.
 * Man kann sich vom Rand der Hauptbahn darauf fallen lassen und aus ihr wieder auf die Hauptbahn springen.
 */
class SideLane(val s0: Float, val s1: Float, val side: Int)

enum class ObstacleKind { BLOCK, SLIDER, BAR, PENDULUM }

/** Bonus zum Einsammeln: Magnet, Schild, Turbo, doppelte Coins. */
enum class PowerKind { MAGNET, SHIELD, TURBO, DOUBLE }

class PowerUp(val s: Float, val u: Float, val kind: PowerKind) {
    var taken = false
}

/**
 * Besondere Streckenabschnitte.
 * TUNNEL: leuchtende Röhre, man kann an der Wand hochfahren, die Schwerkraft zieht zurück zur Mitte.
 * CRUMBLE: bröckelnde Bahn, die hinter einem wegbricht; wer zu langsam ist, fällt mit.
 * TILT: Kippbahn, die hin und her schaukelt und die Kugel zur Seite zieht.
 * RAMP: Sprungschanze, die die Kugel über die folgende Lücke schleudert.
 * BOOST: Beschleunigungsstreifen.
 */
enum class ZoneKind { TUNNEL, CRUMBLE, TILT, RAMP, BOOST }

class Zone(val kind: ZoneKind, val s0: Float, val s1: Float, val phase: Float = 0f) {
    /** Bröckelnde Bahn: bis zu dieser Stelle ist sie schon weggebrochen. */
    var front = Float.NEGATIVE_INFINITY
    var triggered = false
    var triggerTime = 0f
}

/**
 * Hindernis auf der oberen Bahn.
 * BLOCK: Quader, man weicht seitlich aus. BAR: niedrige Barriere über die ganze Breite, man muss springen.
 * PENDULUM: pendelnde Kugel quer über die Bahn, man muss im richtigen Moment auf der freien Seite sein.
 */
class Obstacle(
    val kind: ObstacleKind,
    val s: Float,
    val u: Float,
    val halfW: Float,
    val halfLen: Float,
    val height: Float,
    val phase: Float = 0f,
) {
    /** Durch einen Schild zerstört? */
    var smashed = false

    /** Seitliche Position der Pendelkugel zur Zeit time. */
    fun pendulumU(time: Float): Float =
        PENDULUM_AMPLITUDE * sin((2.0 * Math.PI * time / PENDULUM_PERIOD).toFloat() + phase)

    /** Seitliche Position eines Schiebeblocks zur Zeit time. */
    fun sliderU(time: Float): Float =
        SLIDER_AMPLITUDE * sin((2.0 * Math.PI * time / SLIDER_PERIOD).toFloat() + phase)

    /** Aktuelle seitliche Mitte (bewegliche Hindernisse eingerechnet). */
    fun currentU(time: Float): Float = when (kind) {
        ObstacleKind.SLIDER -> sliderU(time)
        ObstacleKind.PENDULUM -> pendulumU(time)
        else -> u
    }

    companion object {
        const val PENDULUM_AMPLITUDE = 1.1f
        const val PENDULUM_PERIOD = 2.4f
        const val PENDULUM_RADIUS = 0.4f
        const val PENDULUM_HEIGHT = 0.75f // Höhe des Kugelmittelpunkts über der Bahn
        const val BLOCK_HEIGHT = 0.9f
        const val BAR_HEIGHT = 0.5f
        const val SLIDER_AMPLITUDE = 0.9f
        const val SLIDER_PERIOD = 2.2f
    }
}

/**
 * Doppeldecker-Abschnitt: Unter der oberen Strecke liegt von s0 bis s1 eine zweite Bahn (depth tiefer, auf jeder
 * Seite overhang breiter). Wer von der oberen Bahn fällt, landet darauf. Am Ende (s1) endet die obere Bahn,
 * die untere läuft als Hauptstrecke weiter, also bleibt es dauerhaft depth tiefer. Zum Ende hin wird die untere
 * Bahn über die Länge taper wieder so schmal wie die normale Strecke.
 */
class Deck(
    val s0: Float,
    val s1: Float,
    val depth: Float,
    val taper: Float,
    val overhang: Float,
    /**
     * > 0: Diagonalbahnen. Sie beginnen so weit seitlich und laufen diagonal zur Mitte, die sie erst am Ende
     * erreichen, wo die obere Bahn endet. So liegt die untere Bahn nie lange unter der oberen und wird nicht verdeckt.
     */
    val spread: Float = 0f,
    /** 0 = je eine Bahn links und rechts, 1 = nur rechts, -1 = nur links. */
    val side: Int = 0,
) {
    /** Seitlicher Abstand der Diagonalbahn(en) von der Mitte. */
    fun spreadAt(s: Float): Float =
        if (spread <= 0f) 0f else spread * (1f - (s - s0) / (s1 - s0)).coerceIn(0f, 1f)
}

/** Sammelbares Teil. layer 0 = Hauptbahn, 1 = untere Bahn im Doppeldecker; h = Höhe über der Bahn. */
class Coin(var s: Float, var u: Float, val layer: Int, var h: Float) {
    var taken = false

    /** Wird gerade vom Magneten angezogen. */
    var attracted = false
}

/** Eine Abzweigung: von s0 bis s1; nur die Spur mit dem seitlichen Abstand survivorU führt weiter. */
class Fork(val s0: Float, val s1: Float, val survivorU: Float, val lanes: Int)

/**
 * Endlose, zufällig erzeugte Strecke aus Geraden, Kurven und Rondellen.
 * Die Strecke wird nach Bedarf vor dem Spieler erzeugt und hinter ihm verworfen.
 */
class Track(private val random: Random) {

    private val samples = ArrayList<Sample>()
    private var baseIdx = 0
    val gaps = ArrayList<Gap>()
    val forks = ArrayList<Fork>()
    val decks = ArrayList<Deck>()
    val obstacles = ArrayList<Obstacle>()
    val coins = ArrayList<Coin>()
    val sideLanes = ArrayList<SideLane>()
    val zones = ArrayList<Zone>()
    val powerUps = ArrayList<PowerUp>()
    private var droppedBase = 0f // Summe der Tiefen schon verworfener Doppeldecker
    val lowGaps = ArrayList<Gap>() // Lücken in der unteren Bahn

    // Zustand des Generators
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private var gyaw = 0f
    private var gs = 0f
    private var curv = 0f
    private var slope = 0f
    private var bank = 0f
    private var edgeL = -BASE_HALF_WIDTH
    private var edgeR = BASE_HALF_WIDTH

    private var pieceLeft = 0f
    private var pieceCurv = 0f
    private var pieceSlope = 0f
    private var pieceBanked = false
    private var pieceEdgeL = -BASE_HALF_WIDTH
    private var pieceEdgeR = BASE_HALF_WIDTH
    private var pieceEdgeRate = NORMAL_EDGE_RATE
    private var pieceCount = 0
    private var afterRondell = false

    // Rondell-Abschnitt: mehrere Stücke (rechts, links, gerade) hintereinander
    private var rondellSegments = 0
    private var rondellSign = 1f
    private var rondellLastWasStraight = true
    private var rondellFirst = false

    // Abzweigung: wird in drei aufeinanderfolgenden Stücken erzeugt (öffnen, Spuren, schließen)
    private var forkStage = 0
    private var forkLanes = 2
    private var forkSurvivor = 0
    private var forkStartS = 0f
    private var lastForkPiece = -100
    private var lastDeckPiece = -100
    private var afterDeck = false

    init {
        // Gerades Stück hinter dem Start, damit man am Anfang kein Bahnende sieht
        val back = (BEHIND_START / DS).toInt()
        baseIdx = -back
        for (i in -back..0) {
            val s = i * DS
            samples += Sample(s, s, 0f, 0f, 0f, 0f, 0f, -BASE_HALF_WIDTH, BASE_HALF_WIDTH, false)
        }
        ensure(LOOKAHEAD)
    }

    val firstIndex: Int get() = baseIdx

    fun indexOf(s: Float): Int = floor(s / DS).toInt()

    fun sampleAtIndex(i: Int): Sample = samples[(i - baseIdx).coerceIn(0, samples.size - 1)]

    /** Interpolierter Streckenzustand an der Stelle s. */
    fun frame(s: Float, out: Frame) {
        val f = s / DS
        val i0 = floor(f).toInt()
        val t = f - i0
        val a = sampleAtIndex(i0)
        val b = sampleAtIndex(i0 + 1)
        out.x = a.x + (b.x - a.x) * t
        out.y = a.y + (b.y - a.y) * t
        out.z = a.z + (b.z - a.z) * t
        var dx = a.dirX + (b.dirX - a.dirX) * t
        var dz = a.dirZ + (b.dirZ - a.dirZ) * t
        val n = hypot(dx, dz)
        if (n > 1e-4f) { dx /= n; dz /= n }
        out.dirX = dx; out.dirZ = dz
        out.rightX = -dz; out.rightZ = dx
        out.bank = a.bank + (b.bank - a.bank) * t
        out.uMin = a.uMin + (b.uMin - a.uMin) * t
        out.uMax = a.uMax + (b.uMax - a.uMax) * t
        out.curvature = a.curvature + (b.curvature - a.curvature) * t
        out.banked = a.banked
    }

    fun uMinAt(s: Float): Float {
        val f = s / DS
        val i0 = floor(f).toInt()
        val t = f - i0
        val a = sampleAtIndex(i0)
        val b = sampleAtIndex(i0 + 1)
        return a.uMin + (b.uMin - a.uMin) * t
    }

    fun uMaxAt(s: Float): Float {
        val f = s / DS
        val i0 = floor(f).toInt()
        val t = f - i0
        val a = sampleAtIndex(i0)
        val b = sampleAtIndex(i0 + 1)
        return a.uMax + (b.uMax - a.uMax) * t
    }

    /**
     * Seitliche Position, auf der man sicher weiterkommt: in einer Abzweigung die weiterführende Spur,
     * sonst die Mitte des begehbaren Bereichs.
     */
    fun targetU(s: Float): Float {
        for (f in forks) if (s >= f.s0 && s <= f.s1) return f.survivorU
        return (uMinAt(s) + uMaxAt(s)) / 2f
    }

    // ------------------------------------------------------------ Besondere Abschnitte

    fun zoneAt(s: Float, kind: ZoneKind): Zone? {
        for (z in zones) if (z.kind == kind && s >= z.s0 && s <= z.s1) return z
        return null
    }

    /** true, wenn (s, u) innerhalb der Bahnbreite liegt (Lücken nicht berücksichtigt). */
    fun withinEdges(s: Float, u: Float): Boolean =
        if (zoneAt(s, ZoneKind.TUNNEL) != null) abs(u) <= TUNNEL_LIMIT else u >= uMinAt(s) && u <= uMaxAt(s)

    /** Höhe der Sprungschanze über der Bahn an (s, u). */
    fun rampHeightAt(s: Float, u: Float): Float {
        val z = zoneAt(s, ZoneKind.RAMP) ?: return 0f
        if (u < uMinAt(s) || u > uMaxAt(s)) return 0f
        return RAMP_HEIGHT * (s - z.s0) / (z.s1 - z.s0)
    }

    /** Neigung der Kippbahn (wie bank: > 0 = rechts tiefer) zur Zeit time; an den Enden sanft auslaufend. */
    fun tiltSlopeAt(s: Float, time: Float): Float {
        val z = zoneAt(s, ZoneKind.TILT) ?: return 0f
        val edge = (min(s - z.s0, z.s1 - s) / 8f).coerceIn(0f, 1f)
        return TILT_SLOPE * edge * sin((2.0 * Math.PI * time / TILT_PERIOD).toFloat() + z.phase)
    }

    /** Wählt für ein gerades Stück manchmal einen besonderen Abschnitt. */
    private fun pickFeature(): ZoneKind? {
        if (pieceCount < 3) return null
        val r = random.nextFloat()
        return when {
            r < 0.11f -> ZoneKind.TUNNEL
            r < 0.22f -> ZoneKind.CRUMBLE
            r < 0.42f -> ZoneKind.TILT
            r < 0.62f -> ZoneKind.RAMP
            else -> null
        }
    }

    private fun addFeature(kind: ZoneKind, start: Float, length: Float) {
        val s0 = ceil(start + 30f)
        when (kind) {
            ZoneKind.TUNNEL -> {
                val s1 = s0 + 90f
                zones += Zone(ZoneKind.TUNNEL, s0, s1)
                // Coins in einer Spirale an den Wänden
                var cs = s0 + 6f
                while (cs < s1 - 6f) {
                    coins += Coin(cs, 3.0f * sin((cs - s0) * 0.08f), 0, 0.45f)
                    cs += 2.2f
                }
            }
            ZoneKind.CRUMBLE -> {
                // Bei Grundtempo holt einen das Wegbrechen nach etwa 80 m ein: nur wer Gas gibt, kommt durch
                val s1 = s0 + 100f
                zones += Zone(ZoneKind.CRUMBLE, s0, s1)
                var cs = s0 + 6f
                while (cs < s1 - 4f) {
                    coins += Coin(cs, 0f, 0, 0.45f)
                    cs += 3f
                }
            }
            ZoneKind.TILT -> {
                zones += Zone(ZoneKind.TILT, s0, s0 + 80f, phase = random.nextFloat() * 6.2831855f)
            }
            ZoneKind.RAMP -> {
                val s1 = s0 + RAMP_LENGTH
                zones += Zone(ZoneKind.RAMP, s0, s1)
                // Hinter der Schanze hört die Bahn auf. Tief unten laufen schmale Landebahnen weit links und/oder
                // rechts heran, die sich erst später unter der Mitte treffen. Wer im Flug nicht zur Seite lenkt,
                // fällt zwischen ihnen hindurch.
                val d0 = ceil(s1 + 3f)
                val d1 = d0 + LEAP_LENGTH
                gaps += Gap(ceil(s1 + 1f), d1, -FULL_GAP_HALF_WIDTH, FULL_GAP_HALF_WIDTH, full = true)
                val laneSide = when (random.nextInt(4)) { 0 -> 1; 1 -> -1; else -> 0 }
                val deck = Deck(d0, d1, LEAP_DEPTH, DECK_TAPER, 0f, spread = LEAP_SPREAD, side = laneSide)
                decks += deck
                lastDeckPiece = pieceCount
                // Coins am Landeplatz zeigen, wohin es geht
                for (side in if (laneSide == 0) intArrayOf(-1, 1) else intArrayOf(laneSide)) {
                    var cs = s1 + 45f
                    while (cs < s1 + 85f) {
                        coins += Coin(cs, side * deck.spreadAt(cs), 1, 0.45f)
                        cs += 2.5f
                    }
                }
            }
            ZoneKind.BOOST -> zones += Zone(ZoneKind.BOOST, s0, s0 + BOOST_LENGTH)
        }
    }

    /** Ab und zu ein Bonus und ein Beschleunigungsstreifen auf normalen Stücken. */
    private fun placeExtras(from: Float, to: Float, straight: Boolean) {
        if (random.nextFloat() < POWER_CHANCE) {
            for (attempt in 0 until 6) {
                val sP = floor(from + 20f + random.nextFloat() * (to - from - 40f))
                val uP = (random.nextInt(3) - 1) * 0.8f
                val clear = gaps.none { sP > it.s0 - 8f && sP < it.s1 + 8f } &&
                    obstacles.none { abs(it.s - sP) < 10f } && coins.none { abs(it.s - sP) < 1.5f }
                if (clear) {
                    powerUps += PowerUp(sP, uP, PowerKind.values()[random.nextInt(PowerKind.values().size)])
                    break
                }
            }
        }
        if (straight && random.nextFloat() < BOOST_CHANCE) {
            for (attempt in 0 until 6) {
                val sB = floor(from + 15f + random.nextFloat() * (to - from - 40f))
                val clear = gaps.none { sB > it.s0 - 6f && sB < it.s1 + 25f } && obstacles.none { abs(it.s - sB) < 25f }
                if (clear) {
                    zones += Zone(ZoneKind.BOOST, sB, sB + BOOST_LENGTH)
                    break
                }
            }
        }
    }

    // ------------------------------------------------------------ Seitenbahn

    fun sideLaneAt(s: Float): SideLane? {
        for (l in sideLanes) if (s >= l.s0 && s < l.s1) return l
        return null
    }

    fun sideMinAt(l: SideLane, s: Float): Float =
        if (l.side > 0) uMaxAt(s) + SIDE_GAP else uMinAt(s) - SIDE_GAP - SIDE_WIDTH

    fun sideMaxAt(l: SideLane, s: Float): Float =
        if (l.side > 0) uMaxAt(s) + SIDE_GAP + SIDE_WIDTH else uMinAt(s) - SIDE_GAP

    /** Höhenversatz der Seitenbahn. */
    fun sideOffsetAt(s: Float): Float = mainOffsetAt(s) - SIDE_DEPTH

    fun sideSolid(s: Float, u: Float): Boolean {
        val l = sideLaneAt(s) ?: return false
        return u >= sideMinAt(l, s) && u <= sideMaxAt(l, s)
    }

    /** true, wenn man auf Höhe level auf einer Seitenbahn steht. */
    fun isOnSideLane(s: Float, level: Float): Boolean =
        sideLaneAt(s) != null && abs(level - sideOffsetAt(s)) < 0.3f

    private fun addSideLane(start: Float, length: Float) {
        val s0 = ceil(start + 12f)
        val s1 = floor(start + length - 8f)
        if (s1 - s0 < 20f) return
        val side = if (random.nextBoolean()) 1 else -1
        sideLanes += SideLane(s0, s1, side)
        // Die ganze Seitenbahn ist voller Coins: der Anreiz, hinunterzurollen
        val u = side * (BASE_HALF_WIDTH + SIDE_GAP + SIDE_WIDTH / 2f)
        var cs = s0 + 3f
        while (cs < s1 - 4f) {
            coins += Coin(cs, u, 2, 0.45f)
            cs += SIDE_COIN_SPACING
        }
    }

    // ------------------------------------------------------------ Untere Bahn

    private fun deckAt(s: Float): Deck? {
        for (d in decks) if (s >= d.s0 && s < d.s1) return d
        return null
    }

    /** Höhenversatz der Hauptbahn an der Stelle s (0 am Anfang, nach jedem Doppeldecker eine Stufe tiefer). */
    fun mainOffsetAt(s: Float): Float {
        var drop = droppedBase
        for (d in decks) if (d.s1 <= s) drop += d.depth
        return -drop
    }

    /** Höhenversatz der unteren Bahn (ohne Doppeldecker identisch mit der Hauptbahn). */
    fun lowerOffsetAt(s: Float): Float = mainOffsetAt(s) - (deckAt(s)?.depth ?: 0f)

    /** Höhe der tiefsten Bahn an der Stelle s. */
    fun lowestAt(s: Float): Float = lowerOffsetAt(s)

    /** true, wenn man auf Höhe level in einem Doppeldecker-Abschnitt auf der unteren Bahn steht. */
    fun isOnLower(s: Float, level: Float): Boolean = deckAt(s) != null && level < mainOffsetAt(s) - 0.5f

    fun hasDeckAt(s: Float): Boolean = deckAt(s) != null

    private fun overhangAt(s: Float): Float {
        val d = deckAt(s) ?: return 0f
        return if (s <= d.s1 - d.taper) d.overhang else d.overhang * (d.s1 - s) / d.taper
    }

    private val laneLo = FloatArray(2)
    private val laneHi = FloatArray(2)

    /**
     * Bahnen der unteren Ebene an der Stelle s (seitliche Bereiche in lo/hi). Normal eine breite Bahn,
     * bei der V-Variante zwei, die sich gegen Ende zu einer vereinigen. Gibt die Anzahl zurück (0 = keine).
     */
    fun lowerLanesAt(s: Float, lo: FloatArray, hi: FloatArray): Int {
        val d = deckAt(s) ?: return 0
        val a = uMinAt(s)
        val b = uMaxAt(s)
        if (d.spread <= 0f) {
            lo[0] = a - overhangAt(s)
            hi[0] = b + overhangAt(s)
            return 1
        }
        val off = d.spreadAt(s)
        if (d.side != 0) {
            lo[0] = a + d.side * off
            hi[0] = b + d.side * off
            return 1
        }
        if (a + off <= b - off) {
            lo[0] = a - off
            hi[0] = b + off
            return 1
        }
        lo[0] = a - off; hi[0] = b - off
        lo[1] = a + off; hi[1] = b + off
        return 2
    }

    fun lowerMinAt(s: Float): Float = if (lowerLanesAt(s, laneLo, laneHi) == 0) uMinAt(s) else laneLo[0]

    fun lowerMaxAt(s: Float): Float {
        val n = lowerLanesAt(s, laneLo, laneHi)
        return if (n == 0) uMaxAt(s) else laneHi[n - 1]
    }

    /** true, wenn an der Stelle (s, u) die untere Bahn Boden hat. */
    fun lowerSolid(s: Float, u: Float): Boolean {
        val n = lowerLanesAt(s, laneLo, laneHi)
        if (n == 0) return false
        var inside = false
        for (k in 0 until n) if (u >= laneLo[k] && u <= laneHi[k]) inside = true
        if (!inside) return false
        for (g in lowGaps) {
            if (s >= g.s0 && s <= g.s1 && u >= g.u0 && u <= g.u1) return false
        }
        return true
    }

    /** true, wenn an der Stelle (s, u) Boden ist (innerhalb der Breite und nicht in einer Lücke). */
    fun isSolid(s: Float, u: Float): Boolean {
        // In der Röhre trägt auch die Wand
        if (zoneAt(s, ZoneKind.TUNNEL) != null) return abs(u) <= TUNNEL_LIMIT
        if (u < uMinAt(s) || u > uMaxAt(s)) return false
        val crumble = zoneAt(s, ZoneKind.CRUMBLE)
        if (crumble != null && s < crumble.front) return false
        for (g in gaps) {
            if (s >= g.s0 && s <= g.s1 && u >= g.u0 && u <= g.u1) return false
        }
        return true
    }

    fun ensure(sMax: Float) {
        while (gs < sMax) {
            if (pieceLeft <= 0f) newPiece()
            step()
        }
    }

    /** Verwirft alles weit hinter s. */
    fun prune(s: Float) {
        val drop = indexOf(s - KEEP_BEHIND) - baseIdx
        if (drop > 100) {
            samples.subList(0, drop).clear()
            baseIdx += drop
        }
        gaps.removeAll { it.s1 < s - KEEP_BEHIND }
        forks.removeAll { it.s1 < s - KEEP_BEHIND }
        val old = decks.filter { it.s1 < s - KEEP_BEHIND }
        for (d in old) droppedBase += d.depth
        decks.removeAll(old.toSet())
        coins.removeAll { it.s < s - KEEP_BEHIND }
        sideLanes.removeAll { it.s1 < s - KEEP_BEHIND }
        zones.removeAll { it.s1 < s - KEEP_BEHIND }
        powerUps.removeAll { it.s < s - KEEP_BEHIND }
        obstacles.removeAll { it.s < s - KEEP_BEHIND }
        lowGaps.removeAll { it.s1 < s - KEEP_BEHIND }
    }

    // ------------------------------------------------------------ Erzeugung

    private fun step() {
        curv += clampDelta(pieceCurv - curv, CURV_RATE * DS)
        slope += clampDelta(pieceSlope - slope, SLOPE_RATE * DS)
        val bankTarget = if (pieceBanked && pieceCurv != 0f) (if (pieceCurv > 0f) BANK_SLOPE else -BANK_SLOPE) else 0f
        bank += clampDelta(bankTarget - bank, BANK_RATE * DS)
        edgeL += clampDelta(pieceEdgeL - edgeL, pieceEdgeRate * DS)
        edgeR += clampDelta(pieceEdgeR - edgeR, pieceEdgeRate * DS)

        gyaw += curv * DS
        gx += cos(gyaw) * DS
        gz += sin(gyaw) * DS
        gy += slope * DS
        gs += DS
        pieceLeft -= DS
        samples += Sample(gs, gx, gy, gz, gyaw, curv, bank, edgeL, edgeR, pieceBanked)
    }

    private fun newPiece() {
        pieceCount++
        val d = min(gs / 4000f, 1f)
        if (forkStage > 0) {
            nextForkStage(d)
            return
        }
        if (rondellSegments > 0) {
            nextRondellSegment(d)
            return
        }
        when {
            pieceCount == 1 -> normalPiece(100f, 0f, 0f, 0f, d)
            afterDeck -> {
                // Nach dem Abstieg Platz zum Landen, dazu ein Richtungswechsel per weiter Kurve
                afterDeck = false
                val sign = if (random.nextBoolean()) 1f else -1f
                normalPiece(90f, sign / 70f, 0f, 0f, d)
            }
            afterRondell -> {
                afterRondell = false
                normalPiece(65f, 0f, 0f, 0f, d)
            }
            pieceCount >= 4 && random.nextFloat() < 0.22f -> {
                // Rondell: breit, schräg, bergab, rosa. Es wechselt zwischen Rechts-, Linkskurven und
                // geraden Stücken zum Erholen, damit es nicht immer nur im Kreis geht.
                rondellSegments = 3 + random.nextInt(3)
                rondellLastWasStraight = true
                rondellFirst = true
                nextRondellSegment(d)
            }
            pieceCount >= 5 && pieceCount - lastForkPiece >= 3 && random.nextFloat() < 0.2f -> beginFork(d)
            pieceCount >= 3 && pieceCount - lastForkPiece >= 3 && pieceCount - lastDeckPiece >= 2 &&
                random.nextFloat() < 0.4f -> deckPiece(d)
            random.nextFloat() < 0.4f -> {
                val start = gs
                val feature = pickFeature()
                if (feature != null) {
                    // Besonderer Abschnitt auf einem geraden, ebenen Stück ohne Lücken und Hindernisse
                    val length = if (feature == ZoneKind.RAMP) 200f else 170f + random.nextFloat() * 30f
                    startPiece(length, 0f, 0f, false, -BASE_HALF_WIDTH, BASE_HALF_WIDTH, 0f, d, NORMAL_EDGE_RATE, withCoins = false)
                    addFeature(feature, start, length)
                } else {
                    val length = 80f + random.nextFloat() * 80f
                    normalPiece(length, 0f, -0.07f + random.nextFloat() * 0.12f, 1f, d)
                    // Oft läuft neben der Bahn eine tiefere Seitenbahn mit: runterrollen oder wieder hochspringen
                    if (pieceCount - lastForkPiece >= 3 && random.nextFloat() < 0.6f) addSideLane(start, length)
                }
            }
            else -> {
                val sign = if (random.nextBoolean()) 1f else -1f
                // Weite Kurven: bei 110 km/h wäre ein enger Radius mit der Lenkung nicht zu halten
                val radius = max(34f, 42f + random.nextFloat() * 26f - d * 8f)
                val angle = Math.toRadians((50 + random.nextInt(70)).toDouble()).toFloat()
                normalPiece(angle * radius, sign / radius, 0f, 0.5f, d)
            }
        }
    }

    private fun nextRondellSegment(d: Float) {
        rondellSegments--
        val first = rondellFirst
        rondellFirst = false
        val straight = !first && !rondellLastWasStraight && random.nextFloat() < 0.35f
        if (straight) {
            rondellLastWasStraight = true
            val length = 30f + random.nextFloat() * 20f
            startPiece(length, 0f, -0.10f, true, -RONDELL_HALF_WIDTH, RONDELL_HALF_WIDTH, 0f, d, 0.1f, withCoins = false)
            rondellCoins(gs, gs + length)
        } else {
            // Kurve: gleiche oder entgegengesetzte Richtung wie die letzte
            rondellSign = when {
                first -> if (random.nextBoolean()) 1f else -1f
                random.nextFloat() < 0.55f -> -rondellSign
                else -> rondellSign
            }
            rondellLastWasStraight = false
            val radius = 18f + random.nextFloat() * 6f
            val angle = Math.toRadians((70 + random.nextInt(110)).toDouble()).toFloat()
            startPiece(angle * radius, rondellSign / radius, -0.10f, true, -RONDELL_HALF_WIDTH, RONDELL_HALF_WIDTH, 0f, d, 0.1f, withCoins = false)
            rondellCoins(gs, gs + angle * radius)
        }
        if (rondellSegments == 0) afterRondell = true
    }

    /** Coins im Rondell: eine Schlangenlinie, die zum Lenken einlädt (keine Lücken oder Hindernisse dort). */
    private fun rondellCoins(from: Float, to: Float) {
        if (random.nextFloat() > 0.75f) return
        val phase = random.nextFloat() * 6.28f
        var s = from + 6f
        while (s < to - 4f) {
            coins += Coin(s, 1.4f * sin((s - from) * 0.09f + phase), 0, 0.45f)
            s += 2.4f
        }
    }

    private fun normalPiece(length: Float, curvature: Float, slopeTarget: Float, gapChance: Float, d: Float) =
        startPiece(length, curvature, slopeTarget, false, -BASE_HALF_WIDTH, BASE_HALF_WIDTH, gapChance, d, NORMAL_EDGE_RATE)

    private fun startPiece(
        length: Float, curvature: Float, slopeTarget: Float, banked: Boolean,
        edgeLeft: Float, edgeRight: Float, gapChance: Float, d: Float, edgeRate: Float,
        withCoins: Boolean = true,
    ) {
        pieceLeft = length
        pieceCurv = curvature
        pieceSlope = slopeTarget
        pieceBanked = banked
        pieceEdgeL = edgeLeft
        pieceEdgeR = edgeRight
        pieceEdgeRate = edgeRate
        if (gapChance > 0f) placeGaps(gs, gs + length, gapChance, d)
        if (withCoins) placeCoins(gs, gs + length)
        if (withCoins && gapChance > 0f && !banked) placeExtras(gs, gs + length, curvature == 0f)
    }

    // ------------------------------------------------------------ Doppeldecker

    private fun deckPiece(d: Float) {
        lastDeckPiece = pieceCount
        afterDeck = true
        val s0 = gs
        val length = DECK_LENGTH
        // Obere Bahn: gerade, mit normalen Lücken. Fällt man hinein, landet man auf der unteren Bahn.
        startPiece(length, 0f, 0f, false, -BASE_HALF_WIDTH, BASE_HALF_WIDTH, 0.9f, d, NORMAL_EDGE_RATE)
        // Jedes zweite Mal die V-Variante: zwei Bahnen weit links und rechts, die diagonal unter die Bahn laufen
        // Untere Bahn(en) seitlich daneben, die diagonal unter die Hauptbahn laufen: von beiden Seiten oder nur einer
        val laneSide = when (random.nextInt(3)) { 0 -> 0; 1 -> 1; else -> -1 }
        val deck = Deck(s0, s0 + length, DECK_DEPTH, DECK_TAPER, 0f, spread = V_SPREAD, side = laneSide)
        decks += deck
        // Die unteren Bahnen haben keine Lücken: wer sich fallen lässt, soll sicher landen können.
        // Coins entlang der Diagonalbahn(en) machen den Absprung lohnend.
        for (side in if (laneSide == 0) intArrayOf(-1, 1) else intArrayOf(laneSide)) {
            var cs = s0 + 25f + random.nextFloat() * 40f
            repeat(10) {
                coins += Coin(cs, side * deck.spreadAt(cs), 1, 0.45f)
                cs += 2.2f
            }
        }
    }

    // ------------------------------------------------------------ Coins

    private fun placeCoins(from: Float, to: Float) {
        var s = from + 6f
        while (s < to - 10f) {
            if (random.nextFloat() < 0.6f) coinLine(s, 0, -0.9f + random.nextFloat() * 1.8f)
            s += 20f + random.nextFloat() * 14f
        }
        for (g in gaps) if (g.full && g.s0 >= from && g.s1 <= to && random.nextFloat() < 0.6f) coinArc(g, 0)
    }

    private fun coinLine(s0: Float, layer: Int, u: Float) {
        val n = 5 + random.nextInt(3)
        for (k in 0 until n) {
            val s = s0 + k * 1.6f
            if (!coinSpotFree(s, u, layer)) continue
            coins += Coin(s, u, layer, 0.45f)
        }
    }

    /** Coins in einem Bogen über einer Lücke: sie liegen auf der Flugbahn eines Sprungs. */
    private fun coinArc(g: Gap, layer: Int) {
        val mid = (g.s0 + g.s1) / 2f
        for (k in 0..4) {
            val x = (k - 2) / 2f
            coins += Coin(mid + (k - 2) * 2f, 0f, layer, 0.45f + 0.75f * (1f - x * x))
        }
    }

    private fun coinSpotFree(s: Float, u: Float, layer: Int): Boolean {
        if (layer == 0) {
            if (gaps.any { s > it.s0 - 0.8f && s < it.s1 + 0.8f && u > it.u0 - 0.5f && u < it.u1 + 0.5f }) return false
            return obstacles.none {
                abs(it.s - s) < 2f && (it.kind != ObstacleKind.BLOCK || abs(it.u - u) < 1.1f)
            }
        }
        return lowGaps.none { s > it.s0 - 0.8f && s < it.s1 + 0.8f }
    }

    // ------------------------------------------------------------ Abzweigung

    fun forkAt(s: Float): Fork? = forks.firstOrNull { s >= it.s0 && s <= it.s1 }

    /**
     * Ziel eines Spursprungs in einer Abzweigung: die nächste Spurmitte in Kipprichtung. Ohne Kippen springt man
     * Richtung weiterführender Spur; liegt man schon darauf, bleibt man in der Spur.
     */
    fun forkHopTarget(f: Fork, u: Float, steer: Float): Float {
        // Die Richtung kommt nur aus der Neigung: ohne Neigung springt die Kugel bloß nach oben
        val dir = when {
            steer > HOP_TILT -> 1
            steer < -HOP_TILT -> -1
            else -> 0
        }
        if (dir == 0) return u
        var best = Float.NaN
        for (i in 0 until f.lanes) {
            val c = laneCenter(i, f.lanes)
            if ((c - u) * dir > 0.7f && (best.isNaN() || abs(c - u) < abs(best - u))) best = c
        }
        return if (best.isNaN()) u else best
    }

    private fun laneCenter(lane: Int, lanes: Int): Float =
        (lane - (lanes - 1) / 2f) * (LANE_WIDTH + VOID_WIDTH)

    private fun forkHalfWidth(lanes: Int): Float = (lanes * LANE_WIDTH + (lanes - 1) * VOID_WIDTH) / 2f

    private fun beginFork(d: Float) {
        forkLanes = if (gs > 600f && random.nextBoolean()) 3 else 2
        forkSurvivor = random.nextInt(forkLanes)
        forkStartS = gs
        forkStage = 1
        val h = forkHalfWidth(forkLanes)
        // 1. Die Strecke wird breiter
        startPiece(60f, 0f, 0f, false, -h, h, 0f, d, FORK_EDGE_RATE, withCoins = false)
    }

    private fun nextForkStage(d: Float) {
        val h = forkHalfWidth(forkLanes)
        if (forkStage == 1) {
            forkStage = 2
            // 2. Mehrere Spuren mit Lücken dazwischen. Nur eine Spur führt weiter, die anderen enden im Leeren.
            val length = 120f
            startPiece(length, 0f, 0f, false, -h, h, 0f, d, FORK_EDGE_RATE, withCoins = false)
            val cut = gs + 80f
            for (i in 0 until forkLanes - 1) {
                val c = laneCenter(i, forkLanes)
                gaps += Gap(gs, gs + length, c + LANE_WIDTH / 2f, c + LANE_WIDTH / 2f + VOID_WIDTH)
            }
            for (i in 0 until forkLanes) {
                if (i == forkSurvivor) continue
                val c = laneCenter(i, forkLanes)
                val u0 = if (i == 0) -h - 2f else c - LANE_WIDTH / 2f
                val u1 = if (i == forkLanes - 1) h + 2f else c + LANE_WIDTH / 2f
                gaps += Gap(cut, gs + length + CLOSE_LENGTH, u0, u1) // bis zum Ende der Abzweigung
            }
        } else {
            forkStage = 0
            lastForkPiece = pieceCount // danach mindestens zwei normale Stücke, damit sich die Strecke wieder zentrieren kann
            // 3. Die Strecke verengt sich auf die überlebende Spur
            val c = laneCenter(forkSurvivor, forkLanes)
            val length = CLOSE_LENGTH
            startPiece(length, 0f, 0f, false, c - BASE_HALF_WIDTH, c + BASE_HALF_WIDTH, 0f, d, FORK_EDGE_RATE, withCoins = false)
            forks += Fork(forkStartS, gs + length, c, forkLanes)
        }
    }

    private fun placeGaps(from: Float, to: Float, chance: Float, d: Float) {
        var s = from + 30f
        while (true) {
            val len = 2f + random.nextFloat() + d * 0.4f
            if (s + len > to - 20f) break
            if (random.nextFloat() < chance) addGap(s, s + len)
            val spacing = 40f + random.nextFloat() * 24f - d * 6f
            // Im längeren Zwischenstück ab und zu ein Hindernis, weit genug hinter der Landung eines Sprungs
            if (spacing >= 52f && s + len + spacing < to - 8f && random.nextFloat() < 0.7f + d * 0.3f) {
                // mindestens 24 m hinter der Lücke (hinter der Landung, Zeit zum Ausweichen) und 24 m vor der nächsten
                addObstacle(s + len + 24f + random.nextFloat() * (spacing - 48f))
            }
            s += len + spacing
        }
    }

    private fun addObstacle(at: Float) {
        val sPos = floor(at)
        val r = random.nextFloat()
        obstacles += when {
            r < 0.32f -> {
                val u = -1.0f + random.nextFloat() * 2f
                Obstacle(ObstacleKind.BLOCK, sPos, u, 0.5f, 0.5f, Obstacle.BLOCK_HEIGHT)
            }
            r < 0.52f -> Obstacle(
                ObstacleKind.SLIDER, sPos, 0f, 0.5f, 0.5f, Obstacle.BLOCK_HEIGHT, phase = random.nextFloat() * 6.2831855f,
            )
            r < 0.74f -> Obstacle(ObstacleKind.BAR, sPos, 0f, FULL_GAP_HALF_WIDTH, 0.3f, Obstacle.BAR_HEIGHT)
            else -> Obstacle(
                ObstacleKind.PENDULUM, sPos, 0f, Obstacle.PENDULUM_AMPLITUDE, Obstacle.PENDULUM_RADIUS,
                Obstacle.PENDULUM_HEIGHT, phase = random.nextFloat() * 6.2831855f,
            )
        }
    }

    private fun addGap(s0: Float, s1: Float) {
        // Auf ganze Meter runden, damit die Darstellung sauber an Segmentgrenzen liegt
        val a = floor(s0)
        val b = ceil(s1)
        if (random.nextFloat() < 0.55f) {
            // Ganze Breite (großzügig, auch wenn die Strecke seitlich versetzt ist): springen ist Pflicht
            gaps += Gap(a, b, -FULL_GAP_HALF_WIDTH, FULL_GAP_HALF_WIDTH, full = true)
        } else {
            // Teil-Lücke: springen geht nicht, man muss auf der durchgehenden Bahn bleiben.
            // Es bleibt immer mindestens ein Streifen von gut einem Meter Breite frei.
            val w = 1.2f + random.nextFloat() * 0.4f
            val h = BASE_HALF_WIDTH
            when (random.nextInt(3)) {
                // Lücke reicht bis zum linken bzw. rechten Rand der Bahn: dort bleibt kein schmaler Reststreifen,
                // und die Umrandung wird ein U
                0 -> gaps += Gap(a, b, -FULL_GAP_HALF_WIDTH, -h + w + random.nextFloat() * 0.3f)
                1 -> gaps += Gap(a, b, h - w - random.nextFloat() * 0.3f, FULL_GAP_HALF_WIDTH)
                else -> gaps += Gap(a, b, -w / 2f, w / 2f) // in der Mitte: beide Seiten sind frei
            }
        }
    }

    private fun clampDelta(delta: Float, maxStep: Float) = delta.coerceIn(-maxStep, maxStep)

    companion object {
        const val DS = 0.5f
        const val BASE_HALF_WIDTH = 1.6f
        const val RONDELL_HALF_WIDTH = 2.6f
        const val LOOKAHEAD = 160f
        const val BEHIND_START = 80f
        const val V_SPREAD = 7f
        const val SIDE_DEPTH = 0.9f
        const val SIDE_GAP = 0.3f
        const val SIDE_WIDTH = 2.4f
        const val SIDE_COIN_SPACING = 1.8f
        const val TUNNEL_RADIUS = 2.4f
        const val TUNNEL_LIMIT = 5.3f // seitliche Reichweite in der Röhre (etwa 125 Grad die Wand hinauf)
        const val RAMP_LENGTH = 8f
        const val RAMP_HEIGHT = 1.0f
        const val RAMP_LAUNCH = 9f
        const val RAMP_GRAVITY = 16f
        const val TILT_SLOPE = 0.6f
        const val TILT_PERIOD = 3.2f
        const val CRUMBLE_SPEED = 36f // so schnell bricht die bröckelnde Bahn hinter einem weg (130 km/h)
        const val CRUMBLE_LAG = 14f // so weit hinter der Kugel beginnt sie
        const val BOOST_LENGTH = 5f
        const val HOP_TILT = 0.3f // so weit muss man neigen, damit ein Spursprung zur Seite geht
        const val LEAP_LENGTH = 140f // Landebahnen hinter der Schanze
        const val LEAP_DEPTH = 5f
        const val LEAP_SPREAD = 8.5f
        const val POWER_CHANCE = 0.35f
        const val BOOST_CHANCE = 0.4f
        const val KEEP_BEHIND = 40f

        private const val CURV_RATE = 0.02f
        private const val SLOPE_RATE = 0.02f
        private const val BANK_RATE = 0.05f
        private const val NORMAL_EDGE_RATE = 0.08f
        private const val FORK_EDGE_RATE = 0.15f
        private const val CLOSE_LENGTH = 65f
        private const val DECK_LENGTH = 190f
        private const val DECK_DEPTH = 4f
        private const val DECK_TAPER = 40f
        private const val DECK_OVERHANG = 2f
        private const val FULL_GAP_HALF_WIDTH = 8f
        const val LANE_WIDTH = 2.0f
        const val VOID_WIDTH = 0.8f
        private const val BANK_SLOPE = 0.5f
    }
}
