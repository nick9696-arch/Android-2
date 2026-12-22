package com.example.tiltrunner.gl

import com.example.tiltrunner.game.ZoneKind
import com.example.tiltrunner.game.Sample
import com.example.tiltrunner.game.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Strecke, Röhre und Seitenbahnen zeichnen.

// ------------------------------------------------------------------ Zeichnen: Strecke

internal fun TiltRunnerGame.drawTrack() {
    val t = world.track
    val sBall = world.s
    val iFirst = max(t.indexOf(sBall - VIEW_BEHIND), t.firstIndex)
    val iEnd = t.indexOf(sBall + VIEW_AHEAD)

    lowerPass = false
    drawLayer(t, iFirst, iEnd, sBall)

    // Untere Bahnen der Doppeldecker-Abschnitte
    lowerPass = true
    for (deck in t.decks) {
        val from = max(iFirst, t.indexOf(deck.s0))
        val to = min(iEnd, t.indexOf(deck.s1) + 1)
        if (to > from) drawLayer(t, from, to, sBall)
    }
    lowerPass = false
}

internal fun TiltRunnerGame.drawLayer(t: Track, iFrom: Int, iTo: Int, sBall: Float) {
    var i = iFrom
    while (i < iTo) {
        val dist = i * Track.DS - sBall
        // In der Ferne gröber zeichnen (nur auf geraden Indizes, damit Lücken-Grenzen passen)
        val k = if (dist > NEAR_DETAIL && i % 2 == 0) 2 else 1
        drawSlab(t, t.sampleAtIndex(i), t.sampleAtIndex(i + k), dist)
        i += k
    }
}

internal fun TiltRunnerGame.drawSlab(t: Track, a: Sample, b: Sample, dist: Float) {
    val lower = lowerPass
    val sMid = (a.s + b.s) / 2f
    if (lower && !t.hasDeckAt(sMid)) return
    layerOff = if (lower) t.lowerOffsetAt(sMid) else t.mainOffsetAt(sMid)
    tiltPass = !lower && t.zoneAt(sMid, ZoneKind.TILT) != null
    // Röhre: statt der flachen Bahn die Röhrenwand zeichnen
    if (!lower && t.zoneAt(sMid, ZoneKind.TUNNEL) != null) {
        drawTubeSlab(a, b, sMid, dist)
        return
    }
    // Grundbahnen dieses Abschnitts (oben eine, unten eine oder zwei Diagonalbahnen), je an a, Mitte und b
    val lanes: Int
    if (lower) {
        lanes = t.lowerLanesAt(sMid, laneMidLo, laneMidHi)
        if (lanes == 0) return
        // Wechselt die Anzahl innerhalb des Abschnitts (Bahnen laufen zusammen), gelten die Werte der Mitte
        if (t.lowerLanesAt(a.s, laneALo, laneAHi) != lanes) copyLanes(laneMidLo, laneMidHi, laneALo, laneAHi, lanes)
        if (t.lowerLanesAt(b.s, laneBLo, laneBHi) != lanes) copyLanes(laneMidLo, laneMidHi, laneBLo, laneBHi, lanes)
    } else {
        lanes = 1
        laneALo[0] = a.uMin; laneAHi[0] = a.uMax
        laneBLo[0] = b.uMin; laneBHi[0] = b.uMax
        laneMidLo[0] = (a.uMin + b.uMin) / 2f; laneMidHi[0] = (a.uMax + b.uMax) / 2f
    }

    // Bodenstücke dieses Abschnitts: Bahnen minus aktive Lücken (jedes Stück merkt sich seine Bahn)
    var n = lanes
    for (k in 0 until lanes) { lo[k] = laneMidLo[k]; hi[k] = laneMidHi[k]; laneOf[k] = k }
    for (g in if (lower) t.lowGaps else t.gaps) {
        if (!(g.s0 < sMid && g.s1 > sMid)) continue
        var m = 0
        for (j in 0 until n) {
            if (g.u1 <= lo[j] || g.u0 >= hi[j]) {
                keepLo[m] = lo[j]; keepHi[m] = hi[j]; keepLane[m] = laneOf[j]; m++
            } else {
                if (g.u0 - lo[j] > MIN_PIECE && m < keepLo.size) { keepLo[m] = lo[j]; keepHi[m] = g.u0; keepLane[m] = laneOf[j]; m++ }
                if (hi[j] - g.u1 > MIN_PIECE && m < keepLo.size) { keepLo[m] = g.u1; keepHi[m] = hi[j]; keepLane[m] = laneOf[j]; m++ }
            }
        }
        n = min(m, lo.size)
        for (j in 0 until n) { lo[j] = keepLo[j]; hi[j] = keepHi[j]; laneOf[j] = keepLane[j] }
    }

    if (n == 0) return

    // Farben: dunkler Graphit-Boden mit hellem Leuchtrand. Normal cyan, Rondell magenta, untere Bahn violett.
    val band = floor(sMid / 3f).toInt() and 1
    val baseR: Float; val baseG: Float; val baseB: Float
    val neonR: Float; val neonG: Float; val neonB: Float
    if (lower) {
        // Untere Bahnen etwas heller, damit man sie von oben gut sieht und anpeilen kann
        if (band == 0) { baseR = 0.20f; baseG = 0.14f; baseB = 0.38f } else { baseR = 0.16f; baseG = 0.11f; baseB = 0.32f }
        neonR = 0.80f; neonG = 0.55f; neonB = 1.0f
    } else if (a.banked) {
        if (band == 0) { baseR = 0.22f; baseG = 0.09f; baseB = 0.24f } else { baseR = 0.18f; baseG = 0.07f; baseB = 0.20f }
        neonR = 1.0f; neonG = 0.25f; neonB = 0.75f
    } else if (tiltPass) {
        // Kippbahn: warmes Orange
        if (band == 0) { baseR = 0.22f; baseG = 0.16f; baseB = 0.10f } else { baseR = 0.18f; baseG = 0.13f; baseB = 0.08f }
        neonR = 1.0f; neonG = 0.6f; neonB = 0.1f
    } else {
        if (band == 0) { baseR = 0.14f; baseG = 0.16f; baseB = 0.23f } else { baseR = 0.11f; baseG = 0.13f; baseB = 0.19f }
        neonR = 0.10f; neonG = 0.85f; neonB = 1.0f
    }
    val topR = fogged(dist, baseR, HOR_R); val topG = fogged(dist, baseG, HOR_G); val topB = fogged(dist, baseB, HOR_B)
    val sideR = fogged(dist, baseR * 0.45f, HOR_R); val sideG = fogged(dist, baseG * 0.45f, HOR_G); val sideB = fogged(dist, baseB * 0.45f, HOR_B)
    val capR = fogged(dist, baseR * 0.7f, HOR_R); val capG = fogged(dist, baseG * 0.7f, HOR_G); val capB = fogged(dist, baseB * 0.7f, HOR_B)
    val rimR = fogged(dist, neonR, HOR_R); val rimG = fogged(dist, neonG, HOR_G); val rimB = fogged(dist, neonB, HOR_B)
    // Lückenränder leuchten im gleichen Rosa wie das Rondell
    val pkR = fogged(dist, 1.0f, HOR_R); val pkG = fogged(dist, 0.22f, HOR_G); val pkB = fogged(dist, 0.72f, HOR_B)
    val dashR = fogged(dist, 0.40f, HOR_R); val dashG = fogged(dist, 0.46f, HOR_G); val dashB = fogged(dist, 0.62f, HOR_B)

    for (j in 0 until n) {
        val ln = laneOf[j]
        val leftOuter = lo[j] <= laneMidLo[ln] + 0.001f
        val rightOuter = hi[j] >= laneMidHi[ln] - 0.001f
        val uLa = if (leftOuter) laneALo[ln] else lo[j]
        val uLb = if (leftOuter) laneBLo[ln] else lo[j]
        val uRa = if (rightOuter) laneAHi[ln] else hi[j]
        val uRb = if (rightOuter) laneBHi[ln] else hi[j]

        flat(a, uLa, uRa, b, uLb, uRb, 0f, topR, topG, topB)
        strip(a, uLa, b, uLb, 0f, -THICKNESS, sideR, sideG, sideB)
        strip(a, uRa, b, uRb, 0f, -THICKNESS, sideR, sideG, sideB)

        // Gestrichelte Mittellinie (nur auf der normalen oberen Bahn)
        if (!lower && !a.banked && lo[j] < -0.06f && hi[j] > 0.06f && (floor(sMid / 1.5f).toInt() and 1) == 0) {
            flat(a, -0.05f, 0.05f, b, -0.05f, 0.05f, 0.012f, dashR, dashG, dashB)
        }

        // Rosa Leuchtstreifen an den Seitenrändern von Lücken (Innenränder, nicht die äußere Kante der Bahn)
        if (!leftOuter) flat(a, uLa, uLa + GAP_EDGE_W, b, uLb, uLb + GAP_EDGE_W, 0.015f, pkR, pkG, pkB)
        if (!rightOuter) flat(a, uRa - GAP_EDGE_W, uRa, b, uRb - GAP_EDGE_W, uRb, 0.015f, pkR, pkG, pkB)

        // Leuchtende Randleisten
        if (leftOuter) {
            strip(a, uLa + RIM_W, b, uLb + RIM_W, 0f, RIM_H, rimR * 0.45f, rimG * 0.45f, rimB * 0.45f)
            flat(a, uLa, uLa + RIM_W, b, uLb, uLb + RIM_W, RIM_H, rimR, rimG, rimB)
            strip(a, uLa, b, uLb, 0f, RIM_H, rimR * 0.7f, rimG * 0.7f, rimB * 0.7f)
        }
        if (rightOuter) {
            strip(a, uRa - RIM_W, b, uRb - RIM_W, 0f, RIM_H, rimR * 0.45f, rimG * 0.45f, rimB * 0.45f)
            flat(a, uRa - RIM_W, uRa, b, uRb - RIM_W, uRb, RIM_H, rimR, rimG, rimB)
            strip(a, uRa, b, uRb, 0f, RIM_H, rimR * 0.7f, rimG * 0.7f, rimB * 0.7f)
        }

        // Stirnflächen an Lückenrändern, mit leuchtender Kante oben
        val mid = (lo[j] + hi[j]) / 2f
        val solidBefore = if (lower) t.lowerSolid(a.s - 0.25f, mid) else t.isSolid(a.s - 0.25f, mid)
        // Am Ende des Doppeldeckers läuft die untere Bahn auf gleicher Höhe als Hauptbahn weiter
        val solidAfter = if (lower) {
            t.lowerSolid(b.s + 0.25f, mid) || (!t.hasDeckAt(b.s + 0.25f) && t.isSolid(b.s + 0.25f, mid))
        } else {
            t.isSolid(b.s + 0.25f, mid)
        }
        // Die obere Bahn endet hier und die Hauptbahn liegt tiefer: Kante mit leuchtender Oberseite
        if (!lower && solidAfter && t.mainOffsetAt(b.s + 0.25f) < t.mainOffsetAt(sMid) - 0.01f) {
            cap(b, uLb, uRb, 0f, -THICKNESS, capR, capG, capB)
            cap(b, uLb, uRb, -0.05f, 0f, pkR, pkG, pkB)
            flat(a, uLa, uRa, b, uLb, uRb, 0.015f, pkR, pkG, pkB)
        }
        // Vorder- und Hinterkante der Lücke: nur über die Breite der Lücke selbst (mit kleinem Rand),
        // sodass zusammen mit den Seitenstreifen genau ein Rechteck um die Lücke entsteht
        val kBefore = gapSpans(t, lower, a.s - 0.25f, sMid, uLa, uRa)
        if (kBefore > 0) {
            for (q in 0 until kBefore) gapEdgeA(a, b, spanLo[q], spanHi[q], capR, capG, capB, pkR, pkG, pkB)
        } else if (!solidBefore) {
            gapEdgeA(a, b, uLa, uRa, capR, capG, capB, pkR, pkG, pkB)
        }
        val kAfter = gapSpans(t, lower, b.s + 0.25f, sMid, uLb, uRb)
        if (kAfter > 0) {
            for (q in 0 until kAfter) gapEdgeB(a, b, spanLo[q], spanHi[q], capR, capG, capB, pkR, pkG, pkB)
        } else if (!solidAfter) {
            gapEdgeB(a, b, uLb, uRb, capR, capG, capB, pkR, pkG, pkB)
        }
    }
}

/** Bereiche von from..to, die an der Stelle s zu einer Lücke gehören, jeweils mit etwas Rand (für die Umrandung). */
internal fun TiltRunnerGame.gapSpans(t: Track, lower: Boolean, s: Float, sMid: Float, from: Float, to: Float): Int {
    var n = 0
    for (g in if (lower) t.lowGaps else t.gaps) {
        if (s < g.s0 || s > g.s1) continue
        if (sMid >= g.s0 && sMid <= g.s1) continue // innerhalb der Lücke gibt es nur die Seitenstreifen
        val u0 = max(from, g.u0 - GAP_EDGE_W)
        val u1 = min(to, g.u1 + GAP_EDGE_W)
        if (u1 - u0 > MIN_PIECE && n < spanLo.size) {
            spanLo[n] = u0
            spanHi[n] = u1
            n++
        }
    }
    return n
}

/** Kante vor der Lücke (Ende der Bahn am Sample a): rosa Streifen oben und rosa Kante an der Stirnfläche. */
internal fun TiltRunnerGame.gapEdgeA(
    a: Sample, b: Sample, u0: Float, u1: Float,
    cr: Float, cg: Float, cb: Float, pr: Float, pg: Float, pb: Float,
) {
    cap(a, u0, u1, 0f, -THICKNESS, cr, cg, cb)
    cap(a, u0, u1, -0.05f, 0f, pr, pg, pb)
    flat(a, u0, u1, b, u0, u1, 0.015f, pr, pg, pb)
}

/** Kante hinter der Lücke (Beginn der Bahn am Sample b). */
internal fun TiltRunnerGame.gapEdgeB(
    a: Sample, b: Sample, u0: Float, u1: Float,
    cr: Float, cg: Float, cb: Float, pr: Float, pg: Float, pb: Float,
) {
    cap(b, u0, u1, 0f, -THICKNESS, cr, cg, cb)
    cap(b, u0, u1, -0.05f, 0f, pr, pg, pb)
    flat(a, u0, u1, b, u0, u1, 0.015f, pr, pg, pb)
}

/** Ein Stück Röhre: dunkle Wand rundherum, dünne Neon-Längslinien und schmale Ringe. */
internal fun TiltRunnerGame.drawTubeSlab(a: Sample, b: Sample, sMid: Float, dist: Float) {
    val r = Track.TUNNEL_RADIUS
    val segs = TUBE_SEGMENTS
    ensureRoom(segs * 6 + 8 * 6 + segs * 6)
    // Wand
    for (k in 0 until segs) {
        val t0 = (2.0 * PI * k / segs).toFloat() - PI.toFloat()
        val t1 = (2.0 * PI * (k + 1) / segs).toFloat() - PI.toFloat()
        val floor = abs((t0 + t1) / 2f) < 0.7f
        val cr = if (floor) 0.13f else 0.07f
        val cg = if (floor) 0.13f else 0.05f
        val cb = if (floor) 0.23f else 0.17f
        tubeQuad(a, b, 0f, 1f, t0, t1, r, fogged(dist, cr, HOR_R), fogged(dist, cg, HOR_G), fogged(dist, cb, HOR_B))
    }
    // Längslinien (etwas nach innen versetzt, damit sie vor der Wand liegen)
    val lr = fogged(dist, 0.15f, HOR_R); val lg = fogged(dist, 0.85f, HOR_G); val lb = fogged(dist, 1f, HOR_B)
    for (k in 0 until 8) {
        val tc = (2.0 * PI * k / 8).toFloat() - PI.toFloat() + 0.2f
        tubeQuad(a, b, 0f, 1f, tc - 0.025f, tc + 0.025f, r - 0.03f, lr, lg, lb)
    }
    // Schmaler Ring, wenn eine Ringposition in diesem Stück liegt
    val ringS = floor(b.s / TUBE_RING_SPACING) * TUBE_RING_SPACING
    if (ringS >= a.s && ringS < b.s) {
        val f0 = (ringS - a.s) / (b.s - a.s)
        val f1 = min(1f, f0 + 0.25f / (b.s - a.s))
        val rr = fogged(dist, 1f, HOR_R); val rg = fogged(dist, 0.25f, HOR_G); val rb = fogged(dist, 0.75f, HOR_B)
        for (k in 0 until segs) {
            val t0 = (2.0 * PI * k / segs).toFloat() - PI.toFloat()
            val t1 = (2.0 * PI * (k + 1) / segs).toFloat() - PI.toFloat()
            tubeQuad(a, b, f0, f1, t0, t1, r - 0.03f, rr, rg, rb)
        }
    }
}

/** Viereck auf der Röhrenwand zwischen den Anteilen f0..f1 von a nach b und den Winkeln t0..t1. */
internal fun TiltRunnerGame.tubeQuad(a: Sample, b: Sample, f0: Float, f1: Float, t0: Float, t1: Float, r: Float, cr: Float, cg: Float, cb: Float) {
    val la0 = r * sin(t0); val ua0 = Track.TUNNEL_RADIUS - r * cos(t0)
    val la1 = r * sin(t1); val ua1 = Track.TUNNEL_RADIUS - r * cos(t1)
    fun lx(fr: Float, l: Float) = a.x + (b.x - a.x) * fr + (a.rightX + (b.rightX - a.rightX) * fr) * l
    fun lz(fr: Float, l: Float) = a.z + (b.z - a.z) * fr + (a.rightZ + (b.rightZ - a.rightZ) * fr) * l
    fun ly(fr: Float, up: Float) = a.y + (b.y - a.y) * fr + layerOff + up
    quad(
        lx(f0, la0), ly(f0, ua0), lz(f0, la0),
        lx(f0, la1), ly(f0, ua1), lz(f0, la1),
        lx(f1, la1), ly(f1, ua1), lz(f1, la1),
        lx(f1, la0), ly(f1, ua0), lz(f1, la0),
        cr, cg, cb,
    )
}

// ------------------------------------------------------------------ Zeichnen: Seitenbahnen

internal fun TiltRunnerGame.drawSideLanes() {
    val t = world.track
    val iFirst = max(t.indexOf(world.s - VIEW_BEHIND), t.firstIndex)
    val iEnd = t.indexOf(world.s + VIEW_AHEAD)
    for (lane in t.sideLanes) {
        var i = max(iFirst, t.indexOf(lane.s0))
        val to = min(iEnd, t.indexOf(lane.s1) + 1)
        while (i < to) {
            val dist = i * Track.DS - world.s
            val k = if (dist > NEAR_DETAIL && i % 2 == 0) 2 else 1
            drawSideSlab(t, lane, t.sampleAtIndex(i), t.sampleAtIndex(i + k), dist)
            i += k
        }
    }
}

internal fun TiltRunnerGame.drawSideSlab(t: Track, lane: com.example.tiltrunner.game.SideLane, a: Sample, b: Sample, dist: Float) {
    val sMid = (a.s + b.s) / 2f
    if (sMid < lane.s0 || sMid > lane.s1) return
    layerOff = t.sideOffsetAt(sMid)
    val uLa = t.sideMinAt(lane, a.s); val uRa = t.sideMaxAt(lane, a.s)
    val uLb = t.sideMinAt(lane, b.s); val uRb = t.sideMaxAt(lane, b.s)

    val band = floor(sMid / 3f).toInt() and 1
    val baseR = if (band == 0) 0.12f else 0.10f
    val baseG = if (band == 0) 0.10f else 0.08f
    val baseB = if (band == 0) 0.27f else 0.22f
    val topR = fogged(dist, baseR, HOR_R); val topG = fogged(dist, baseG, HOR_G); val topB = fogged(dist, baseB, HOR_B)
    val sideR = fogged(dist, baseR * 0.45f, HOR_R); val sideG = fogged(dist, baseG * 0.45f, HOR_G); val sideB = fogged(dist, baseB * 0.45f, HOR_B)
    val capR = fogged(dist, baseR * 0.7f, HOR_R); val capG = fogged(dist, baseG * 0.7f, HOR_G); val capB = fogged(dist, baseB * 0.7f, HOR_B)
    val rimR = fogged(dist, 0.62f, HOR_R); val rimG = fogged(dist, 0.42f, HOR_G); val rimB = fogged(dist, 1.0f, HOR_B)
    val pkR = fogged(dist, 1.0f, HOR_R); val pkG = fogged(dist, 0.22f, HOR_G); val pkB = fogged(dist, 0.72f, HOR_B)

    flat(a, uLa, uRa, b, uLb, uRb, 0f, topR, topG, topB)
    strip(a, uLa, b, uLb, 0f, -THICKNESS, sideR, sideG, sideB)
    strip(a, uRa, b, uRb, 0f, -THICKNESS, sideR, sideG, sideB)
    // Leuchtende Randleisten beidseitig
    strip(a, uLa + RIM_W, b, uLb + RIM_W, 0f, RIM_H, rimR * 0.45f, rimG * 0.45f, rimB * 0.45f)
    flat(a, uLa, uLa + RIM_W, b, uLb, uLb + RIM_W, RIM_H, rimR, rimG, rimB)
    strip(a, uLa, b, uLb, 0f, RIM_H, rimR * 0.7f, rimG * 0.7f, rimB * 0.7f)
    strip(a, uRa - RIM_W, b, uRb - RIM_W, 0f, RIM_H, rimR * 0.45f, rimG * 0.45f, rimB * 0.45f)
    flat(a, uRa - RIM_W, uRa, b, uRb - RIM_W, uRb, RIM_H, rimR, rimG, rimB)
    strip(a, uRa, b, uRb, 0f, RIM_H, rimR * 0.7f, rimG * 0.7f, rimB * 0.7f)
    // Anfang und Ende der Seitenbahn leuchten rosa wie alle Kanten zum Abgrund
    if (a.s < lane.s0 + 0.01f) gapEdgeA(a, b, uLa, uRa, capR, capG, capB, pkR, pkG, pkB)
    if (b.s > lane.s1 - 0.01f) gapEdgeB(a, b, uLb, uRb, capR, capG, capB, pkR, pkG, pkB)
}
