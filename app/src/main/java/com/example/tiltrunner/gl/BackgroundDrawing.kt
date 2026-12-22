package com.example.tiltrunner.gl

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// Himmel und Neon-Gitter zeichnen.

/**
 * Himmel: Verlauf von dunkelblau oben zum violetten Horizont (passend zur Nebelfarbe der Bahn)
 * und eine gestreifte Retro-Sonne am Horizont.
 */
internal fun TiltRunnerGame.drawSky() {
    val w = Gdx.graphics.width.toFloat()
    val h = Gdx.graphics.height.toFloat()
    // Horizont im Bild aus der Kameraneigung (NDC, -1 unten bis 1 oben)
    val pitch = asin(camera.direction.y.coerceIn(-1f, 1f))
    val hy = (-tan(pitch) / tan(FOV * PI.toFloat() / 360f)).coerceIn(-0.8f, 1f)

    activeMatrix = identity
    gfx.begin(identity, GL20.GL_TRIANGLES)
    fun v(x: Float, y: Float, r: Float, g: Float, b: Float) {
        gfx.color(r, g, b, 1f)
        gfx.vertex(x, y, 0f)
    }
    if (hy < 1f) {
        v(-1f, 1f, SKY_TOP_R, SKY_TOP_G, SKY_TOP_B); v(1f, 1f, SKY_TOP_R, SKY_TOP_G, SKY_TOP_B); v(1f, hy, HOR_R, HOR_G, HOR_B)
        v(-1f, 1f, SKY_TOP_R, SKY_TOP_G, SKY_TOP_B); v(1f, hy, HOR_R, HOR_G, HOR_B); v(-1f, hy, HOR_R, HOR_G, HOR_B)
    }
    // Sterne: feste Plätze am Himmel, die beim Drehen der Kamera mitwandern und funkeln
    val yaw = atan2(camera.direction.z, camera.direction.x)
    val px = 2f / w
    for (i in 0 until STARS) {
        val hx = ((i * 7919 + 13) % 1000) / 1000f
        val hyR = ((i * 104729 + 7) % 1000) / 1000f
        val period = 1.6f
        val ang = ((hx * period - yaw * 0.5f) % period + period) % period
        val sx = ang / period * 2.4f - 1.2f
        val sy = hy + 0.04f + (1f - hy) * hyR
        if (sx < -1f || sx > 1f || sy > 1f) continue
        val tw = 0.55f + 0.45f * sin(animTime * (1.5f + (i % 5)) + i)
        val size = px * (if (i % 11 == 0) 2.2f else 1.3f)
        // Farbe des Himmels an dieser Stelle aufhellen
        val k = ((1f - sy) / (1f - hy)).coerceIn(0f, 1f)
        val br = SKY_TOP_R + (HOR_R - SKY_TOP_R) * k
        val bgc = SKY_TOP_G + (HOR_G - SKY_TOP_G) * k
        val bb = SKY_TOP_B + (HOR_B - SKY_TOP_B) * k
        val cr = br + (0.95f - br) * tw
        val cg = bgc + (0.92f - bgc) * tw
        val cb = bb + (1.0f - bb) * tw
        val sh = size * w / h
        v(sx - size, sy - sh, cr, cg, cb); v(sx + size, sy - sh, cr, cg, cb); v(sx + size, sy + sh, cr, cg, cb)
        v(sx - size, sy - sh, cr, cg, cb); v(sx + size, sy + sh, cr, cg, cb); v(sx - size, sy + sh, cr, cg, cb)
    }
    // Sonne: Halbkreis aus waagerechten Streifen, unten mit Lücken
    val rx = 0.5f
    val ry = rx * w / h
    val bands = 14
    for (k in 0 until bands) {
        if (k < 9 && k % 3 == 1) continue
        val t0 = k.toFloat() / bands
        val t1 = (k + 1f) / bands
        val y0 = hy + ry * t0
        val y1 = hy + ry * t1
        val hw0 = rx * sqrt(1f - t0 * t0)
        val hw1 = rx * sqrt(1f - t1 * t1)
        val cr = 1.0f
        val cg = 0.2f + 0.65f * t0
        val cb = 0.6f - 0.35f * t0
        v(-hw0, y0, cr, cg, cb); v(hw0, y0, cr, cg, cb); v(hw1, y1, cr, cg, cb)
        v(-hw0, y0, cr, cg, cb); v(hw1, y1, cr, cg, cb); v(-hw1, y1, cr, cg, cb)
    }
    if (hy > -1f) {
        v(-1f, hy, HOR_R, HOR_G, HOR_B); v(1f, hy, HOR_R, HOR_G, HOR_B); v(1f, -1f, HOR_R, HOR_G, HOR_B)
        v(-1f, hy, HOR_R, HOR_G, HOR_B); v(1f, -1f, HOR_R, HOR_G, HOR_B); v(-1f, -1f, HOR_R, HOR_G, HOR_B)
    }
    gfx.end()
}

// ------------------------------------------------------------------ Zeichnen: Neon-Gitter tief unter der Bahn

/** Synthwave-Gitter weit unter der Strecke: gibt Tiefe und Tempo, sichtbar neben der Bahn und durch Lücken. */
internal fun TiltRunnerGame.drawGrid() {
    val baseY = ballFrame.y + camLevel - GRID_DEPTH
    val cx = camera.position.x
    val cz = camera.position.z
    val hw = GRID_LINE_W
    val x0 = floor((cx - GRID_RANGE) / GRID_SPACING) * GRID_SPACING
    val z0 = floor((cz - GRID_RANGE) / GRID_SPACING) * GRID_SPACING
    val lines = (2f * GRID_RANGE / GRID_SPACING).toInt() + 1
    val seg = GRID_SEGMENT
    val segs = (2f * GRID_RANGE / seg).toInt()
    for (dirIdx in 0..1) {
        for (i in 0 until lines) {
            val c = (if (dirIdx == 0) x0 else z0) + i * GRID_SPACING
            for (j in 0 until segs) {
                val a0 = (if (dirIdx == 0) cz else cx) - GRID_RANGE + j * seg
                val a1 = a0 + seg
                // Helligkeit nach Entfernung zur Kamera (waagerecht), am Rand in die Horizontfarbe
                val ax: Float; val az: Float; val bx: Float; val bz: Float
                if (dirIdx == 0) { ax = c; az = a0; bx = c; bz = a1 } else { ax = a0; az = c; bx = a1; bz = c }
                val da = sqrt((ax - cx) * (ax - cx) + (az - cz) * (az - cz))
                val db = sqrt((bx - cx) * (bx - cx) + (bz - cz) * (bz - cz))
                if (da > GRID_RANGE && db > GRID_RANGE) continue
                val fa = ((da - 30f) / (GRID_RANGE - 30f)).coerceIn(0f, 1f)
                val fb = ((db - 30f) / (GRID_RANGE - 30f)).coerceIn(0f, 1f)
                val ra = 0.70f + (HOR_R - 0.70f) * fa; val ga = 0.16f + (HOR_G - 0.16f) * fa; val ba = 0.85f + (HOR_B - 0.85f) * fa
                val rb = 0.70f + (HOR_R - 0.70f) * fb; val gb = 0.16f + (HOR_G - 0.16f) * fb; val bb = 0.85f + (HOR_B - 0.85f) * fb
                ensureRoom(6)
                if (dirIdx == 0) {
                    vert(ax - hw, baseY, az, ra, ga, ba); vert(ax + hw, baseY, az, ra, ga, ba); vert(bx + hw, baseY, bz, rb, gb, bb)
                    vert(ax - hw, baseY, az, ra, ga, ba); vert(bx + hw, baseY, bz, rb, gb, bb); vert(bx - hw, baseY, bz, rb, gb, bb)
                } else {
                    vert(ax, baseY, az - hw, ra, ga, ba); vert(ax, baseY, az + hw, ra, ga, ba); vert(bx, baseY, bz + hw, rb, gb, bb)
                    vert(ax, baseY, az - hw, ra, ga, ba); vert(bx, baseY, bz + hw, rb, gb, bb); vert(bx, baseY, bz - hw, rb, gb, bb)
                }
            }
        }
    }
}
