package com.example.tiltrunner.gl

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ImmediateModeRenderer20
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.Align
import com.example.tiltrunner.data.Settings
import com.example.tiltrunner.game.Frame
import com.example.tiltrunner.game.GameInput
import com.example.tiltrunner.game.GameWorld
import com.example.tiltrunner.game.Obstacle
import com.example.tiltrunner.game.ObstacleKind
import com.example.tiltrunner.game.Sample
import com.example.tiltrunner.game.Track
import com.example.tiltrunner.sensor.MotionInput
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private enum class Phase { READY, COUNTDOWN, PLAYING, GAME_OVER }

/**
 * Das eigentliche Spiel: 3D-Darstellung der Murmelbahn mit libGDX (ohne Modelle und Texturen,
 * alles wird aus farbigen Dreiecken zusammengesetzt) plus Bedienung per Neigung und Ruck.
 */
class TiltRunnerGame(
    private val motion: MotionInput,
    private val settings: Settings,
) : ApplicationAdapter() {

    private lateinit var camera: PerspectiveCamera
    private lateinit var gfx: ImmediateModeRenderer20
    private lateinit var batch: SpriteBatch
    private lateinit var font: BitmapFont

    private var world = GameWorld()
    private var phase = Phase.READY
    private var phaseTime = 0f
    private var highScore = 0
    private var newRecord = false
    private var rondellBlend = 0f
    private var camLevel = 0f
    private var lowerPass = false

    private var vertexCount = 0
    private val ballFrame = Frame()
    private val lookFrame = Frame()
    private val obsFrame = Frame()
    private val identity = Matrix4()

    // Zwischenspeicher für die Streckenzeichnung (vermeidet Speicherallokation pro Frame)
    private val lo = FloatArray(8)
    private val hi = FloatArray(8)
    private val keepLo = FloatArray(8)
    private val keepHi = FloatArray(8)

    // Einheitskugel als Gitter mit gemeinsamen Eckpunkten (glatte Oberfläche)
    private val sphereVertCount = (SPHERE_STACKS + 1) * (SPHERE_SLICES + 1)
    private val sphereUnit = FloatArray(sphereVertCount * 3)
    private val sphereIdx = IntArray(SPHERE_STACKS * SPHERE_SLICES * 6)
    private val sphereTmp = FloatArray(sphereVertCount * 6)

    init {
        for (i in 0..SPHERE_STACKS) {
            for (j in 0..SPHERE_SLICES) {
                val theta = (PI * i / SPHERE_STACKS).toFloat()
                val phi = (2.0 * PI * j / SPHERE_SLICES).toFloat()
                val k = (i * (SPHERE_SLICES + 1) + j) * 3
                sphereUnit[k] = sin(theta) * cos(phi)
                sphereUnit[k + 1] = cos(theta)
                sphereUnit[k + 2] = sin(theta) * sin(phi)
            }
        }
        var n = 0
        for (i in 0 until SPHERE_STACKS) {
            for (j in 0 until SPHERE_SLICES) {
                val a = i * (SPHERE_SLICES + 1) + j
                val b = (i + 1) * (SPHERE_SLICES + 1) + j
                sphereIdx[n++] = a; sphereIdx[n++] = b; sphereIdx[n++] = b + 1
                sphereIdx[n++] = a; sphereIdx[n++] = b + 1; sphereIdx[n++] = a + 1
            }
        }
    }

    override fun create() {
        camera = PerspectiveCamera(FOV, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat())
        camera.near = 0.3f
        camera.far = 200f
        gfx = ImmediateModeRenderer20(MAX_VERTICES, false, true, 0)
        batch = SpriteBatch()
        font = BitmapFont()
        highScore = settings.highScore
        resize(Gdx.graphics.width, Gdx.graphics.height)
    }

    override fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
        font.data.setScale(height / 520f)
    }

    override fun pause() {
        // Beim Wegwechseln nicht weiterlaufen lassen
        if (phase == Phase.PLAYING || phase == Phase.COUNTDOWN) {
            world = GameWorld()
            camLevel = 0f
            phase = Phase.READY
        }
    }

    override fun render() {
        val dt = Gdx.graphics.deltaTime
        update(dt)

        Gdx.gl.glClearColor(HOR_R, HOR_G, HOR_B, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        drawSky()
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)

        updateCamera(dt)
        gfx.begin(camera.combined, GL20.GL_TRIANGLES)
        vertexCount = 0
        drawTrack()
        drawObstacles()
        drawShadow()
        drawBall()
        gfx.end()

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        drawHud()
    }

    // ------------------------------------------------------------------ Ablauf

    private fun update(dt: Float) {
        phaseTime += dt
        val touched = Gdx.input.justTouched()
        when (phase) {
            Phase.READY -> if (touched) setPhase(Phase.COUNTDOWN)
            Phase.COUNTDOWN -> if (phaseTime >= COUNTDOWN_SECONDS) {
                // Erst jetzt kalibrieren: Die Haltung am Ende des Countdowns gilt als "geradeaus"
                world = GameWorld()
                camLevel = 0f
                motion.calibrate()
                newRecord = false
                setPhase(Phase.PLAYING)
            }
            Phase.PLAYING -> {
                // Ohne Beschleunigungssensor (z. B. Emulator) springt ein Tipp auf den Bildschirm
                val tapJump = touched && !motion.hasSensors
                world.update(dt, GameInput(motion.steer(), motion.throttle(), motion.consumeJump() || tapJump))
                if (world.gameOver) {
                    if (world.score > highScore) {
                        highScore = world.score
                        newRecord = true
                        settings.saveHighScore(world.score)
                    }
                    setPhase(Phase.GAME_OVER)
                }
            }
            Phase.GAME_OVER -> if (touched && phaseTime > 0.8f) setPhase(Phase.COUNTDOWN)
        }
    }

    private fun setPhase(p: Phase) {
        phase = p
        phaseTime = 0f
    }

    // ------------------------------------------------------------------ Kamera

    private fun updateCamera(dt: Float) {
        val t = world.track
        val u = world.u

        // Im Rondell (und kurz davor) näher ran, höher und direkt auf die Kugel schauen
        val rondellAhead = world.inRondell || t.sampleAtIndex(t.indexOf(world.s + 14f)).banked
        rondellBlend += ((if (rondellAhead) 1f else 0f) - rondellBlend) * min(1f, dt * 2.5f)
        val b = rondellBlend
        val back = CAM_BACK + (RONDELL_CAM_BACK - CAM_BACK) * b
        val ahead = CAM_AHEAD + (RONDELL_CAM_AHEAD - CAM_AHEAD) * b
        val height = CAM_HEIGHT + (RONDELL_CAM_HEIGHT - CAM_HEIGHT) * b

        t.frame(world.s, ballFrame)
        t.frame(world.s + HEADING_LOOKAHEAD, lookFrame)

        // Blickrichtung: Mischung aus der Richtung an der Kugel und etwas weiter vorn. Die Kamera sitzt
        // genau hinter der Kugel auf dieser Linie und schaut entlang, deshalb bleibt die Bahn auch in
        // Kurven in der Bildmitte und die Kugel im Bild.
        var dx = ballFrame.dirX + lookFrame.dirX
        var dz = ballFrame.dirZ + lookFrame.dirZ
        val n = sqrt(dx * dx + dz * dz)
        if (n > 1e-3f) { dx /= n; dz /= n } else { dx = ballFrame.dirX; dz = ballFrame.dirZ }

        // Ebene (obere/untere Bahn) weich nachführen. Beim freien Fall folgt die Kamera der Kugel nach unten.
        val levelTarget = if (world.grounded) world.groundLevel else min(world.groundLevel, world.y)
        camLevel += (levelTarget - camLevel) * min(1f, dt * 4f)
        val hop = if (world.grounded) 0f else (world.y - world.groundLevel).coerceIn(-1.5f, 3f)

        val camU = u * 0.5f
        val baseX = ballFrame.x + ballFrame.rightX * camU
        val baseZ = ballFrame.z + ballFrame.rightZ * camU
        val baseY = ballFrame.y - ballFrame.bank * camU + camLevel

        camera.position.set(baseX - dx * back, baseY + height + hop * 0.3f, baseZ - dz * back)
        camera.up.set(0f, 1f, 0f)
        camera.lookAt(baseX + dx * ahead, baseY + 0.4f + hop * 0.3f, baseZ + dz * ahead)
        camera.update()
    }

    // ------------------------------------------------------------------ Zeichnen: Grundbausteine

    private fun fogged(dist: Float, c: Float, sky: Float): Float {
        var f = ((dist - FOG_START) / (FOG_END - FOG_START)).coerceIn(0f, 1f)
        f *= f
        return c + (sky - c) * f
    }

    private fun vert(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float) {
        gfx.color(r, g, b, 1f)
        gfx.vertex(x, y, z)
        vertexCount++
    }

    private fun ensureRoom(n: Int) {
        if (vertexCount + n > MAX_VERTICES) {
            gfx.end()
            gfx.begin(camera.combined, GL20.GL_TRIANGLES)
            vertexCount = 0
        }
    }

    private fun quad(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        dx: Float, dy: Float, dz: Float,
        r: Float, g: Float, b: Float,
    ) {
        ensureRoom(6)
        vert(ax, ay, az, r, g, b); vert(bx, by, bz, r, g, b); vert(cx, cy, cz, r, g, b)
        vert(ax, ay, az, r, g, b); vert(cx, cy, cz, r, g, b); vert(dx, dy, dz, r, g, b)
    }

    /** Himmel: Verlauf von dunkelblau oben zum violetten Horizont, passend zur Nebelfarbe der Bahn. */
    private fun drawSky() {
        gfx.begin(identity, GL20.GL_TRIANGLES)
        fun v(x: Float, y: Float, r: Float, g: Float, b: Float) {
            gfx.color(r, g, b, 1f)
            gfx.vertex(x, y, 0f)
        }
        val horizonY = -0.15f
        v(-1f, 1f, SKY_TOP_R, SKY_TOP_G, SKY_TOP_B); v(1f, 1f, SKY_TOP_R, SKY_TOP_G, SKY_TOP_B); v(1f, horizonY, HOR_R, HOR_G, HOR_B)
        v(-1f, 1f, SKY_TOP_R, SKY_TOP_G, SKY_TOP_B); v(1f, horizonY, HOR_R, HOR_G, HOR_B); v(-1f, horizonY, HOR_R, HOR_G, HOR_B)
        v(-1f, horizonY, HOR_R, HOR_G, HOR_B); v(1f, horizonY, HOR_R, HOR_G, HOR_B); v(1f, -1f, HOR_R, HOR_G, HOR_B)
        v(-1f, horizonY, HOR_R, HOR_G, HOR_B); v(1f, -1f, HOR_R, HOR_G, HOR_B); v(-1f, -1f, HOR_R, HOR_G, HOR_B)
        gfx.end()
    }

    // Punkt auf der Strecke: seitlicher Abstand u von der Mitte des Samples, dy über der Oberfläche
    private fun px(sm: Sample, u: Float) = sm.x + sm.rightX * u
    private fun py(sm: Sample, u: Float, dy: Float) =
        sm.y - sm.bank * u + dy - (if (lowerPass) world.track.depthAt(sm.s) else 0f)
    private fun pz(sm: Sample, u: Float) = sm.z + sm.rightZ * u

    /** Waagerechte Fläche zwischen zwei Samples, von u1 bis u2 (je Sample), in der Höhe dy. */
    private fun flat(
        a: Sample, ua1: Float, ua2: Float, b: Sample, ub1: Float, ub2: Float, dy: Float,
        r: Float, g: Float, bl: Float,
    ) = quad(
        px(a, ua1), py(a, ua1, dy), pz(a, ua1),
        px(a, ua2), py(a, ua2, dy), pz(a, ua2),
        px(b, ub2), py(b, ub2, dy), pz(b, ub2),
        px(b, ub1), py(b, ub1, dy), pz(b, ub1),
        r, g, bl,
    )

    /** Senkrechte Fläche entlang der Strecke bei festem u (je Sample) von Höhe y0 bis y1. */
    private fun strip(
        a: Sample, ua: Float, b: Sample, ub: Float, y0: Float, y1: Float,
        r: Float, g: Float, bl: Float,
    ) = quad(
        px(a, ua), py(a, ua, y0), pz(a, ua),
        px(a, ua), py(a, ua, y1), pz(a, ua),
        px(b, ub), py(b, ub, y1), pz(b, ub),
        px(b, ub), py(b, ub, y0), pz(b, ub),
        r, g, bl,
    )

    /** Senkrechte Fläche quer zur Strecke an einem Sample von u1 bis u2 und von y0 bis y1. */
    private fun cap(
        sm: Sample, u1: Float, u2: Float, y0: Float, y1: Float,
        r: Float, g: Float, bl: Float,
    ) = quad(
        px(sm, u1), py(sm, u1, y0), pz(sm, u1),
        px(sm, u1), py(sm, u1, y1), pz(sm, u1),
        px(sm, u2), py(sm, u2, y1), pz(sm, u2),
        px(sm, u2), py(sm, u2, y0), pz(sm, u2),
        r, g, bl,
    )

    // ------------------------------------------------------------------ Zeichnen: Strecke

    private fun drawTrack() {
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

    private fun drawLayer(t: Track, iFrom: Int, iTo: Int, sBall: Float) {
        var i = iFrom
        while (i < iTo) {
            val dist = i * Track.DS - sBall
            // In der Ferne gröber zeichnen (nur auf geraden Indizes, damit Lücken-Grenzen passen)
            val k = if (dist > NEAR_DETAIL && i % 2 == 0) 2 else 1
            drawSlab(t, t.sampleAtIndex(i), t.sampleAtIndex(i + k), dist)
            i += k
        }
    }

    private fun drawSlab(t: Track, a: Sample, b: Sample, dist: Float) {
        val lower = lowerPass
        val sMid = (a.s + b.s) / 2f
        if (lower && t.depthAt(sMid) <= 0f) return
        val aMin = if (lower) t.lowerMinAt(a.s) else a.uMin
        val aMax = if (lower) t.lowerMaxAt(a.s) else a.uMax
        val bMin = if (lower) t.lowerMinAt(b.s) else b.uMin
        val bMax = if (lower) t.lowerMaxAt(b.s) else b.uMax
        val midMin = (aMin + bMin) / 2f
        val midMax = (aMax + bMax) / 2f

        // Bodenstücke dieses Abschnitts: Breite minus aktive Lücken
        var n = 1
        lo[0] = midMin; hi[0] = midMax
        for (g in if (lower) t.lowGaps else t.gaps) {
            if (!(g.s0 < sMid && g.s1 > sMid)) continue
            var m = 0
            for (j in 0 until n) {
                if (g.u1 <= lo[j] || g.u0 >= hi[j]) {
                    keepLo[m] = lo[j]; keepHi[m] = hi[j]; m++
                } else {
                    if (g.u0 - lo[j] > MIN_PIECE && m < keepLo.size) { keepLo[m] = lo[j]; keepHi[m] = g.u0; m++ }
                    if (hi[j] - g.u1 > MIN_PIECE && m < keepLo.size) { keepLo[m] = g.u1; keepHi[m] = hi[j]; m++ }
                }
            }
            n = min(m, lo.size)
            for (j in 0 until n) { lo[j] = keepLo[j]; hi[j] = keepHi[j] }
        }
        if (n == 0) return

        // Farben: dunkler Graphit-Boden mit hellem Leuchtrand. Normal cyan, Rondell magenta, untere Bahn violett.
        val band = floor(sMid / 3f).toInt() and 1
        val baseR: Float; val baseG: Float; val baseB: Float
        val neonR: Float; val neonG: Float; val neonB: Float
        if (lower) {
            if (band == 0) { baseR = 0.11f; baseG = 0.09f; baseB = 0.22f } else { baseR = 0.09f; baseG = 0.07f; baseB = 0.18f }
            neonR = 0.62f; neonG = 0.42f; neonB = 1.0f
        } else if (a.banked) {
            if (band == 0) { baseR = 0.22f; baseG = 0.09f; baseB = 0.24f } else { baseR = 0.18f; baseG = 0.07f; baseB = 0.20f }
            neonR = 1.0f; neonG = 0.25f; neonB = 0.75f
        } else {
            if (band == 0) { baseR = 0.14f; baseG = 0.16f; baseB = 0.23f } else { baseR = 0.11f; baseG = 0.13f; baseB = 0.19f }
            neonR = 0.10f; neonG = 0.85f; neonB = 1.0f
        }
        val topR = fogged(dist, baseR, HOR_R); val topG = fogged(dist, baseG, HOR_G); val topB = fogged(dist, baseB, HOR_B)
        val sideR = fogged(dist, baseR * 0.45f, HOR_R); val sideG = fogged(dist, baseG * 0.45f, HOR_G); val sideB = fogged(dist, baseB * 0.45f, HOR_B)
        val capR = fogged(dist, baseR * 0.7f, HOR_R); val capG = fogged(dist, baseG * 0.7f, HOR_G); val capB = fogged(dist, baseB * 0.7f, HOR_B)
        val rimR = fogged(dist, neonR, HOR_R); val rimG = fogged(dist, neonG, HOR_G); val rimB = fogged(dist, neonB, HOR_B)
        val dashR = fogged(dist, 0.40f, HOR_R); val dashG = fogged(dist, 0.46f, HOR_G); val dashB = fogged(dist, 0.62f, HOR_B)

        for (j in 0 until n) {
            val leftOuter = lo[j] <= midMin + 0.001f
            val rightOuter = hi[j] >= midMax - 0.001f
            val uLa = if (leftOuter) aMin else lo[j]
            val uLb = if (leftOuter) bMin else lo[j]
            val uRa = if (rightOuter) aMax else hi[j]
            val uRb = if (rightOuter) bMax else hi[j]

            flat(a, uLa, uRa, b, uLb, uRb, 0f, topR, topG, topB)
            strip(a, uLa, b, uLb, 0f, -THICKNESS, sideR, sideG, sideB)
            strip(a, uRa, b, uRb, 0f, -THICKNESS, sideR, sideG, sideB)

            // Gestrichelte Mittellinie (nur auf der normalen oberen Bahn)
            if (!lower && !a.banked && lo[j] < -0.06f && hi[j] > 0.06f && (floor(sMid / 1.5f).toInt() and 1) == 0) {
                flat(a, -0.05f, 0.05f, b, -0.05f, 0.05f, 0.012f, dashR, dashG, dashB)
            }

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
            val solidAfter = if (lower) t.lowerSolid(b.s + 0.25f, mid) else t.isSolid(b.s + 0.25f, mid)
            if (!solidBefore) {
                cap(a, uLa, uRa, 0f, -THICKNESS, capR, capG, capB)
                cap(a, uLa, uRa, -0.04f, 0f, rimR * 0.85f, rimG * 0.85f, rimB * 0.85f)
            }
            if (!solidAfter) {
                cap(b, uLb, uRb, 0f, -THICKNESS, capR, capG, capB)
                cap(b, uLb, uRb, -0.04f, 0f, rimR * 0.85f, rimG * 0.85f, rimB * 0.85f)
            }
        }
    }

    // ------------------------------------------------------------------ Zeichnen: Hindernisse

    // Punkt im Rahmen eines Streckenpunkts: u seitlich, d entlang der Strecke, y Höhe
    private fun ox(f: Frame, u: Float, d: Float) = f.x + f.rightX * u + f.dirX * d
    private fun oy(f: Frame, u: Float, y: Float) = f.y - f.bank * u + y
    private fun oz(f: Frame, u: Float, d: Float) = f.z + f.rightZ * u + f.dirZ * d

    private fun quadO(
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
    private fun boxO(
        f: Frame, u0: Float, u1: Float, d0: Float, d1: Float, y0: Float, y1: Float,
        tr: Float, tg: Float, tb: Float, sr: Float, sg: Float, sb: Float,
    ) {
        quadO(f, u0, d0, y1, u1, d0, y1, u1, d1, y1, u0, d1, y1, tr, tg, tb) // oben
        quadO(f, u0, d0, y0, u0, d0, y1, u1, d0, y1, u1, d0, y0, sr * 0.85f, sg * 0.85f, sb * 0.85f) // vorn
        quadO(f, u0, d1, y0, u0, d1, y1, u1, d1, y1, u1, d1, y0, sr * 0.7f, sg * 0.7f, sb * 0.7f) // hinten
        quadO(f, u0, d0, y0, u0, d0, y1, u0, d1, y1, u0, d1, y0, sr, sg, sb) // links
        quadO(f, u1, d0, y0, u1, d0, y1, u1, d1, y1, u1, d1, y0, sr, sg, sb) // rechts
    }

    private fun drawObstacles() {
        val t = world.track
        for (o in t.obstacles) {
            val dist = o.s - world.s
            if (dist < -VIEW_BEHIND || dist > VIEW_AHEAD) continue
            t.frame(o.s, obsFrame)
            when (o.kind) {
                ObstacleKind.BLOCK -> drawBlock(o, dist)
                ObstacleKind.BAR -> drawBar(o, dist)
                ObstacleKind.PENDULUM -> drawPendulum(o, dist)
            }
        }
    }

    private fun drawBlock(o: Obstacle, dist: Float) {
        val f = obsFrame
        val tr = fogged(dist, 1.0f, HOR_R); val tg = fogged(dist, 0.55f, HOR_G); val tb = fogged(dist, 0.12f, HOR_B)
        val sr = fogged(dist, 0.62f, HOR_R); val sg = fogged(dist, 0.24f, HOR_G); val sb = fogged(dist, 0.05f, HOR_B)
        boxO(f, o.u - o.halfW, o.u + o.halfW, -o.halfLen, o.halfLen, 0f, o.height, tr, tg, tb, sr, sg, sb)
        // Heller Streifen als Warnmarkierung oben
        boxO(f, o.u - o.halfW * 0.6f, o.u + o.halfW * 0.6f, -o.halfLen * 0.6f, o.halfLen * 0.6f, o.height, o.height + 0.03f,
            fogged(dist, 1f, HOR_R), fogged(dist, 0.9f, HOR_G), fogged(dist, 0.5f, HOR_B), tr, tg, tb)
    }

    private fun drawBar(o: Obstacle, dist: Float) {
        val f = obsFrame
        val segments = 6
        val left = f.uMin
        val right = f.uMax
        val w = (right - left) / segments
        for (i in 0 until segments) {
            val yellow = i % 2 == 0
            val tr = fogged(dist, if (yellow) 1.0f else 0.16f, HOR_R)
            val tg = fogged(dist, if (yellow) 0.85f else 0.16f, HOR_G)
            val tb = fogged(dist, if (yellow) 0.1f else 0.2f, HOR_B)
            boxO(f, left + w * i, left + w * (i + 1), -o.halfLen, o.halfLen, 0f, o.height, tr, tg, tb, tr * 0.7f, tg * 0.7f, tb * 0.7f)
        }
    }

    private fun drawPendulum(o: Obstacle, dist: Float) {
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
        drawSphere(bx, by, bz, Obstacle.PENDULUM_RADIUS, f, 0f, 1f, 0.2f, 0.4f, 1f, 0.2f, 0.4f, false)
    }

    // ------------------------------------------------------------------ Zeichnen: Kugel

    private fun drawShadow() {
        val support = world.supportBelow
        if (support.isNaN()) return
        world.track.frame(world.s, ballFrame)
        val bf = ballFrame
        val cx = bf.x + bf.rightX * world.u
        val cz = bf.z + bf.rightZ * world.u
        val cy = bf.y - bf.bank * world.u + support + 0.03f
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

    private fun drawBall() {
        val bf = ballFrame
        world.track.frame(world.s, bf)
        val cx = bf.x + bf.rightX * world.u
        val cz = bf.z + bf.rightZ * world.u
        val cy = bf.y - bf.bank * world.u + world.y + BALL_R
        val r = BALL_R * (1f - 0.7f * world.deathProgress)
        drawSphere(cx, cy, cz, r, bf, world.rollAngle, 1f, 0.45f, 0.12f, 0.97f, 0.95f, 0.9f, true)
    }

    /**
     * Glatte Kugel mit weichem Licht, Glanzpunkt und Randlicht. f gibt die Ausrichtung (Fahrtrichtung),
     * bei striped dreht sich ein Streifenmuster mit dem Rollwinkel.
     */
    private fun drawSphere(
        cx: Float, cy: Float, cz: Float, r: Float, f: Frame, roll: Float,
        r1: Float, g1: Float, b1: Float, r2: Float, g2: Float, b2: Float, striped: Boolean,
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

    // ------------------------------------------------------------------ Anzeige (HUD)

    private fun drawHud() {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        batch.projectionMatrix.setToOrtho2D(0f, 0f, w, h)
        batch.begin()

        if (phase == Phase.PLAYING) {
            font.setColor(1f, 1f, 1f, 1f)
            font.data.setScale(h / 380f)
            font.draw(batch, "${world.score}", 0f, h - h * 0.05f, w, Align.center, false)
            font.data.setScale(h / 700f)
            font.setColor(0.8f, 0.87f, 0.9f, 1f)
            font.draw(batch, "${(world.speed * 3.6f).toInt()} km/h   ${world.s.toInt()} m", 0f, h - h * 0.12f, w, Align.center, false)
            font.data.setScale(h / 520f)
        } else {
            val title: String
            val body: String
            when (phase) {
                Phase.READY -> {
                    title = "Tilt Runner"
                    body = "Rekord: $highScore\n\nTippen zum Starten.\nHalte das Handy so, wie du spielen willst:\n" +
                        "Diese Haltung ist \"geradeaus\"."
                }
                Phase.COUNTDOWN -> {
                    val left = (COUNTDOWN_SECONDS - phaseTime).coerceAtLeast(0f)
                    title = "${floor(left).toInt() + 1}"
                    body = "Haltung einnehmen ..."
                }
                else -> {
                    title = if (world.crashed) "Aufprall!" else "Game Over"
                    body = "${world.score} Punkte  (${world.s.toInt()} m)\n" +
                        (if (newRecord) "Neuer Rekord!" else "Rekord: $highScore") + "\n\nTippen für neuen Versuch."
                }
            }
            font.setColor(1f, 1f, 1f, 1f)
            font.data.setScale(h / 260f)
            font.draw(batch, title, 0f, h * 0.7f, w, Align.center, false)
            font.data.setScale(h / 650f)
            font.setColor(0.8f, 0.87f, 0.9f, 1f)
            font.draw(batch, body, w * 0.08f, h * 0.58f, w * 0.84f, Align.center, true)
            font.data.setScale(h / 520f)
        }
        batch.end()
    }

    override fun dispose() {
        gfx.dispose()
        batch.dispose()
        font.dispose()
    }

    private companion object {
        const val FOV = 67f
        const val MAX_VERTICES = 40000
        const val COUNTDOWN_SECONDS = 2.5f

        const val CAM_BACK = 7f
        const val CAM_AHEAD = 6f
        const val CAM_HEIGHT = 3.4f
        const val HEADING_LOOKAHEAD = 7f
        const val RONDELL_CAM_BACK = 4.5f
        const val RONDELL_CAM_AHEAD = 0.5f
        const val RONDELL_CAM_HEIGHT = 6.5f
        const val VIEW_BEHIND = 15f
        const val VIEW_AHEAD = 130f
        const val NEAR_DETAIL = 45f
        const val FOG_START = 50f
        const val FOG_END = 130f

        const val THICKNESS = 0.6f
        const val MIN_PIECE = 0.02f
        const val RIM_W = 0.14f
        const val RIM_H = 0.22f
        const val BALL_R = GameWorld.BALL_RADIUS

        const val SPHERE_STACKS = 14
        const val SPHERE_SLICES = 28

        // Himmel und Nebel: dunkelblau oben, violetter Horizont
        const val SKY_TOP_R = 0.01f
        const val SKY_TOP_G = 0.02f
        const val SKY_TOP_B = 0.08f
        const val HOR_R = 0.14f
        const val HOR_G = 0.09f
        const val HOR_B = 0.30f

        // Lichtrichtung (normiert): von oben rechts hinten
        const val LIGHT_X = 0.3f
        const val LIGHT_Y = 0.85f
        const val LIGHT_Z = -0.43f
    }
}
