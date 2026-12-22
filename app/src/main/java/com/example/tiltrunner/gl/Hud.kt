package com.example.tiltrunner.gl

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

// Anzeige im Arcade-Stil: Punkte, Pause, Countdown, Game Over.

// ------------------------------------------------------------------ Anzeige (HUD) im Arcade-Stil

internal fun TiltRunnerGame.q2(x0: Float, y0: Float, x1: Float, y1: Float, r: Float, g: Float, b: Float, a: Float) {
    ensureRoom(6)
    gfx.color(r, g, b, a); gfx.vertex(x0, y0, 0f)
    gfx.color(r, g, b, a); gfx.vertex(x1, y0, 0f)
    gfx.color(r, g, b, a); gfx.vertex(x1, y1, 0f)
    gfx.color(r, g, b, a); gfx.vertex(x0, y0, 0f)
    gfx.color(r, g, b, a); gfx.vertex(x1, y1, 0f)
    gfx.color(r, g, b, a); gfx.vertex(x0, y1, 0f)
    vertexCount += 6
}

internal fun TiltRunnerGame.textWidth(t: String, px: Float) = if (t.isEmpty()) 0f else t.length * 6f * px - px

/** Pixeltext, (x, y) ist links unten. */
internal fun TiltRunnerGame.drawText(t: String, x: Float, y: Float, px: Float, r: Float, g: Float, b: Float, a: Float = 1f) {
    var cx = x
    for (ch in t) {
        val rows = PixelFont.rows(ch)
        for (row in 0 until PixelFont.HEIGHT) {
            val bits = rows[row]
            for (col in 0 until PixelFont.WIDTH) {
                if ((bits shr (PixelFont.WIDTH - 1 - col)) and 1 == 1) {
                    q2(cx + col * px, y + (PixelFont.HEIGHT - 1 - row) * px, cx + (col + 1) * px,
                        y + (PixelFont.HEIGHT - row) * px, r, g, b, a)
                }
            }
        }
        cx += 6f * px
    }
}

/** Text mit dunklem Schatten, links ausgerichtet. */
internal fun TiltRunnerGame.textL(t: String, x: Float, y: Float, px: Float, r: Float, g: Float, b: Float) {
    drawText(t, x + px * 0.7f, y - px * 0.7f, px, 0f, 0f, 0f, 0.75f)
    drawText(t, x, y, px, r, g, b)
}

internal fun TiltRunnerGame.textC(t: String, cx: Float, y: Float, px: Float, r: Float, g: Float, b: Float) =
    textL(t, cx - textWidth(t, px) / 2f, y, px, r, g, b)

internal fun TiltRunnerGame.textR(t: String, rx: Float, y: Float, px: Float, r: Float, g: Float, b: Float) =
    textL(t, rx - textWidth(t, px), y, px, r, g, b)

internal fun TiltRunnerGame.coinIcon(cx: Float, cy: Float, radius: Float) {
    val segs = 16
    for (i in 0 until segs) {
        val a0 = (2.0 * PI * i / segs).toFloat()
        val a1 = (2.0 * PI * (i + 1) / segs).toFloat()
        for (pass in 0..1) {
            val rr = if (pass == 0) radius else radius * 0.6f
            val cr = if (pass == 0) 1f else 1f
            val cg = if (pass == 0) 0.78f else 0.93f
            val cb = if (pass == 0) 0.1f else 0.45f
            ensureRoom(3)
            gfx.color(cr, cg, cb, 1f); gfx.vertex(cx, cy, 0f)
            gfx.color(cr, cg, cb, 1f); gfx.vertex(cx + cos(a0) * rr, cy + sin(a0) * rr, 0f)
            gfx.color(cr, cg, cb, 1f); gfx.vertex(cx + cos(a1) * rr, cy + sin(a1) * rr, 0f)
            vertexCount += 3
        }
    }
}

/** Pixel-Herz für den Lebenszähler. */
internal fun TiltRunnerGame.heartIcon(cx: Float, cy: Float, p: Float, r: Float, g: Float, b: Float) {
    val rows = intArrayOf(0b0110110, 0b1111111, 0b1111111, 0b0111110, 0b0011100, 0b0001000)
    for ((j, bits) in rows.withIndex()) for (i in 0 until 7) {
        if ((bits shr (6 - i)) and 1 == 1) {
            val x = cx - 3.5f * p + i * p
            val y = cy + 2.5f * p - j * p
            q2(x, y, x + p, y + p, r, g, b, 1f)
        }
    }
}

/** Lebenszähler oben rechts: Herz und Anzahl, darunter klein die Coins bis zum nächsten Leben. */
internal fun TiltRunnerGame.drawLives(right: Float, y: Float, px: Float, blink: Boolean) {
    val n = settings.lives
    val flash = lifeFlash > 0f && blink
    val label = "X $n"
    val size = px * 1.3f
    val cr = if (flash) 1f else 1f
    val cg = if (flash) 1f else 0.3f
    val cb = if (flash) 1f else 0.45f
    textR(label, right, y, size, cr, cg, cb)
    heartIcon(right - textWidth(label, size) - px * 6f, y + 3.5f * px, px * 0.95f, 1f, 0.3f, 0.45f)
    textR((world.coinCount % COINS_PER_LIFE).toString() + "/" + COINS_PER_LIFE, right, y - 9f * px, px * 0.7f, 0.8f, 0.55f, 0.65f)
}

internal fun TiltRunnerGame.digits(n: Int, count: Int) = n.coerceAtLeast(0).toString().padStart(count, '0')

internal fun TiltRunnerGame.drawHud() {
    val w = Gdx.graphics.width.toFloat()
    val h = Gdx.graphics.height.toFloat()
    val px = w / 150f
    hudMatrix.setToOrtho2D(0f, 0f, w, h)
    activeMatrix = hudMatrix
    Gdx.gl.glEnable(GL20.GL_BLEND)
    Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
    gfx.begin(hudMatrix, GL20.GL_TRIANGLES)
    vertexCount = 0

    val blink = ((animTime * 2f).toInt() and 1) == 0
    val margin = w * 0.05f
    val top = h - h * 0.035f

    if (phase == Phase.PLAYING) {
        // Oben links: Punktestand, oben rechts: Rekord
        textL("SCORE", margin, top - 7f * px, px * 0.9f, 0.2f, 0.9f, 1f)
        textL(digits(world.score, 6), margin, top - 7f * px - 11f * px, px * 1.6f, 1f, 0.9f, 0.2f)
        textR("HI", w - margin, top - 7f * px, px * 0.9f, 1f, 0.3f, 0.6f)
        textR(digits(max(highScore, world.score), 6), w - margin, top - 7f * px - 11f * px, px * 1.6f, 1f, 0.45f, 0.7f)
        // Coins
        coinIcon(margin + px * 3f, top - 7f * px - 26f * px, px * 3f)
        textL("X " + world.coinCount, margin + px * 9f, top - 7f * px - 29.5f * px, px * 1.3f, 1f, 0.85f, 0.2f)
        // Leben rechts unter dem Rekord, darunter der Fortschritt zum nächsten Leben
        drawLives(w - margin, top - 7f * px - 29.5f * px, px, blink)
        // Aktive Boni unter dem Coin-Zähler
        var row = 0
        fun powerLine(label: String, time: Float, r: Float, g: Float, b: Float) {
            val text = if (time > 0f) label + " " + kotlin.math.ceil(time).toInt() else label
            textL(text, margin, top - 7f * px - 44f * px - row * 11f * px, px * 1.05f, r, g, b)
            row++
        }
        if (world.turboTime > 0f) powerLine("TURBO", world.turboTime, 1f, 0.55f, 0.1f)
        if (world.magnetTime > 0f) powerLine("MAGNET", world.magnetTime, 1f, 0.3f, 0.35f)
        if (world.doubleTime > 0f) powerLine("COINS X2", world.doubleTime, 0.45f, 1f, 0.35f)
        if (world.hasShield) powerLine("SCHILD", 0f, 0.25f, 0.85f, 1f)
        if (world.boostTime > 0f) powerLine("BOOST", world.boostTime, 1f, 0.8f, 0.15f)
        if (world.invulnTime > 0f && world.revives > 0 && world.turboTime <= 0f) powerLine("GESCHUETZT", world.invulnTime, 0.9f, 0.9f, 1f)
        if (lifeFlash > 0f && blink) textC("+1 LEBEN", w / 2f, h * 0.66f, px * 2f, 1f, 0.3f, 0.45f)
        // Pause-Knopf oben in der Mitte: zwei Balken in einem Rahmen
        val pbY = h - h * 0.065f
        q2(w / 2f - 7f * px, pbY - 7f * px, w / 2f + 7f * px, pbY + 7f * px, 0.1f, 0.12f, 0.25f, 0.55f)
        q2(w / 2f - 3.5f * px, pbY - 4.5f * px, w / 2f - 1f * px, pbY + 4.5f * px, 0.2f, 0.9f, 1f, 1f)
        q2(w / 2f + 1f * px, pbY - 4.5f * px, w / 2f + 3.5f * px, pbY + 4.5f * px, 0.2f, 0.9f, 1f, 1f)
        // Tempo unten rechts
        textR("${(world.speed * 3.6f).toInt()} KM/H", w - margin, h * 0.03f, px * 0.9f, 0.7f, 0.8f, 0.9f)
    } else {
        // Abdunkeln, dann Titel und Texte wie auf einem Spielautomaten
        q2(0f, 0f, w, h, 0f, 0f, 0.04f, 0.62f)
        val palette = arrayOf(
            floatArrayOf(1f, 0.9f, 0.2f), floatArrayOf(0.2f, 0.9f, 1f),
            floatArrayOf(1f, 0.3f, 0.7f), floatArrayOf(0.5f, 1f, 0.4f),
        )
        fun cycled(t: String, y: Float, size: Float) {
            var x = w / 2f - textWidth(t, size) / 2f
            val shift = (animTime * 5f).toInt()
            for ((i, ch) in t.withIndex()) {
                val c = palette[(i + shift) % palette.size]
                textL(ch.toString(), x, y, size, c[0], c[1], c[2])
                x += 6f * size
            }
        }
        when (phase) {
            Phase.READY -> {
                cycled("TILT", h * 0.72f, px * 4.2f)
                cycled("RUNNER", h * 0.72f - 38f * px, px * 4.2f)
                textC("REKORD " + digits(highScore, 6), w / 2f, h * 0.50f, px * 1.2f, 1f, 0.45f, 0.7f)
                textC("LEBEN " + settings.lives, w / 2f, h * 0.455f, px * 0.95f, 1f, 0.45f, 0.6f)
                if (blink) textC("TIPPEN ZUM START", w / 2f, h * 0.40f, px * 1.2f, 1f, 0.9f, 0.2f)
                textC("HALTE DAS HANDY SO,", w / 2f, h * 0.30f, px * 0.9f, 0.7f, 0.8f, 0.9f)
                textC("WIE DU SPIELEN WILLST", w / 2f, h * 0.30f - 11f * px, px * 0.9f, 0.7f, 0.8f, 0.9f)
            }
            Phase.RESUME -> {
                val show = if (resumeAfterCrash) RESUME_CRASH_SHOW else 0f
                val left = (show + RESUME_SECONDS - RESUME_CRASH_SHOW - phaseTime).coerceAtLeast(0f)
                if (resumeAfterCrash) {
                    heartIcon(w / 2f - 14f * px, h * 0.80f + 4f * px, px * 1.4f, 1f, 0.3f, 0.45f)
                    textL("-1", w / 2f - 6f * px, h * 0.80f, px * 1.8f, 1f, 0.3f, 0.45f)
                    textC("NOCH " + settings.lives + " LEBEN", w / 2f, h * 0.75f, px * 1.0f, 1f, 0.6f, 0.75f)
                } else {
                    textC("WEITER GEHTS", w / 2f, h * 0.75f, px * 1.4f, 0.2f, 0.9f, 1f)
                }
                if (phaseTime >= show) {
                    textC((floor(left).toInt() + 1).toString(), w / 2f, h * 0.45f, px * 9f, 1f, 0.9f, 0.2f)
                }
            }
            Phase.PAUSED -> {
                textC("PAUSE", w / 2f, h * 0.66f, px * 3.4f, 0.2f, 0.9f, 1f)
                textC("SCORE " + digits(world.score, 6), w / 2f, h * 0.56f, px * 1.3f, 1f, 0.9f, 0.2f)
                if (blink) textC("TIPPEN ZUM WEITERSPIELEN", w / 2f, h * 0.42f, px * 0.95f, 1f, 1f, 1f)
                textC("HANDY WIEDER IN SPIELHALTUNG", w / 2f, h * 0.36f, px * 0.8f, 0.7f, 0.8f, 0.9f)
                q2(w * 0.25f, h * 0.07f, w * 0.75f, h * 0.07f + 16f * px, 0.35f, 0.1f, 0.25f, 0.9f)
                textC("BEENDEN", w / 2f, h * 0.07f + 4.5f * px, px * 1.2f, 1f, 0.45f, 0.7f)
            }
            Phase.COUNTDOWN -> {
                val left = (COUNTDOWN_SECONDS - phaseTime).coerceAtLeast(0f)
                textC((floor(left).toInt() + 1).toString(), w / 2f, h * 0.55f, px * 9f, 1f, 0.9f, 0.2f)
                textC("HALTUNG EINNEHMEN", w / 2f, h * 0.40f, px * 1.1f, 0.2f, 0.9f, 1f)
                textC("GEGEN RECHTSDRALL", w / 2f, h * 0.40f - 11f * px, px * 1.1f, 0.2f, 0.9f, 1f)
            }
            else -> {
                textC("GAME OVER", w / 2f, h * 0.72f, px * 3.4f, 1f, 0.25f, 0.3f)
                if (world.crashed) textC("AUFPRALL!", w / 2f, h * 0.64f, px * 1.4f, 1f, 0.55f, 0.1f)
                textC("SCORE " + digits(world.score, 6), w / 2f, h * 0.54f, px * 1.5f, 1f, 0.9f, 0.2f)
                textC("COINS " + world.coinCount + "   " + world.s.toInt() + " M", w / 2f, h * 0.47f, px * 1.1f, 0.2f, 0.9f, 1f)
                if (newRecord) {
                    if (blink) textC("NEUER REKORD!", w / 2f, h * 0.39f, px * 1.6f, 1f, 0.45f, 0.7f)
                } else {
                    textC("REKORD " + digits(highScore, 6), w / 2f, h * 0.39f, px * 1.1f, 1f, 0.45f, 0.7f)
                }
                textC("LEBEN " + settings.lives, w / 2f, h * 0.33f, px * 0.8f, 1f, 0.45f, 0.6f)
                if (blink) textC("TIPPEN FUER NEUEN VERSUCH", w / 2f, h * 0.28f, px * 0.8f, 0.7f, 0.8f, 0.9f)
            }
        }
    }

    // Scanlines wie bei einem Röhrenmonitor
    var yy = 0f
    while (yy < h) {
        q2(0f, yy, w, yy + 1.6f, 0f, 0f, 0f, 0.16f)
        yy += 4f
    }

    gfx.end()
    Gdx.gl.glDisable(GL20.GL_BLEND)
}
