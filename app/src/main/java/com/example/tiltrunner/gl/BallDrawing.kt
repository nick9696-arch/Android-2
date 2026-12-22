package com.example.tiltrunner.gl

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.example.tiltrunner.game.Frame
import com.example.tiltrunner.game.ZoneKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// Kugel, Lichtwand, Schild und Magnet zeichnen.

// ------------------------------------------------------------------ Zeichnen: Kugel

internal fun TiltRunnerGame.drawShadow() {
    val support = world.supportBelow
    if (support.isNaN()) return
    if (world.track.zoneAt(world.s, ZoneKind.TUNNEL) != null) return
    world.track.frame(world.s, ballFrame)
    val bf = ballFrame
    val main = world.track.mainOffsetAt(world.s)
    trackPoint(bf, world.s, world.u, support - main + 0.03f, main)
    val cx = tpX
    val cz = tpZ
    val cy = tpY
    val radius = BALL_R * (1f - min(max(world.y - support, 0f), 2f) * 0.2f)
    val segs = 16
    ensureRoom(segs * 3)
    for (i in 0 until segs) {
        val a0 = (2.0 * PI * i / segs).toFloat()
        val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
        vert(cx, cy, cz, 0.0f, 0.02f, 0.05f)
        vert(cx + cos(a0) * radius, cy, cz + sin(a0) * radius, 0.0f, 0.02f, 0.05f)
        vert(cx + cos(a1) * radius, cy, cz + sin(a1) * radius, 0.0f, 0.02f, 0.05f)
    }
}

internal fun TiltRunnerGame.drawBall() {
    val bf = ballFrame
    world.track.frame(world.s, bf)
    val main = world.track.mainOffsetAt(world.s)
    trackPoint(bf, world.s, world.u, world.y - main + BALL_R, main)
    val cx = tpX
    val cz = tpZ
    val cy = tpY
    val r = BALL_R * (1f - 0.7f * world.deathProgress)
    ballX = cx; ballY = cy; ballZ = cz; ballR = r
    drawSphere(cx, cy, cz, r, bf, world.rollAngle, 0f, 0f, 0f, 0f, 0f, 0f, false, orb = true)
}

internal fun TiltRunnerGame.vertA(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, a: Float) {
    gfx.color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), a.coerceIn(0f, 1f))
    gfx.vertex(x, y, z)
    vertexCount++
}

internal fun TiltRunnerGame.resetHistory() {
    histHead = 0
    histCount = 0
}

internal fun TiltRunnerGame.pushHistory() {
    histS[histHead] = world.s
    histU[histHead] = world.u
    histY[histHead] = world.y
    histHead = (histHead + 1) % HISTORY
    if (histCount < HISTORY) histCount++
}

/**
 * Lichtwand wie im Film Tron: eine halbtransparente, senkrechte Wand entlang des Wegs, den die Kugel gefahren ist
 * (auch im Bogen bei Sprüngen), mit leuchtender Oberkante und Bodenlinie. Nach hinten wird sie niedriger,
 * blasser und verliert die Farbe (Neongelb zu kühlem Weiß-Lila).
 */
internal fun TiltRunnerGame.drawGlow() {
    if (histCount < 2) return
    Gdx.gl.glEnable(GL20.GL_BLEND)
    Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)
    Gdx.gl.glDepthMask(false)
    activeMatrix = camera.combined
    gfx.begin(activeMatrix, GL20.GL_TRIANGLES)
    vertexCount = 0

    val t = world.track
    val f = lookFrame
    val alive = 1f - world.deathProgress
    var havePrev = false
    var pX = 0f; var pY = 0f; var pZ = 0f; var pM = 0f; var pRx = 0f; var pRz = 0f; var pTilt = 0f
    for (k in 0 until histCount) {
        val idx = ((histHead - 1 - k) % HISTORY + HISTORY) % HISTORY
        val age = world.s - histS[idx]
        val trailLen = if (fastTrail()) TRAIL_LEN * 1.7f else TRAIL_LEN
        if (age > trailLen) break
        val m = (age / trailLen).coerceIn(0f, 1f)
        t.frame(histS[idx], f)
        val mainH = t.mainOffsetAt(histS[idx])
        trackPoint(f, histS[idx], histU[idx], histY[idx] - mainH + TRAIL_LIFT, mainH)
        val x = tpX
        val z = tpZ
        val y = tpY
        if (havePrev) {
            ensureRoom(30)
            val fa = (1f - pM).pow(1.6f) * alive
            val fb = (1f - m).pow(1.6f) * alive
            val hA = TRAIL_H * (1f - 0.35f * pM)
            val hB = TRAIL_H * (1f - 0.35f * m)
            val ar = trailR(pM); val ag = trailG(pM); val ab = trailB(pM)
            val br = trailR(m); val bg = trailG(m); val bb = trailB(m)
            // Wand: unten fast durchsichtig, nach oben heller
            vertA(pX, pY, pZ, ar, ag, ab, 0.08f * fa)
            vertA(pX, pY + hA, pZ, ar, ag, ab, 0.45f * fa)
            vertA(x, y + hB, z, br, bg, bb, 0.45f * fb)
            vertA(pX, pY, pZ, ar, ag, ab, 0.08f * fa)
            vertA(x, y + hB, z, br, bg, bb, 0.45f * fb)
            vertA(x, y, z, br, bg, bb, 0.08f * fb)
            // Weicher Lichtschein auf dem Boden zu beiden Seiten der Wand
            val tiltB = t.tiltSlopeAt(histS[idx], world.time)
            for (side in sides) {
                val wa = TRAIL_FLOOR_W * (1f - 0.6f * pM) * side
                val wb = TRAIL_FLOOR_W * (1f - 0.6f * m) * side
                vertA(pX, pY, pZ, ar, ag, ab, 0.35f * fa)
                vertA(pX + pRx * wa, pY - pTilt * wa, pZ + pRz * wa, ar, ag, ab, 0f)
                vertA(x + f.rightX * wb, y - tiltB * wb, z + f.rightZ * wb, br, bg, bb, 0f)
                vertA(pX, pY, pZ, ar, ag, ab, 0.35f * fa)
                vertA(x + f.rightX * wb, y - tiltB * wb, z + f.rightZ * wb, br, bg, bb, 0f)
                vertA(x, y, z, br, bg, bb, 0.35f * fb)
            }
            // Leuchtende Oberkante
            vertA(pX, pY + hA - TRAIL_EDGE, pZ, ar, ag, ab, 0.95f * fa)
            vertA(pX, pY + hA, pZ, 1f, 1f, 0.9f, 0.95f * fa)
            vertA(x, y + hB, z, 1f, 1f, 0.9f, 0.95f * fb)
            vertA(pX, pY + hA - TRAIL_EDGE, pZ, ar, ag, ab, 0.95f * fa)
            vertA(x, y + hB, z, 1f, 1f, 0.9f, 0.95f * fb)
            vertA(x, y + hB - TRAIL_EDGE, z, br, bg, bb, 0.95f * fb)
            // Bodenlinie
            vertA(pX, pY, pZ, ar, ag, ab, 0.6f * fa)
            vertA(pX, pY + TRAIL_EDGE, pZ, ar, ag, ab, 0.6f * fa)
            vertA(x, y + TRAIL_EDGE, z, br, bg, bb, 0.6f * fb)
            vertA(pX, pY, pZ, ar, ag, ab, 0.6f * fa)
            vertA(x, y + TRAIL_EDGE, z, br, bg, bb, 0.6f * fb)
            vertA(x, y, z, br, bg, bb, 0.6f * fb)
        }
        pX = x; pY = y; pZ = z; pM = m; pRx = f.rightX; pRz = f.rightZ
        pTilt = t.tiltSlopeAt(histS[idx], world.time)
        havePrev = true
    }

    if (world.hasShield) drawShield()
    if (world.magnetTime > 0f) drawMagnet()

    gfx.end()
    Gdx.gl.glDepthMask(true)
    Gdx.gl.glDisable(GL20.GL_BLEND)
}

/**
 * Schild: eine gewölbte Energiewand aus Sechsecken vor der Kugel, quer zur Fahrtrichtung.
 * Ein Punkt auf dem Schild liegt bei Winkel a (seitlich) und Höhe v um die Kugel herum.
 */
internal fun TiltRunnerGame.drawShield() {
    val f = ballFrame
    val r = SHIELD_RADIUS
    val cols = 10
    val rows = 4
    val spanA = 1.15f // halber Öffnungswinkel
    val v0 = -0.25f
    val v1 = 0.75f
    fun sx(a: Float, v: Float) = ballX + (f.dirX * cos(a) + f.rightX * sin(a)) * r * (1f - 0.12f * v * v)
    fun sz(a: Float, v: Float) = ballZ + (f.dirZ * cos(a) + f.rightZ * sin(a)) * r * (1f - 0.12f * v * v)
    fun sy(v: Float) = ballY + v
    val shimmer = 0.75f + 0.25f * sin(animTime * 5f)
    ensureRoom(cols * rows * 6 + cols * 12 + rows * cols * 6 + 12)
    // Fläche: zart, nach oben etwas heller
    for (i in 0 until cols) for (j in 0 until rows) {
        val a0 = -spanA + 2f * spanA * i / cols
        val a1 = -spanA + 2f * spanA * (i + 1) / cols
        val w0 = v0 + (v1 - v0) * j / rows
        val w1 = v0 + (v1 - v0) * (j + 1) / rows
        val edge = 1f - abs((a0 + a1) / 2f) / spanA
        val al = (0.13f + 0.14f * edge) * shimmer
        vertA(sx(a0, w0), sy(w0), sz(a0, w0), 0.25f, 0.8f, 1f, al)
        vertA(sx(a1, w0), sy(w0), sz(a1, w0), 0.25f, 0.8f, 1f, al)
        vertA(sx(a1, w1), sy(w1), sz(a1, w1), 0.25f, 0.8f, 1f, al)
        vertA(sx(a0, w0), sy(w0), sz(a0, w0), 0.25f, 0.8f, 1f, al)
        vertA(sx(a1, w1), sy(w1), sz(a1, w1), 0.25f, 0.8f, 1f, al)
        vertA(sx(a0, w1), sy(w1), sz(a0, w1), 0.25f, 0.8f, 1f, al)
    }
    // Wabenmuster: versetzte Zickzack-Linien
    val lw = 0.03f
    fun seg(a0: Float, w0: Float, a1: Float, w1: Float, al: Float) {
        vertA(sx(a0, w0), sy(w0) - lw, sz(a0, w0), 0.5f, 0.95f, 1f, al)
        vertA(sx(a1, w1), sy(w1) - lw, sz(a1, w1), 0.5f, 0.95f, 1f, al)
        vertA(sx(a1, w1), sy(w1) + lw, sz(a1, w1), 0.5f, 0.95f, 1f, al)
        vertA(sx(a0, w0), sy(w0) - lw, sz(a0, w0), 0.5f, 0.95f, 1f, al)
        vertA(sx(a1, w1), sy(w1) + lw, sz(a1, w1), 0.5f, 0.95f, 1f, al)
        vertA(sx(a0, w0), sy(w0) + lw, sz(a0, w0), 0.5f, 0.95f, 1f, al)
    }
    for (j in 0..rows) {
        val w = v0 + (v1 - v0) * j / rows
        for (i in 0 until cols) {
            val a0 = -spanA + 2f * spanA * i / cols
            val a1 = -spanA + 2f * spanA * (i + 1) / cols
            val zig = if ((i + j) % 2 == 0) 0.06f else -0.06f
            val bright = if (j == 0 || j == rows) 1f else 0.55f
            seg(a0, w - zig, a1, w + zig, bright * shimmer)
        }
    }
    // Leuchtende Seitenkanten
    for (side in sides) {
        val a = side * spanA
        for (j in 0 until rows) {
            val w0 = v0 + (v1 - v0) * j / rows
            val w1 = v0 + (v1 - v0) * (j + 1) / rows
            val da = 0.04f * side
            vertA(sx(a - da, w0), sy(w0), sz(a - da, w0), 0.5f, 0.95f, 1f, 0.85f * shimmer)
            vertA(sx(a, w0), sy(w0), sz(a, w0), 0.5f, 0.95f, 1f, 0.85f * shimmer)
            vertA(sx(a, w1), sy(w1), sz(a, w1), 0.5f, 0.95f, 1f, 0.85f * shimmer)
            vertA(sx(a - da, w0), sy(w0), sz(a - da, w0), 0.5f, 0.95f, 1f, 0.85f * shimmer)
            vertA(sx(a, w1), sy(w1), sz(a, w1), 0.5f, 0.95f, 1f, 0.85f * shimmer)
            vertA(sx(a - da, w1), sy(w1), sz(a - da, w1), 0.5f, 0.95f, 1f, 0.85f * shimmer)
        }
    }
}

/**
 * Magnet: ein schwebender Hufeisenmagnet über der Kugel, die offene Seite nach vorn. Von angezogenen
 * Coins laufen rot-weiße Kraftstrahlen zu den Polen.
 */
internal fun TiltRunnerGame.drawMagnet() {
    val f = ballFrame
    val cx = ballX + f.dirX * 0.15f
    val cz = ballZ + f.dirZ * 0.15f
    val bob = 0.05f * sin(animTime * 4f)
    val cy = ballY + ballR + 0.4f + bob
    val ro = 0.36f
    val ri = 0.2f
    val legs = 0.22f // gerade Schenkel nach vorn
    val thick = 0.14f
    val segs = 12
    val pulse = 0.5f + 0.5f * sin(animTime * 9f)
    ensureRoom(segs * 24 + 4 * 24 + 400)
    // Punkt in der Ebene des Magneten: a = nach vorn, b = nach rechts, h = Höhe
    fun mx(a: Float, b: Float) = cx + f.dirX * a + f.rightX * b
    fun mz(a: Float, b: Float) = cz + f.dirZ * a + f.rightZ * b
    fun band(a0: Float, b0: Float, a1: Float, b1: Float, a2: Float, b2: Float, a3: Float, b3: Float, r: Float, g: Float, bl: Float) {
        for (hh in floatArrayOf(cy, cy + thick)) {
            val al = if (hh == cy) 0.55f else 0.95f
            vertA(mx(a0, b0), hh, mz(a0, b0), r, g, bl, al); vertA(mx(a1, b1), hh, mz(a1, b1), r, g, bl, al); vertA(mx(a2, b2), hh, mz(a2, b2), r, g, bl, al)
            vertA(mx(a0, b0), hh, mz(a0, b0), r, g, bl, al); vertA(mx(a2, b2), hh, mz(a2, b2), r, g, bl, al); vertA(mx(a3, b3), hh, mz(a3, b3), r, g, bl, al)
        }
        // Außenkante senkrecht, damit der Magnet Volumen hat
        vertA(mx(a1, b1), cy, mz(a1, b1), r * 0.7f, g * 0.7f, bl * 0.7f, 0.7f); vertA(mx(a2, b2), cy, mz(a2, b2), r * 0.7f, g * 0.7f, bl * 0.7f, 0.7f); vertA(mx(a2, b2), cy + thick, mz(a2, b2), r * 0.7f, g * 0.7f, bl * 0.7f, 0.7f)
        vertA(mx(a1, b1), cy, mz(a1, b1), r * 0.7f, g * 0.7f, bl * 0.7f, 0.7f); vertA(mx(a2, b2), cy + thick, mz(a2, b2), r * 0.7f, g * 0.7f, bl * 0.7f, 0.7f); vertA(mx(a1, b1), cy + thick, mz(a1, b1), r * 0.7f, g * 0.7f, bl * 0.7f, 0.7f)
    }
    // Bogen hinten (rot)
    for (i in 0 until segs) {
        val t0 = (PI / 2 + PI * i / segs).toFloat()
        val t1 = (PI / 2 + PI * (i + 1) / segs).toFloat()
        band(cos(t0) * ri, sin(t0) * ri, cos(t0) * ro, sin(t0) * ro, cos(t1) * ro, sin(t1) * ro, cos(t1) * ri, sin(t1) * ri, 1f, 0.15f, 0.2f)
    }
    // Schenkel nach vorn: erst rot, dann weiße Pole
    for (side in sides) {
        val bIn = side * ri
        val bOut = side * ro
        band(0f, bIn, 0f, bOut, legs * 0.45f, bOut, legs * 0.45f, bIn, 1f, 0.15f, 0.2f)
        band(legs * 0.45f, bIn, legs * 0.45f, bOut, legs, bOut, legs, bIn, 0.95f, 0.95f, 1f)
    }
    // Kraftstrahlen von angezogenen Coins zum Magneten
    val t = world.track
    val bf = obsFrame
    var beams = 0
    for (c in t.coins) {
        if (!c.attracted || c.taken || beams >= 12) continue
        t.frame(c.s, bf)
        val off = when (c.layer) {
            0 -> t.mainOffsetAt(c.s)
            1 -> t.lowerOffsetAt(c.s)
            else -> t.sideOffsetAt(c.s)
        }
        val main = t.mainOffsetAt(c.s)
        trackPoint(bf, c.s, c.u, off - main + c.h, main)
        val side = if (c.u >= world.u) 1f else -1f
        beam(tpX, tpY, tpZ, mx(legs, side * (ri + ro) / 2f), cy + thick / 2f, mz(legs, side * (ri + ro) / 2f), 0.035f, 1f, 0.35f + 0.4f * pulse, 0.45f, 0.65f)
        beams++
    }
    // Feldlinien vor dem Magneten: pulsierende Bögen, die nach vorn laufen
    for (k in 0..2) {
        val ph = ((animTime * 1.6f + k / 3f) % 1f)
        val dist = legs + 0.2f + ph * 1.6f
        val wdt = (ri + ro) / 2f + ph * 0.9f
        val al = 0.5f * (1f - ph)
        val n = 8
        for (i in 0 until n) {
            val q0 = -1f + 2f * i / n
            val q1 = -1f + 2f * (i + 1) / n
            val a0 = dist + 0.35f * (1f - q0 * q0)
            val a1 = dist + 0.35f * (1f - q1 * q1)
            beam(mx(a0, q0 * wdt), cy + thick / 2f, mz(a0, q0 * wdt), mx(a1, q1 * wdt), cy + thick / 2f, mz(a1, q1 * wdt), 0.025f, 1f, 0.3f, 0.4f, al)
        }
    }
}

/** Leuchtender Strahl zwischen zwei Punkten, zur Kamera gedreht (additiv). */
internal fun TiltRunnerGame.beam(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, wdt: Float, r: Float, g: Float, b: Float, a: Float) {
    val dx = x1 - x0; val dy = y1 - y0; val dz = z1 - z0
    val vx = camera.direction.x; val vy = camera.direction.y; val vz = camera.direction.z
    var nx = dy * vz - dz * vy
    var ny = dz * vx - dx * vz
    var nz = dx * vy - dy * vx
    val l = sqrt(nx * nx + ny * ny + nz * nz)
    if (l < 1e-5f) return
    nx = nx / l * wdt; ny = ny / l * wdt; nz = nz / l * wdt
    ensureRoom(6)
    vertA(x0 - nx, y0 - ny, z0 - nz, r, g, b, a); vertA(x0 + nx, y0 + ny, z0 + nz, r, g, b, a); vertA(x1 + nx, y1 + ny, z1 + nz, r, g, b, a)
    vertA(x0 - nx, y0 - ny, z0 - nz, r, g, b, a); vertA(x1 + nx, y1 + ny, z1 + nz, r, g, b, a); vertA(x1 - nx, y1 - ny, z1 - nz, r, g, b, a)
}

// Farbe der Lichtwand: Neongelb an der Kugel (im Turbo Orange), nach hinten entsättigt (m = 0 an der Kugel, 1 am Ende)
internal fun TiltRunnerGame.trailR(m: Float) = 1.0f + (0.62f - 1.0f) * m
internal fun TiltRunnerGame.fastTrail() = world.turboTime > 0f || world.boostTime > 0f

internal fun TiltRunnerGame.trailG(m: Float) = (if (fastTrail()) 0.5f else 0.86f) + (0.64f - (if (fastTrail()) 0.5f else 0.86f)) * m
internal fun TiltRunnerGame.trailB(m: Float) = 0.12f + (0.86f - 0.12f) * m

/**
 * Glatte Kugel mit weichem Licht, Glanzpunkt und Randlicht. f gibt die Ausrichtung (Fahrtrichtung),
 * bei striped dreht sich ein Streifenmuster mit dem Rollwinkel.
 */
internal fun TiltRunnerGame.drawSphere(
    cx: Float, cy: Float, cz: Float, r: Float, f: Frame, roll: Float,
    r1: Float, g1: Float, b1: Float, r2: Float, g2: Float, b2: Float, striped: Boolean, orb: Boolean = false,
) {
    val cosR = cos(roll)
    val sinR = sin(roll)

    // Richtung zur Kamera und Halbvektor für den Glanzpunkt
    var vx = camera.position.x - cx
    var vy = camera.position.y - cy
    var vz = camera.position.z - cz
    val vl = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-4f)
    vx /= vl; vy /= vl; vz /= vl
    var hx = LIGHT_X + vx
    var hy = LIGHT_Y + vy
    var hz = LIGHT_Z + vz
    val hl = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(1e-4f)
    hx /= hl; hy /= hl; hz /= hl

    for (k in 0 until sphereVertCount) {
        val nx = sphereUnit[k * 3]
        val ny = sphereUnit[k * 3 + 1]
        val nz = sphereUnit[k * 3 + 2]
        // Weltnormale (x: rechts, y: oben, z: vorwärts der Kugel)
        val wx = f.rightX * nx + f.dirX * nz
        val wy = ny
        val wz = f.rightZ * nx + f.dirZ * nz

        var cr = r1; var cg = g1; var cb = b1
        if (striped) {
            // Muster dreht sich mit dem Rollwinkel, weiche Übergänge zwischen den Streifen
            val p0y = ny * cosR + nz * sinR
            val p0z = -ny * sinR + nz * cosR
            val ang = atan2(p0z, p0y)
            val mix = (sin(3f * ang) * 4f).coerceIn(-1f, 1f) * 0.5f + 0.5f
            cr = r1 + (r2 - r1) * mix; cg = g1 + (g2 - g1) * mix; cb = b1 + (b2 - b1) * mix
        }

        val diffuse = 0.3f + 0.7f * max(0f, wx * LIGHT_X + wy * LIGHT_Y + wz * LIGHT_Z)
        val ndv = max(0f, wx * vx + wy * vy + wz * vz)
        val spec = max(0f, wx * hx + wy * hy + wz * hz).pow(40f) * 0.8f
        val rim = (1f - ndv).pow(3f) * 0.35f

        if (orb) {
            // Dunkler Kern mit leuchtendem Neon-Raster: Längenlinien (cyan) rollen mit, Ringe (rosa) bleiben stehen
            val p0y = ny * cosR + nz * sinR
            val p0z = -ny * sinR + nz * cosR
            val lineA = abs(cos(atan2(p0z, p0y) * 3f)).pow(12f)
            val lineB = abs(cos(acos(nx.coerceIn(-1f, 1f)) * 4f)).pow(12f)
            val fres = (1f - ndv).pow(2.2f)
            val orR = 0.05f * diffuse + 0.10f * lineA + 1.00f * lineB + 0.15f * fres + spec
            val orG = 0.07f * diffuse + 0.95f * lineA + 0.25f * lineB + 0.75f * fres + spec
            val orB = 0.26f * diffuse + 1.00f * lineA + 0.75f * lineB + 1.00f * fres + spec
            sphereTmp[k * 6] = cx + wx * r
            sphereTmp[k * 6 + 1] = cy + wy * r
            sphereTmp[k * 6 + 2] = cz + wz * r
            sphereTmp[k * 6 + 3] = orR.coerceIn(0f, 1f)
            sphereTmp[k * 6 + 4] = orG.coerceIn(0f, 1f)
            sphereTmp[k * 6 + 5] = orB.coerceIn(0f, 1f)
            continue
        }

        sphereTmp[k * 6] = cx + wx * r
        sphereTmp[k * 6 + 1] = cy + wy * r
        sphereTmp[k * 6 + 2] = cz + wz * r
        sphereTmp[k * 6 + 3] = (cr * diffuse + spec + rim * 0.2f).coerceIn(0f, 1f)
        sphereTmp[k * 6 + 4] = (cg * diffuse + spec + rim * 0.8f).coerceIn(0f, 1f)
        sphereTmp[k * 6 + 5] = (cb * diffuse + spec + rim).coerceIn(0f, 1f)
    }

    ensureRoom(sphereIdx.size)
    for (idx in sphereIdx) {
        val o = idx * 6
        vert(sphereTmp[o], sphereTmp[o + 1], sphereTmp[o + 2], sphereTmp[o + 3], sphereTmp[o + 4], sphereTmp[o + 5])
    }
}
