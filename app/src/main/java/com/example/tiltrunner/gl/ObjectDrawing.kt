package com.example.tiltrunner.gl

import com.example.tiltrunner.game.Frame
import com.example.tiltrunner.game.GameWorld
import com.example.tiltrunner.game.Obstacle
import com.example.tiltrunner.game.ObstacleKind
import com.example.tiltrunner.game.PowerKind
import com.example.tiltrunner.game.Zone
import com.example.tiltrunner.game.ZoneKind
import com.example.tiltrunner.game.Track
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Schanze, Beschleunigungsstreifen, Boni, Hindernisse und Coins zeichnen.

// ------------------------------------------------------------------ Zeichnen: Schanze, Beschleunigungsstreifen

internal fun TiltRunnerGame.drawZones() {
    val t = world.track
    for (z in t.zones) {
        val dist = z.s0 - world.s
        if (z.s1 < world.s - VIEW_BEHIND || dist > VIEW_AHEAD) continue
        when (z.kind) {
            ZoneKind.RAMP -> drawRamp(z, max(dist, 0f))
            ZoneKind.BOOST -> drawBoost(z, max(dist, 0f))
            else -> Unit
        }
    }
}

internal fun TiltRunnerGame.drawRamp(z: Zone, dist: Float) {
    val t = world.track
    val fa = zoneFrameA
    val fb = zoneFrameB
    val level = t.mainOffsetAt(z.s0)
    val steps = 4
    for (i in 0 until steps) {
        val s0 = z.s0 + (z.s1 - z.s0) * i / steps
        val s1 = z.s0 + (z.s1 - z.s0) * (i + 1) / steps
        t.frame(s0, fa)
        t.frame(s1, fb)
        val h0 = Track.RAMP_HEIGHT * i / steps
        val h1 = Track.RAMP_HEIGHT * (i + 1) / steps
        val pink = i % 2 == 0
        val tr = fogged(dist, if (pink) 1f else 0.15f, HOR_R)
        val tg = fogged(dist, if (pink) 0.25f else 0.85f, HOR_G)
        val tb = fogged(dist, if (pink) 0.75f else 1f, HOR_B)
        val l0 = fa.uMin; val r0 = fa.uMax; val l1 = fb.uMin; val r1 = fb.uMax
        // geneigte Oberseite
        quad(
            fa.x + fa.rightX * l0, fa.y + level + h0 + 0.01f, fa.z + fa.rightZ * l0,
            fa.x + fa.rightX * r0, fa.y + level + h0 + 0.01f, fa.z + fa.rightZ * r0,
            fb.x + fb.rightX * r1, fb.y + level + h1 + 0.01f, fb.z + fb.rightZ * r1,
            fb.x + fb.rightX * l1, fb.y + level + h1 + 0.01f, fb.z + fb.rightZ * l1,
            tr, tg, tb,
        )
        // Seitenwände
        val sr = fogged(dist, 0.3f, HOR_R); val sg = fogged(dist, 0.1f, HOR_G); val sb = fogged(dist, 0.35f, HOR_B)
        for (side in sides) {
            val ua = if (side < 0) l0 else r0
            val ub = if (side < 0) l1 else r1
            quad(
                fa.x + fa.rightX * ua, fa.y + level, fa.z + fa.rightZ * ua,
                fa.x + fa.rightX * ua, fa.y + level + h0, fa.z + fa.rightZ * ua,
                fb.x + fb.rightX * ub, fb.y + level + h1, fb.z + fb.rightZ * ub,
                fb.x + fb.rightX * ub, fb.y + level, fb.z + fb.rightZ * ub,
                sr, sg, sb,
            )
        }
    }
    // Abschlusskante oben
    t.frame(z.s1, fb)
    val er = fogged(dist, 1f, HOR_R); val eg = fogged(dist, 0.9f, HOR_G); val eb = fogged(dist, 0.3f, HOR_B)
    quad(
        fb.x + fb.rightX * fb.uMin, fb.y + level, fb.z + fb.rightZ * fb.uMin,
        fb.x + fb.rightX * fb.uMin, fb.y + level + Track.RAMP_HEIGHT, fb.z + fb.rightZ * fb.uMin,
        fb.x + fb.rightX * fb.uMax, fb.y + level + Track.RAMP_HEIGHT, fb.z + fb.rightZ * fb.uMax,
        fb.x + fb.rightX * fb.uMax, fb.y + level, fb.z + fb.rightZ * fb.uMax,
        er * 0.5f, eg * 0.5f, eb * 0.5f,
    )
}

/** Beschleunigungsstreifen: drei pulsierende Pfeile auf der Bahn. */
internal fun TiltRunnerGame.drawBoost(z: Zone, dist: Float) {
    val t = world.track
    val f = zoneFrameA
    val level = t.mainOffsetAt(z.s0)
    objOff = level
    val used = z.triggered
    // Leuchtender Untergrund über die ganze Breite
    t.frame((z.s0 + z.s1) / 2f, f)
    val half = (z.s1 - z.s0) / 2f
    val lo = t.uMinAt(z.s0) + 0.1f
    val hi = t.uMaxAt(z.s0) - 0.1f
    val base = if (used) 0.25f else 0.45f
    quadO(
        f, lo, -half, 0.015f, lo, half, 0.015f, hi, half, 0.015f, hi, -half, 0.015f,
        fogged(dist, base, HOR_R), fogged(dist, base * 0.6f, HOR_G), fogged(dist, 0.05f, HOR_B),
    )
    // Drei große Pfeile ">" quer über die Bahn, die nacheinander aufleuchten
    val arm = min(-lo, hi) - 0.3f
    for (i in 0..2) {
        val sc = z.s0 + 0.8f + i * 1.5f
        t.frame(sc, f)
        val pulse = if (used) 0.5f else 0.55f + 0.45f * sin(animTime * 12f - i * 1.6f)
        val cr = fogged(dist, 1f * pulse, HOR_R); val cg = fogged(dist, 0.85f * pulse, HOR_G); val cb = fogged(dist, 0.15f * pulse, HOR_B)
        for (side in sides) {
            quadO(
                f, side * arm, -0.9f, 0.03f, side * arm, -0.35f, 0.03f, 0f, 0.65f, 0.03f, 0f, 0.1f, 0.03f,
                cr, cg, cb,
            )
        }
    }
    objOff = 0f
}

// ------------------------------------------------------------------ Zeichnen: Boni

internal fun TiltRunnerGame.powerColor(k: PowerKind, out: FloatArray) {
    when (k) {
        PowerKind.MAGNET -> { out[0] = 1f; out[1] = 0.25f; out[2] = 0.3f }
        PowerKind.SHIELD -> { out[0] = 0.25f; out[1] = 0.85f; out[2] = 1f }
        PowerKind.TURBO -> { out[0] = 1f; out[1] = 0.55f; out[2] = 0.1f }
        PowerKind.DOUBLE -> { out[0] = 0.45f; out[1] = 1f; out[2] = 0.35f }
        PowerKind.LIFE -> { out[0] = 1f; out[1] = 0.2f; out[2] = 0.4f }
    }
}

/** Boni: schwebende, sich drehende Kristalle in der Farbe des Bonus. */
internal fun TiltRunnerGame.drawPowerUps() {
    val t = world.track
    for (p in t.powerUps) {
        if (p.taken) continue
        val dist = p.s - world.s
        if (dist < -5f || dist > 110f) continue
        val f = obsFrame
        t.frame(p.s, f)
        val main = t.mainOffsetAt(p.s)
        trackPoint(f, p.s, p.u, GameWorld.POWER_HEIGHT + sin(animTime * 2.5f + p.s) * 0.08f, main)
        powerColor(p.kind, pc)
        val a = animTime * 2f + p.s
        val ca = cos(a); val sa = sin(a)
        // Achsen des Kristalls: gedreht um die Hochachse
        val ax = f.rightX * ca + f.dirX * sa; val az = f.rightZ * ca + f.dirZ * sa
        val bx = -f.rightX * sa + f.dirX * ca; val bz = -f.rightZ * sa + f.dirZ * ca
        if (p.kind == PowerKind.LIFE) {
            drawVoxelHeart(tpX, tpY + 0.1f, tpZ, ax, az, bx, bz, dist)
            continue
        }
        val r = 0.5f; val hgt = 0.7f
        ensureRoom(24)
        for (q in 0 until 4) {
            val (x0, z0) = when (q) { 0 -> Pair(ax, az); 1 -> Pair(bx, bz); 2 -> Pair(-ax, -az); else -> Pair(-bx, -bz) }
            val (x1, z1) = when (q) { 0 -> Pair(bx, bz); 1 -> Pair(-ax, -az); 2 -> Pair(-bx, -bz); else -> Pair(ax, az) }
            val shade = 0.65f + 0.35f * ((q + 1) % 2)
            val cr = fogged(dist, pc[0] * shade, HOR_R); val cg = fogged(dist, pc[1] * shade, HOR_G); val cb = fogged(dist, pc[2] * shade, HOR_B)
            for (vy in floatArrayOf(hgt, -hgt)) {
                vert(tpX, tpY + vy, tpZ, fogged(dist, 1f, HOR_R), fogged(dist, 1f, HOR_G), fogged(dist, 1f, HOR_B))
                vert(tpX + x0 * r, tpY, tpZ + z0 * r, cr, cg, cb)
                vert(tpX + x1 * r, tpY, tpZ + z1 * r, cr, cg, cb)
            }
        }
    }
}

/** Leben zum Einsammeln: ein Herz aus kleinen Würfeln (wie ein Pixel-Herz), das sich langsam dreht. */
internal fun TiltRunnerGame.drawVoxelHeart(cx: Float, cy: Float, cz: Float, ax: Float, az: Float, bx: Float, bz: Float, dist: Float) {
    val rows = intArrayOf(0b0110110, 0b1111111, 0b1111111, 0b0111110, 0b0011100, 0b0001000)
    val v = 0.14f // Kantenlänge eines Würfels
    val h = v / 2f
    val pulse = 1f + 0.08f * sin(animTime * 6f)
    for ((j, bits) in rows.withIndex()) for (i in 0 until 7) {
        if ((bits shr (6 - i)) and 1 == 0) continue
        val lx = (i - 3f) * v * pulse
        val ly = (2.5f - j) * v * pulse
        val px = cx + ax * lx
        val pz = cz + az * lx
        val py = cy + ly
        // Würfel: vorn/hinten hell, Seiten dunkler, oben ein Glanz an der oberen Reihe
        val bright = if (j == 0 || (j == 1 && (i == 1 || i == 4))) 1f else 0.85f
        for (face in 0 until 6) {
            val shade = when (face) { 0, 1 -> 1f; 2, 3 -> 0.6f; 4 -> 0.8f; else -> 0.45f } * bright
            val cr = fogged(dist, 1f * shade, HOR_R); val cg = fogged(dist, 0.22f * shade + (if (bright == 1f && face == 4) 0.3f else 0f), HOR_G); val cb = fogged(dist, 0.42f * shade, HOR_B)
            // Ecken des Würfels über die drei Achsen a (seitlich), b (Tiefe) und hoch
            fun c(sa: Float, sb: Float, sy: Float, k: Int): Float = when (k) {
                0 -> px + ax * sa * h + bx * sb * h
                1 -> py + sy * h
                else -> pz + az * sa * h + bz * sb * h
            }
            val q = when (face) {
                0 -> floatArrayOf(-1f, 1f, -1f, 1f, 1f, -1f, 1f, 1f, 1f, -1f, 1f, 1f) // b = +1
                1 -> floatArrayOf(-1f, -1f, -1f, -1f, -1f, 1f, 1f, -1f, 1f, 1f, -1f, -1f) // b = -1
                2 -> floatArrayOf(1f, -1f, -1f, 1f, 1f, -1f, 1f, 1f, 1f, 1f, -1f, 1f) // a = +1
                3 -> floatArrayOf(-1f, -1f, -1f, -1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f, -1f) // a = -1
                4 -> floatArrayOf(-1f, -1f, 1f, 1f, -1f, 1f, 1f, 1f, 1f, -1f, 1f, 1f) // oben
                else -> floatArrayOf(-1f, -1f, -1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f, -1f, -1f) // unten
            }
            quad(
                c(q[0], q[1], q[2], 0), c(q[0], q[1], q[2], 1), c(q[0], q[1], q[2], 2),
                c(q[3], q[4], q[5], 0), c(q[3], q[4], q[5], 1), c(q[3], q[4], q[5], 2),
                c(q[6], q[7], q[8], 0), c(q[6], q[7], q[8], 1), c(q[6], q[7], q[8], 2),
                c(q[9], q[10], q[11], 0), c(q[9], q[10], q[11], 1), c(q[9], q[10], q[11], 2),
                cr, cg, cb,
            )
        }
    }
}

// ------------------------------------------------------------------ Zeichnen: Hindernisse

// Punkt im Rahmen eines Streckenpunkts: u seitlich, d entlang der Strecke, y Höhe
internal fun TiltRunnerGame.ox(f: Frame, u: Float, d: Float) = f.x + f.rightX * u + f.dirX * d
internal fun TiltRunnerGame.oy(f: Frame, u: Float, y: Float) = f.y - f.bank * u + y + objOff
internal fun TiltRunnerGame.oz(f: Frame, u: Float, d: Float) = f.z + f.rightZ * u + f.dirZ * d

internal fun TiltRunnerGame.quadO(
    f: Frame,
    u1: Float, d1: Float, y1: Float,
    u2: Float, d2: Float, y2: Float,
    u3: Float, d3: Float, y3: Float,
    u4: Float, d4: Float, y4: Float,
    r: Float, g: Float, b: Float,
) = quad(
    ox(f, u1, d1), oy(f, u1, y1), oz(f, u1, d1),
    ox(f, u2, d2), oy(f, u2, y2), oz(f, u2, d2),
    ox(f, u3, d3), oy(f, u3, y3), oz(f, u3, d3),
    ox(f, u4, d4), oy(f, u4, y4), oz(f, u4, d4),
    r, g, b,
)

/** Quader im Rahmen f: u0..u1 seitlich, d0..d1 entlang, y0..y1 in der Höhe. */
internal fun TiltRunnerGame.boxO(
    f: Frame, u0: Float, u1: Float, d0: Float, d1: Float, y0: Float, y1: Float,
    tr: Float, tg: Float, tb: Float, sr: Float, sg: Float, sb: Float,
) {
    quadO(f, u0, d0, y1, u1, d0, y1, u1, d1, y1, u0, d1, y1, tr, tg, tb) // oben
    quadO(f, u0, d0, y0, u0, d0, y1, u1, d0, y1, u1, d0, y0, sr * 0.85f, sg * 0.85f, sb * 0.85f) // vorn
    quadO(f, u0, d1, y0, u0, d1, y1, u1, d1, y1, u1, d1, y0, sr * 0.7f, sg * 0.7f, sb * 0.7f) // hinten
    quadO(f, u0, d0, y0, u0, d0, y1, u0, d1, y1, u0, d1, y0, sr, sg, sb) // links
    quadO(f, u1, d0, y0, u1, d0, y1, u1, d1, y1, u1, d1, y0, sr, sg, sb) // rechts
}

internal fun TiltRunnerGame.drawObstacles() {
    val t = world.track
    for (o in t.obstacles) {
        val dist = o.s - world.s
        if (o.smashed || dist < -VIEW_BEHIND || dist > VIEW_AHEAD) continue
        t.frame(o.s, obsFrame)
        objOff = t.mainOffsetAt(o.s)
        when (o.kind) {
            ObstacleKind.BLOCK, ObstacleKind.SLIDER -> drawBlock(o, dist)
            ObstacleKind.BAR -> drawBar(o, dist)
            ObstacleKind.PENDULUM -> drawPendulum(o, dist)
        }
    }
    objOff = 0f
}

// ------------------------------------------------------------------ Zeichnen: Coins

internal fun TiltRunnerGame.drawCoins() {
    val t = world.track
    for (c in t.coins) {
        if (c.taken) continue
        val dist = c.s - world.s
        if (dist < -5f || dist > 100f) continue
        val f = obsFrame
        t.frame(c.s, f)
        val off = when (c.layer) {
            0 -> t.mainOffsetAt(c.s)
            1 -> t.lowerOffsetAt(c.s)
            else -> t.sideOffsetAt(c.s)
        }
        val main = t.mainOffsetAt(c.s)
        trackPoint(f, c.s, c.u, off - main + c.h + sin(animTime * 3f + c.s) * 0.05f, main)
        val cx = tpX
        val cz = tpZ
        val cy = tpY
        // Die Münze steht aufrecht und dreht sich langsam um die Hochachse
        val a = animTime * 2.4f + c.s * 0.6f
        val ax = f.rightX * cos(a) + f.dirX * sin(a)
        val az = f.rightZ * cos(a) + f.dirZ * sin(a)
        val nx = -f.rightX * sin(a) + f.dirX * cos(a)
        val nz = -f.rightZ * sin(a) + f.dirZ * cos(a)
        drawCoin(cx, cy, cz, ax, az, nx, nz, dist)
    }
}

internal fun TiltRunnerGame.fogR(dist: Float, c: Float) = fogged(dist, c, HOR_R)
internal fun TiltRunnerGame.fogG(dist: Float, c: Float) = fogged(dist, c, HOR_G)
internal fun TiltRunnerGame.fogB(dist: Float, c: Float) = fogged(dist, c, HOR_B)

/**
 * Dicke Münze mit Rand, erhabenem Innenfeld und Raute als Prägung. (ax, az) ist die Richtung der
 * Scheibenebene, (nx, nz) die Flächennormale.
 */
internal fun TiltRunnerGame.drawCoin(
    cx: Float, cy: Float, cz: Float, ax: Float, az: Float, nx: Float, nz: Float, dist: Float,
) {
    val segs = COIN_SEGMENTS
    val rad = COIN_R
    val half = COIN_THICKNESS / 2f
    ensureRoom(segs * 24 + 12) // pro Segment: Rand 6 + je Seite Ring 6 und Innenfeld 3, dazu die Raute

    fun px(ang: Float, r: Float, off: Float) = cx + ax * cos(ang) * r + nx * off
    fun py(ang: Float, r: Float) = cy + sin(ang) * r
    fun pz(ang: Float, r: Float, off: Float) = cz + az * cos(ang) * r + nz * off
    // Oben heller, unten dunkler: gibt der Münze Rundung
    fun shade(ang: Float) = 0.78f + 0.3f * sin(ang)

    for (i in 0 until segs) {
        val a0 = (2.0 * PI * i / segs).toFloat()
        val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
        val s0 = shade(a0)
        val s1 = shade(a1)

        // Rand (Mantelfläche)
        val rr0 = fogR(dist, 0.80f * s0); val rg0 = fogG(dist, 0.55f * s0); val rb0 = fogB(dist, 0.05f * s0)
        val rr1 = fogR(dist, 0.80f * s1); val rg1 = fogG(dist, 0.55f * s1); val rb1 = fogB(dist, 0.05f * s1)
        vert(px(a0, rad, -half), py(a0, rad), pz(a0, rad, -half), rr0, rg0, rb0)
        vert(px(a0, rad, half), py(a0, rad), pz(a0, rad, half), rr0, rg0, rb0)
        vert(px(a1, rad, half), py(a1, rad), pz(a1, rad, half), rr1, rg1, rb1)
        vert(px(a0, rad, -half), py(a0, rad), pz(a0, rad, -half), rr0, rg0, rb0)
        vert(px(a1, rad, half), py(a1, rad), pz(a1, rad, half), rr1, rg1, rb1)
        vert(px(a1, rad, -half), py(a1, rad), pz(a1, rad, -half), rr1, rg1, rb1)

        for (side in sides) {
            val o = half * side
            val oi = (half + 0.012f) * side
            // Außenring (dunkleres Gold)
            val or0 = fogR(dist, 0.92f * s0); val og0 = fogG(dist, 0.62f * s0); val ob0 = fogB(dist, 0.06f * s0)
            val or1 = fogR(dist, 0.92f * s1); val og1 = fogG(dist, 0.62f * s1); val ob1 = fogB(dist, 0.06f * s1)
            val inner = rad * 0.74f
            vert(px(a0, rad, o), py(a0, rad), pz(a0, rad, o), or0, og0, ob0)
            vert(px(a1, rad, o), py(a1, rad), pz(a1, rad, o), or1, og1, ob1)
            vert(px(a1, inner, o), py(a1, inner), pz(a1, inner, o), or1, og1, ob1)
            vert(px(a0, rad, o), py(a0, rad), pz(a0, rad, o), or0, og0, ob0)
            vert(px(a1, inner, o), py(a1, inner), pz(a1, inner, o), or1, og1, ob1)
            vert(px(a0, inner, o), py(a0, inner), pz(a0, inner, o), or0, og0, ob0)
            // Erhabenes, helles Innenfeld
            val ir0 = fogR(dist, 1.00f * s0 + 0.1f); val ig0 = fogG(dist, 0.88f * s0 + 0.08f); val ib0 = fogB(dist, 0.22f * s0)
            val ir1 = fogR(dist, 1.00f * s1 + 0.1f); val ig1 = fogG(dist, 0.88f * s1 + 0.08f); val ib1 = fogB(dist, 0.22f * s1)
            vert(px(a0, 0f, oi), cy, pz(a0, 0f, oi), fogR(dist, 1f), fogG(dist, 0.92f), fogB(dist, 0.3f))
            vert(px(a0, inner, oi), py(a0, inner), pz(a0, inner, oi), ir0, ig0, ib0)
            vert(px(a1, inner, oi), py(a1, inner), pz(a1, inner, oi), ir1, ig1, ib1)
        }
    }

    // Geprägte Raute in der Mitte beider Seiten
    val d = rad * 0.4f
    val er = fogR(dist, 0.78f); val eg = fogG(dist, 0.5f); val eb = fogB(dist, 0.04f)
    for (side in sides) {
        val oe = (half + 0.026f) * side
        val ex = cx + nx * oe
        val ez = cz + nz * oe
        val dx = ax * d * 0.7f
        val dz = az * d * 0.7f
        vert(ex, cy + d, ez, er, eg, eb); vert(ex - dx, cy, ez - dz, er, eg, eb); vert(ex + dx, cy, ez + dz, er, eg, eb)
        vert(ex, cy - d, ez, er, eg, eb); vert(ex - dx, cy, ez - dz, er, eg, eb); vert(ex + dx, cy, ez + dz, er, eg, eb)
    }
}

internal fun TiltRunnerGame.drawBlock(o: Obstacle, dist: Float) {
    val f = obsFrame
    val uNow = o.currentU(world.time)
    // Würfel in leuchtendem Rosa, passend zu Lückenrändern und Rondell
    val tr = fogged(dist, 1.0f, HOR_R); val tg = fogged(dist, 0.22f, HOR_G); val tb = fogged(dist, 0.72f, HOR_B)
    val sr = fogged(dist, 0.62f, HOR_R); val sg = fogged(dist, 0.10f, HOR_G); val sb = fogged(dist, 0.42f, HOR_B)
    boxO(f, uNow - o.halfW, uNow + o.halfW, -o.halfLen, o.halfLen, 0f, o.height, tr, tg, tb, sr, sg, sb)
    // Helle Kante oben (beim Schiebeblock ein Pfeilstreifen quer)
    if (o.kind == ObstacleKind.SLIDER) {
        boxO(f, uNow - o.halfW * 1.05f, uNow + o.halfW * 1.05f, -0.08f, 0.08f, o.height * 0.45f, o.height * 0.6f,
            fogged(dist, 1f, HOR_R), fogged(dist, 0.9f, HOR_G), fogged(dist, 0.95f, HOR_B), 1f, 0.9f, 0.95f)
    }
    boxO(f, uNow - o.halfW * 0.7f, uNow + o.halfW * 0.7f, -o.halfLen * 0.7f, o.halfLen * 0.7f, o.height, o.height + 0.03f,
        fogged(dist, 1f, HOR_R), fogged(dist, 0.62f, HOR_G), fogged(dist, 0.9f, HOR_B), tr, tg, tb)
}

internal fun TiltRunnerGame.drawBar(o: Obstacle, dist: Float) {
    val f = obsFrame
    val segments = 6
    val left = f.uMin
    val right = f.uMax
    val w = (right - left) / segments
    for (i in 0 until segments) {
        // Rosa Balken über die ganze Bahn, abwechselnd etwas heller
        val bright = i % 2 == 0
        val tr = fogged(dist, 1.0f, HOR_R)
        val tg = fogged(dist, if (bright) 0.22f else 0.14f, HOR_G)
        val tb = fogged(dist, if (bright) 0.72f else 0.55f, HOR_B)
        boxO(f, left + w * i, left + w * (i + 1), -o.halfLen, o.halfLen, 0f, o.height, tr, tg, tb, tr * 0.62f, tg * 0.5f, tb * 0.6f)
    }
    // Heller Streifen oben
    boxO(f, left, right, -o.halfLen * 0.5f, o.halfLen * 0.5f, o.height, o.height + 0.03f,
        fogged(dist, 1f, HOR_R), fogged(dist, 0.62f, HOR_G), fogged(dist, 0.9f, HOR_B), 1f, 0.3f, 0.7f)
}

internal fun TiltRunnerGame.drawPendulum(o: Obstacle, dist: Float) {
    val f = obsFrame
    val left = f.uMin - 0.25f
    val right = f.uMax + 0.25f
    val top = 3.7f
    val postR = fogged(dist, 0.22f, HOR_R); val postG = fogged(dist, 0.25f, HOR_G); val postB = fogged(dist, 0.34f, HOR_B)
    val neR = fogged(dist, 1.0f, HOR_R); val neG = fogged(dist, 0.25f, HOR_G); val neB = fogged(dist, 0.5f, HOR_B)
    // Gestell: zwei Pfosten und ein Balken, oben mit rosa Leuchtkante
    boxO(f, left - 0.1f, left + 0.1f, -0.1f, 0.1f, 0f, top, neR, neG, neB, postR, postG, postB)
    boxO(f, right - 0.1f, right + 0.1f, -0.1f, 0.1f, 0f, top, neR, neG, neB, postR, postG, postB)
    boxO(f, left - 0.1f, right + 0.1f, -0.08f, 0.08f, top - 0.2f, top, neR, neG, neB, postR, postG, postB)

    // Pendelstange vom Aufhängepunkt zur Kugel (zwei gekreuzte Flächen, damit sie von überall sichtbar ist)
    val pu = o.pendulumU(world.time)
    val py0 = top - 0.2f
    val py1 = Obstacle.PENDULUM_HEIGHT
    val rodR = fogged(dist, 0.75f, HOR_R); val rodG = fogged(dist, 0.8f, HOR_G); val rodB = fogged(dist, 0.9f, HOR_B)
    quadO(f, 0f, -0.04f, py0, 0f, 0.04f, py0, pu, 0.04f, py1, pu, -0.04f, py1, rodR, rodG, rodB)
    quadO(f, -0.04f, 0f, py0, 0.04f, 0f, py0, pu + 0.04f, 0f, py1, pu - 0.04f, 0f, py1, rodR, rodG, rodB)

    // Kugel
    val bx = ox(f, pu, 0f)
    val by = oy(f, pu, Obstacle.PENDULUM_HEIGHT)
    val bz = oz(f, pu, 0f)
    drawSphere(bx, by, bz, Obstacle.PENDULUM_RADIUS, f, 0f, 1f, 0.22f, 0.72f, 1f, 0.22f, 0.72f, false)
}
