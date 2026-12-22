package com.example.tiltrunner.gl

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.glutils.ImmediateModeRenderer20
import com.badlogic.gdx.math.Matrix4
import com.example.tiltrunner.game.Frame
import com.example.tiltrunner.game.GameInput
import com.example.tiltrunner.game.GameWorld
import com.example.tiltrunner.game.Obstacle
import com.example.tiltrunner.game.ObstacleKind
import com.example.tiltrunner.game.PowerKind
import com.example.tiltrunner.game.Zone
import com.example.tiltrunner.game.ZoneKind
import com.example.tiltrunner.game.Sample
import com.example.tiltrunner.game.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

private enum class Phase { READY, COUNTDOWN, PLAYING, PAUSED, RESUME, GAME_OVER }

/**
 * Das eigentliche Spiel: 3D-Darstellung der Murmelbahn mit libGDX (ohne Modelle und Texturen,
 * alles wird aus farbigen Dreiecken zusammengesetzt) plus Bedienung per Neigung und Ruck.
 */
class TiltRunnerGame(
    private val motion: GameControls,
    private val settings: ScoreStore,
    /** Nur für automatische Tests: startet sofort, ohne Tippen. */
    private val autoStart: Boolean = false,
    /** Erzeugt eine neue Spielwelt (für Tests mit festem Zufallswert austauschbar). */
    private val newWorld: () -> GameWorld = { GameWorld() },
) : ApplicationAdapter() {

    /** Für automatische Tests: die laufende Spielwelt. */
    internal val currentWorld: GameWorld get() = world

    private lateinit var camera: PerspectiveCamera
    private lateinit var gfx: ImmediateModeRenderer20

    private var world = newWorld()
    private var phase = Phase.READY
    private var phaseTime = 0f
    private var highScore = 0
    private var newRecord = false
    private var rondellBlend = 0f
    private var camLevel = 0f
    private var lowerPass = false
    private var tiltPass = false // gerade gezeichnetes Stück liegt in einer Kippbahn
    private var layerOff = 0f // Höhenversatz der gerade gezeichneten Bahn
    private var objOff = 0f // Höhenversatz des gerade gezeichneten Hindernisses
    private var animTime = 0f
    private val music = ChiptuneMusic()
    private var lastCoinCount = 0
    private var coinCombo = 0
    private var lastCoinTime = -10f
    private var lastPowerCount = 0
    private var lastShieldBreaks = 0
    private var lastBoosts = 0
    private var lastLivesFound = 0
    private var lifeFlash = 0f // kurzes Aufleuchten des Lebenszählers, wenn ein Leben dazukommt
    private var lastLaunches = 0
    private var lastSmashes = 0
    private val sides = intArrayOf(-1, 1)
    private var activeMatrix: Matrix4 = Matrix4()
    private val hudMatrix = Matrix4()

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
    private val laneOf = IntArray(8)
    private val keepLane = IntArray(8)
    private val laneMidLo = FloatArray(2)
    private val laneMidHi = FloatArray(2)
    private val laneALo = FloatArray(2)
    private val laneAHi = FloatArray(2)
    private val laneBLo = FloatArray(2)
    private val laneBHi = FloatArray(2)

    private fun copyLanes(fromLo: FloatArray, fromHi: FloatArray, toLo: FloatArray, toHi: FloatArray, n: Int) {
        for (k in 0 until n) { toLo[k] = fromLo[k]; toHi[k] = fromHi[k] }
    }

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
                // Pole liegen auf der Querachse (x): Breitenkreise sind Ringe, Längenkreise drehen beim Rollen mit
                sphereUnit[k] = cos(theta)
                sphereUnit[k + 1] = sin(theta) * cos(phi)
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
        highScore = settings.highScore
        // Ton und Lautstärken werden im Hauptmenü eingestellt (Schieberegler 0..1, die Mitte ist normal)
        music.musicGain = settings.musicVolume * 2f
        music.coinGain = settings.coinVolume * 2f
        if (settings.soundOn) music.start()
        resize(Gdx.graphics.width, Gdx.graphics.height)
    }

    override fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    override fun resume() {
        music.resume()
    }

    override fun pause() {
        music.pause()
        // Wer das laufende Spiel verlässt (Zurück-Taste, App beenden), soll den Rekord nicht verlieren
        if (phase == Phase.PLAYING || phase == Phase.PAUSED || phase == Phase.RESUME) settings.saveHighScore(world.score)
        // Beim Wegwechseln pausieren: läuft ein Spiel, geht es danach an derselben Stelle weiter
        if (phase == Phase.PLAYING || (phase == Phase.RESUME && !world.gameOver)) {
            setPhase(Phase.PAUSED)
        } else if (phase == Phase.COUNTDOWN || phase == Phase.GAME_OVER) {
            world = newWorld()
            camLevel = 0f
            setPhase(Phase.READY)
        }
    }

    override fun render() {
        val dt = Gdx.graphics.deltaTime
        animTime += dt
        update(dt)

        Gdx.gl.glClearColor(HOR_R, HOR_G, HOR_B, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        drawSky()
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)

        updateCamera(dt)
        activeMatrix = camera.combined
        gfx.begin(activeMatrix, GL20.GL_TRIANGLES)
        vertexCount = 0
        drawGrid()
        drawTrack()
        drawSideLanes()
        drawZones()
        drawObstacles()
        drawCoins()
        drawPowerUps()
        drawShadow()
        drawBall()
        gfx.end()
        drawGlow()

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        drawHud()
    }

    // ------------------------------------------------------------------ Ablauf

    private fun update(dt: Float) {
        phaseTime += dt
        val touched = Gdx.input.justTouched()
        when (phase) {
            Phase.READY -> if (touched || autoStart) setPhase(Phase.COUNTDOWN)
            Phase.COUNTDOWN -> {
                music.countdownProgress = (phaseTime / COUNTDOWN_SECONDS).coerceIn(0f, 1f)
                if (phaseTime >= COUNTDOWN_SECONDS) {
                    // Erst jetzt kalibrieren: Die Haltung am Ende des Countdowns gilt als "geradeaus"
                    world = newWorld()
                    camLevel = 0f
                    motion.calibrate()
                    newRecord = false
                    lastCoinCount = 0
                    coinCombo = 0
                    lastPowerCount = 0
                    lastShieldBreaks = 0
                    lastBoosts = 0
                    lastLivesFound = 0
                    music.progress = 0f
                    lastLaunches = 0
                    lastSmashes = 0
                    resetHistory()
                    setPhase(Phase.PLAYING)
                }
            }
            Phase.PLAYING -> {
                // Pause-Knopf oben in der Mitte
                if (touched && inPauseButton()) {
                    setPhase(Phase.PAUSED)
                    return
                }
                // Ein Tipp auf den Bildschirm springt ebenfalls (zusätzlich zum Ruck)
                world.update(dt, GameInput(motion.steer(), motion.consumeJump() || touched))
                pushHistory()
                // Münzton, bei schnell hintereinander eingesammelten Coins immer höher
                if (world.coinCount > lastCoinCount) {
                    // Alle 1000 Coins (seit dem letzten Absturz) gibt es ein Leben. Mit Coins x2 zählt ein Coin doppelt.
                    repeat(world.coinCount / COINS_PER_LIFE - lastCoinCount / COINS_PER_LIFE) { gainLife() }
                    lastCoinCount = world.coinCount
                    coinCombo = if (animTime - lastCoinTime < 1.0f) min(coinCombo + 1, 7) else 0
                    lastCoinTime = animTime
                    music.playCoin(coinCombo)
                }
                if (world.livesFound > lastLivesFound) { lastLivesFound = world.livesFound; gainLife() }
                if (world.powerUpsCollected > lastPowerCount) { lastPowerCount = world.powerUpsCollected; music.playPower() }
                if (world.shieldBreaks > lastShieldBreaks) { lastShieldBreaks = world.shieldBreaks; music.playShieldBreak() }
                if (world.smashes > lastSmashes) { lastSmashes = world.smashes; music.playShieldBreak() }
                if (world.boostsTaken > lastBoosts) { lastBoosts = world.boostsTaken; music.playBoost() }
                if (world.launches > lastLaunches) { lastLaunches = world.launches; music.playLaunch() }
                lifeFlash = max(0f, lifeFlash - dt)
                music.progress = (world.s / MUSIC_BUILD_DISTANCE).coerceIn(0f, 1f)
                if (world.gameOver) {
                    music.playDeath()
                    // Mit einem Leben auf Vorrat geht es nach einem kurzen Countdown automatisch weiter
                    if (settings.useLife()) {
                        resumeAfterCrash = true
                        setPhase(Phase.RESUME)
                    } else {
                        finishRun()
                    }
                }
            }
            Phase.PAUSED -> {
                motion.consumeJump() // Rucke während der Pause nicht als Sprung mitnehmen
                if (touched && phaseTime > 0.3f) {
                    if (inQuitButton()) {
                        finishRun()
                    } else {
                        resumeAfterCrash = false
                        setPhase(Phase.RESUME)
                    }
                }
            }
            Phase.RESUME -> {
                // Nach einem Absturz erst kurz den Absturz zeigen, dann an eine sichere Stelle setzen und herunterzählen
                val show = if (resumeAfterCrash) RESUME_CRASH_SHOW else 0f
                if (world.gameOver && phaseTime >= show) {
                    world.revive()
                    lastCoinCount = 0
                    coinCombo = 0
                    camU = 0f
                    resetHistory()
                }
                music.countdownProgress = ((phaseTime - show) / (RESUME_SECONDS - RESUME_CRASH_SHOW)).coerceIn(0f, 1f)
                motion.consumeJump()
                if (phaseTime >= show + RESUME_SECONDS - RESUME_CRASH_SHOW) {
                    motion.calibrate()
                    setPhase(Phase.PLAYING)
                }
            }
            Phase.GAME_OVER -> if ((touched || autoStart) && phaseTime > 0.8f) setPhase(Phase.COUNTDOWN)
        }
        // Die Musik wird dichter, je schneller die Kugel ist
        music.intensity = if (phase == Phase.PLAYING) {
            ((world.speed - GameWorld.MIN_SPEED) / (GameWorld.MAX_SPEED - GameWorld.MIN_SPEED)).coerceIn(0f, 1f)
        } else {
            0f
        }
    }

    private fun gainLife() {
        settings.addLives(1)
        lifeFlash = 1.5f
        music.playLife()
    }

    private fun finishRun() {
        if (world.score > highScore) {
            highScore = world.score
            newRecord = true
            settings.saveHighScore(world.score)
        }
        setPhase(Phase.GAME_OVER)
    }

    private var camU = 0f
    private var resumeAfterCrash = false

    // Knöpfe auf dem Bildschirm (Bildschirmkoordinaten mit y nach oben)
    private fun touchX() = Gdx.input.x.toFloat()
    private fun touchY() = Gdx.graphics.height - Gdx.input.y.toFloat()

    private fun inPauseButton(): Boolean {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        return abs(touchX() - w / 2f) < w * 0.12f && touchY() > h * 0.88f
    }

    private fun inQuitButton(): Boolean {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        return abs(touchX() - w / 2f) < w * 0.3f && touchY() < h * 0.2f
    }

    private fun setPhase(p: Phase) {
        phase = p
        phaseTime = 0f
        when (p) {
            Phase.READY -> music.setMood(MusicMood.READY)
            Phase.COUNTDOWN -> {
                music.countdownProgress = 0f
                music.setMood(MusicMood.COUNTDOWN)
            }
            Phase.PLAYING -> {
                music.setMood(MusicMood.PLAYING)
                music.playGo()
            }
            // Die Musik wird langsamer und leiser (der Absturzsound kommt schon beim Aufprall)
            Phase.GAME_OVER -> music.setMood(MusicMood.GAME_OVER)
            Phase.PAUSED -> music.setMood(MusicMood.READY)
            Phase.RESUME -> {
                music.countdownProgress = 0f
                music.setMood(MusicMood.COUNTDOWN)
            }
        }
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

        // Seitlich folgt die Kamera der Kugel zur Hälfte. Weit außerhalb der Hauptbahn (Landebahnen,
        // Diagonalbahnen) fast ganz, sonst wäre die Kugel am Bildrand.
        val inTube = t.zoneAt(world.s, ZoneKind.TUNNEL) != null
        val au = abs(u)
        val wantU = if (inTube || au <= CAM_FOLLOW_FROM) u * 0.5f else
            (if (u > 0f) 1f else -1f) * (CAM_FOLLOW_FROM * 0.5f + (au - CAM_FOLLOW_FROM) * 0.85f)
        camU += (wantU - camU) * min(1f, dt * 5f)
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
        // Farben müssen in 0..1 liegen, sonst laufen sie beim Verpacken in den Nachbarkanal über (grüne Flecken)
        gfx.color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)
        gfx.vertex(x, y, z)
        vertexCount++
    }

    private fun ensureRoom(n: Int) {
        if (vertexCount + n > MAX_VERTICES) {
            gfx.end()
            gfx.begin(activeMatrix, GL20.GL_TRIANGLES)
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

    /**
     * Himmel: Verlauf von dunkelblau oben zum violetten Horizont (passend zur Nebelfarbe der Bahn)
     * und eine gestreifte Retro-Sonne am Horizont.
     */
    private fun drawSky() {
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

    // Punkt auf der Strecke: seitlicher Abstand u von der Mitte des Samples, dy über der Oberfläche
    private fun px(sm: Sample, u: Float) = sm.x + sm.rightX * u
    private fun py(sm: Sample, u: Float, dy: Float) =
        sm.y - (sm.bank + (if (tiltPass) world.track.tiltSlopeAt(sm.s, world.time) else 0f)) * u + dy + layerOff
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

    private val spanLo = FloatArray(8)
    private val spanHi = FloatArray(8)

    /** Bereiche von from..to, die an der Stelle s zu einer Lücke gehören, jeweils mit etwas Rand (für die Umrandung). */
    private fun gapSpans(t: Track, lower: Boolean, s: Float, sMid: Float, from: Float, to: Float): Int {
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
    private fun gapEdgeA(
        a: Sample, b: Sample, u0: Float, u1: Float,
        cr: Float, cg: Float, cb: Float, pr: Float, pg: Float, pb: Float,
    ) {
        cap(a, u0, u1, 0f, -THICKNESS, cr, cg, cb)
        cap(a, u0, u1, -0.05f, 0f, pr, pg, pb)
        flat(a, u0, u1, b, u0, u1, 0.015f, pr, pg, pb)
    }

    /** Kante hinter der Lücke (Beginn der Bahn am Sample b). */
    private fun gapEdgeB(
        a: Sample, b: Sample, u0: Float, u1: Float,
        cr: Float, cg: Float, cb: Float, pr: Float, pg: Float, pb: Float,
    ) {
        cap(b, u0, u1, 0f, -THICKNESS, cr, cg, cb)
        cap(b, u0, u1, -0.05f, 0f, pr, pg, pb)
        flat(a, u0, u1, b, u0, u1, 0.015f, pr, pg, pb)
    }

    // ------------------------------------------------------------------ Bahnpunkt (Röhre, Kippbahn)

    private var tpX = 0f
    private var tpY = 0f
    private var tpZ = 0f

    /**
     * Punkt auf der Hauptbahn an der Stelle s (Frame f), seitlich u, h über der Oberfläche; level ist die Höhe der
     * Hauptbahn. In der Röhre liegt der Punkt auf der Röhrenwand, auf der Kippbahn auf der geneigten Fläche.
     * Ergebnis in tpX, tpY, tpZ.
     */
    private fun trackPoint(f: Frame, s: Float, u: Float, h: Float, level: Float) {
        val t = world.track
        if (t.zoneAt(s, ZoneKind.TUNNEL) != null) {
            val r = Track.TUNNEL_RADIUS
            val th = u / r
            val st = sin(th)
            val ct = cos(th)
            // Wand der Röhre, h in Richtung Röhrenmitte
            val lateral = r * st - st * h
            val up = r * (1f - ct) + ct * h
            tpX = f.x + f.rightX * lateral
            tpZ = f.z + f.rightZ * lateral
            tpY = f.y + level + up
        } else {
            val bank = f.bank + t.tiltSlopeAt(s, world.time)
            tpX = f.x + f.rightX * u
            tpZ = f.z + f.rightZ * u
            tpY = f.y - bank * u + level + h
        }
    }

    /** Ein Stück Röhre: dunkle Wand rundherum, dünne Neon-Längslinien und schmale Ringe. */
    private fun drawTubeSlab(a: Sample, b: Sample, sMid: Float, dist: Float) {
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
    private fun tubeQuad(a: Sample, b: Sample, f0: Float, f1: Float, t0: Float, t1: Float, r: Float, cr: Float, cg: Float, cb: Float) {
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

    // ------------------------------------------------------------------ Zeichnen: Schanze, Beschleunigungsstreifen

    private val zoneFrameA = Frame()
    private val zoneFrameB = Frame()

    private fun drawZones() {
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

    private fun drawRamp(z: Zone, dist: Float) {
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
    private fun drawBoost(z: Zone, dist: Float) {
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

    private fun powerColor(k: PowerKind, out: FloatArray) {
        when (k) {
            PowerKind.MAGNET -> { out[0] = 1f; out[1] = 0.25f; out[2] = 0.3f }
            PowerKind.SHIELD -> { out[0] = 0.25f; out[1] = 0.85f; out[2] = 1f }
            PowerKind.TURBO -> { out[0] = 1f; out[1] = 0.55f; out[2] = 0.1f }
            PowerKind.DOUBLE -> { out[0] = 0.45f; out[1] = 1f; out[2] = 0.35f }
            PowerKind.LIFE -> { out[0] = 1f; out[1] = 0.2f; out[2] = 0.4f }
        }
    }

    private val pc = FloatArray(3)

    /** Boni: schwebende, sich drehende Kristalle in der Farbe des Bonus. */
    private fun drawPowerUps() {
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
    private fun drawVoxelHeart(cx: Float, cy: Float, cz: Float, ax: Float, az: Float, bx: Float, bz: Float, dist: Float) {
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

    // ------------------------------------------------------------------ Zeichnen: Seitenbahnen

    private fun drawSideLanes() {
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

    private fun drawSideSlab(t: Track, lane: com.example.tiltrunner.game.SideLane, a: Sample, b: Sample, dist: Float) {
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

    // ------------------------------------------------------------------ Zeichnen: Hindernisse

    // Punkt im Rahmen eines Streckenpunkts: u seitlich, d entlang der Strecke, y Höhe
    private fun ox(f: Frame, u: Float, d: Float) = f.x + f.rightX * u + f.dirX * d
    private fun oy(f: Frame, u: Float, y: Float) = f.y - f.bank * u + y + objOff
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

    private fun drawCoins() {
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

    private fun fogR(dist: Float, c: Float) = fogged(dist, c, HOR_R)
    private fun fogG(dist: Float, c: Float) = fogged(dist, c, HOR_G)
    private fun fogB(dist: Float, c: Float) = fogged(dist, c, HOR_B)

    /**
     * Dicke Münze mit Rand, erhabenem Innenfeld und Raute als Prägung. (ax, az) ist die Richtung der
     * Scheibenebene, (nx, nz) die Flächennormale.
     */
    private fun drawCoin(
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

    private fun drawBlock(o: Obstacle, dist: Float) {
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

    private fun drawBar(o: Obstacle, dist: Float) {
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
        drawSphere(bx, by, bz, Obstacle.PENDULUM_RADIUS, f, 0f, 1f, 0.22f, 0.72f, 1f, 0.22f, 0.72f, false)
    }

    // ------------------------------------------------------------------ Zeichnen: Kugel

    private fun drawShadow() {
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

    private fun drawBall() {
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

    private var ballX = 0f
    private var ballY = 0f
    private var ballZ = 0f
    private var ballR = 0.2f

    private fun vertA(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, a: Float) {
        gfx.color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), a.coerceIn(0f, 1f))
        gfx.vertex(x, y, z)
        vertexCount++
    }

    private val histS = FloatArray(HISTORY)
    private val histU = FloatArray(HISTORY)
    private val histY = FloatArray(HISTORY)
    private var histHead = 0
    private var histCount = 0

    private fun resetHistory() {
        histHead = 0
        histCount = 0
    }

    private fun pushHistory() {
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
    private fun drawGlow() {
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
    private fun drawShield() {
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
    private fun drawMagnet() {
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
    private fun beam(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, wdt: Float, r: Float, g: Float, b: Float, a: Float) {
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
    private fun trailR(m: Float) = 1.0f + (0.62f - 1.0f) * m
    private fun fastTrail() = world.turboTime > 0f || world.boostTime > 0f

    private fun trailG(m: Float) = (if (fastTrail()) 0.5f else 0.86f) + (0.64f - (if (fastTrail()) 0.5f else 0.86f)) * m
    private fun trailB(m: Float) = 0.12f + (0.86f - 0.12f) * m

    /**
     * Glatte Kugel mit weichem Licht, Glanzpunkt und Randlicht. f gibt die Ausrichtung (Fahrtrichtung),
     * bei striped dreht sich ein Streifenmuster mit dem Rollwinkel.
     */
    private fun drawSphere(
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

    // ------------------------------------------------------------------ Zeichnen: Neon-Gitter tief unter der Bahn

    /** Synthwave-Gitter weit unter der Strecke: gibt Tiefe und Tempo, sichtbar neben der Bahn und durch Lücken. */
    private fun drawGrid() {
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


    // ------------------------------------------------------------------ Anzeige (HUD) im Arcade-Stil

    private fun q2(x0: Float, y0: Float, x1: Float, y1: Float, r: Float, g: Float, b: Float, a: Float) {
        ensureRoom(6)
        gfx.color(r, g, b, a); gfx.vertex(x0, y0, 0f)
        gfx.color(r, g, b, a); gfx.vertex(x1, y0, 0f)
        gfx.color(r, g, b, a); gfx.vertex(x1, y1, 0f)
        gfx.color(r, g, b, a); gfx.vertex(x0, y0, 0f)
        gfx.color(r, g, b, a); gfx.vertex(x1, y1, 0f)
        gfx.color(r, g, b, a); gfx.vertex(x0, y1, 0f)
        vertexCount += 6
    }

    private fun textWidth(t: String, px: Float) = if (t.isEmpty()) 0f else t.length * 6f * px - px

    /** Pixeltext, (x, y) ist links unten. */
    private fun drawText(t: String, x: Float, y: Float, px: Float, r: Float, g: Float, b: Float, a: Float = 1f) {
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
    private fun textL(t: String, x: Float, y: Float, px: Float, r: Float, g: Float, b: Float) {
        drawText(t, x + px * 0.7f, y - px * 0.7f, px, 0f, 0f, 0f, 0.75f)
        drawText(t, x, y, px, r, g, b)
    }

    private fun textC(t: String, cx: Float, y: Float, px: Float, r: Float, g: Float, b: Float) =
        textL(t, cx - textWidth(t, px) / 2f, y, px, r, g, b)

    private fun textR(t: String, rx: Float, y: Float, px: Float, r: Float, g: Float, b: Float) =
        textL(t, rx - textWidth(t, px), y, px, r, g, b)

    private fun coinIcon(cx: Float, cy: Float, radius: Float) {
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
    private fun heartIcon(cx: Float, cy: Float, p: Float, r: Float, g: Float, b: Float) {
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
    private fun drawLives(right: Float, y: Float, px: Float, blink: Boolean) {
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

    private fun digits(n: Int, count: Int) = n.coerceAtLeast(0).toString().padStart(count, '0')

    private fun drawHud() {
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

    override fun dispose() {
        music.dispose()
        gfx.dispose()
    }

    private companion object {
        const val FOV = 67f
        const val MAX_VERTICES = 40000
        const val COUNTDOWN_SECONDS = 2.5f
        const val SHIELD_RADIUS = 0.75f
        const val RESUME_SECONDS = 3.8f // 0,8 s Absturz zeigen, dann 3-2-1
        const val RESUME_CRASH_SHOW = 0.8f
        const val COINS_PER_LIFE = 1000
        const val MUSIC_BUILD_DISTANCE = 2500f // nach so vielen Metern spielt die Musik mit allen Stimmen

        const val CAM_BACK = 7f
        const val CAM_AHEAD = 6f
        const val CAM_HEIGHT = 3.4f
        const val CAM_FOLLOW_FROM = 2.2f
        const val HEADING_LOOKAHEAD = 7f
        const val RONDELL_CAM_BACK = 4.5f
        const val RONDELL_CAM_AHEAD = 0.5f
        const val RONDELL_CAM_HEIGHT = 6.5f
        const val VIEW_BEHIND = 15f
        const val VIEW_AHEAD = 150f
        const val NEAR_DETAIL = 45f
        const val FOG_START = 60f
        const val FOG_END = 150f

        const val THICKNESS = 0.6f
        const val MIN_PIECE = 0.02f
        const val RIM_W = 0.14f
        const val GAP_EDGE_W = 0.22f
        const val RIM_H = 0.22f
        const val BALL_R = GameWorld.BALL_RADIUS
        const val COIN_R = 0.38f
        const val STARS = 220
        const val TRAIL_LEN = 22f // Länge der Lichtwand in Metern
        const val TUBE_SEGMENTS = 24
        const val TUBE_RING_SPACING = 4f
        const val TRAIL_H = 0.5f // Höhe der Lichtwand
        const val TRAIL_EDGE = 0.06f
        const val TRAIL_FLOOR_W = 0.28f
        const val GRID_DEPTH = 45f
        const val GRID_SPACING = 12f
        const val GRID_RANGE = 240f
        const val GRID_SEGMENT = 30f
        const val GRID_LINE_W = 0.45f
        const val TRAIL_LIFT = 0.01f
        const val HISTORY = 256
        const val COIN_THICKNESS = 0.09f
        const val COIN_SEGMENTS = 24

        const val SPHERE_STACKS = 24
        const val SPHERE_SLICES = 48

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
