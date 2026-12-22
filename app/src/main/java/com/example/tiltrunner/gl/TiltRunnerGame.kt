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
import com.example.tiltrunner.game.ZoneKind
import com.example.tiltrunner.game.Sample
import com.example.tiltrunner.game.Track
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal enum class Phase { READY, COUNTDOWN, PLAYING, PAUSED, RESUME, GAME_OVER }

/**
 * Das eigentliche Spiel: 3D-Darstellung der Murmelbahn mit libGDX (ohne Modelle und Texturen,
 * alles wird aus farbigen Dreiecken zusammengesetzt) plus Bedienung per Neigung und Ruck.
 */
class TiltRunnerGame(
    internal val motion: GameControls,
    internal val settings: ScoreStore,
    /** Nur für automatische Tests: startet sofort, ohne Tippen. */
    internal val autoStart: Boolean = false,
    /** Erzeugt eine neue Spielwelt (für Tests mit festem Zufallswert austauschbar). */
    internal val newWorld: () -> GameWorld = { GameWorld() },
) : ApplicationAdapter() {

    /** Für automatische Tests: die laufende Spielwelt. */
    internal val currentWorld: GameWorld get() = world

    internal lateinit var camera: PerspectiveCamera
    internal lateinit var gfx: ImmediateModeRenderer20

    internal var world = newWorld()
    internal var phase = Phase.READY
    internal var phaseTime = 0f
    internal var highScore = 0
    internal var newRecord = false
    internal var rondellBlend = 0f
    internal var camLevel = 0f
    internal var lowerPass = false
    internal var tiltPass = false // gerade gezeichnetes Stück liegt in einer Kippbahn
    internal var layerOff = 0f // Höhenversatz der gerade gezeichneten Bahn
    internal var objOff = 0f // Höhenversatz des gerade gezeichneten Hindernisses
    internal var animTime = 0f
    internal val music = ChiptuneMusic()
    internal var lastCoinCount = 0
    internal var coinCombo = 0
    internal var lastCoinTime = -10f
    internal var lastPowerCount = 0
    internal var lastShieldBreaks = 0
    internal var lastBoosts = 0
    internal var lastLivesFound = 0
    internal var lifeFlash = 0f // kurzes Aufleuchten des Lebenszählers, wenn ein Leben dazukommt
    internal var lastLaunches = 0
    internal var lastSmashes = 0
    internal val sides = intArrayOf(-1, 1)
    internal var activeMatrix: Matrix4 = Matrix4()
    internal val hudMatrix = Matrix4()

    internal var vertexCount = 0
    internal val ballFrame = Frame()
    internal val lookFrame = Frame()
    internal val obsFrame = Frame()
    internal val identity = Matrix4()

    // Zwischenspeicher für die Streckenzeichnung (vermeidet Speicherallokation pro Frame)
    internal val lo = FloatArray(8)
    internal val hi = FloatArray(8)
    internal val keepLo = FloatArray(8)
    internal val keepHi = FloatArray(8)
    internal val laneOf = IntArray(8)
    internal val keepLane = IntArray(8)
    internal val laneMidLo = FloatArray(2)
    internal val laneMidHi = FloatArray(2)
    internal val laneALo = FloatArray(2)
    internal val laneAHi = FloatArray(2)
    internal val laneBLo = FloatArray(2)
    internal val laneBHi = FloatArray(2)

    internal fun copyLanes(fromLo: FloatArray, fromHi: FloatArray, toLo: FloatArray, toHi: FloatArray, n: Int) {
        for (k in 0 until n) { toLo[k] = fromLo[k]; toHi[k] = fromHi[k] }
    }

    // Einheitskugel als Gitter mit gemeinsamen Eckpunkten (glatte Oberfläche)
    internal val sphereVertCount = (SPHERE_STACKS + 1) * (SPHERE_SLICES + 1)
    internal val sphereUnit = FloatArray(sphereVertCount * 3)
    internal val sphereIdx = IntArray(SPHERE_STACKS * SPHERE_SLICES * 6)
    internal val sphereTmp = FloatArray(sphereVertCount * 6)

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
    // Zustand, den die Zeichenfunktionen in den anderen Dateien benutzen
    internal val spanLo = FloatArray(8)
    internal val spanHi = FloatArray(8)
    internal val zoneFrameA = Frame()
    internal val zoneFrameB = Frame()
    internal val pc = FloatArray(3)
    internal var ballX = 0f
    internal var ballY = 0f
    internal var ballZ = 0f
    internal var ballR = 0.2f
    internal val histS = FloatArray(HISTORY)
    internal val histU = FloatArray(HISTORY)
    internal val histY = FloatArray(HISTORY)
    internal var histHead = 0
    internal var histCount = 0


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
            enterPhase(Phase.PAUSED)
        } else if (phase == Phase.COUNTDOWN || phase == Phase.GAME_OVER) {
            world = newWorld()
            camLevel = 0f
            enterPhase(Phase.READY)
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

    internal fun update(dt: Float) {
        phaseTime += dt
        val touched = Gdx.input.justTouched()
        when (phase) {
            Phase.READY -> if (touched || autoStart) enterPhase(Phase.COUNTDOWN)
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
                    enterPhase(Phase.PLAYING)
                }
            }
            Phase.PLAYING -> {
                // Pause-Knopf oben in der Mitte
                if (touched && inPauseButton()) {
                    enterPhase(Phase.PAUSED)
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
                        enterPhase(Phase.RESUME)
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
                        enterPhase(Phase.RESUME)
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
                    enterPhase(Phase.PLAYING)
                }
            }
            Phase.GAME_OVER -> if ((touched || autoStart) && phaseTime > 0.8f) enterPhase(Phase.COUNTDOWN)
        }
        // Die Musik wird dichter, je schneller die Kugel ist
        music.intensity = if (phase == Phase.PLAYING) {
            ((world.speed - GameWorld.MIN_SPEED) / (GameWorld.MAX_SPEED - GameWorld.MIN_SPEED)).coerceIn(0f, 1f)
        } else {
            0f
        }
    }

    internal fun gainLife() {
        settings.addLives(1)
        lifeFlash = 1.5f
        music.playLife()
    }

    internal fun finishRun() {
        if (world.score > highScore) {
            highScore = world.score
            newRecord = true
            settings.saveHighScore(world.score)
        }
        enterPhase(Phase.GAME_OVER)
    }

    internal var camU = 0f
    internal var resumeAfterCrash = false

    // Knöpfe auf dem Bildschirm (Bildschirmkoordinaten mit y nach oben)
    internal fun touchX() = Gdx.input.x.toFloat()
    internal fun touchY() = Gdx.graphics.height - Gdx.input.y.toFloat()

    internal fun inPauseButton(): Boolean {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        return abs(touchX() - w / 2f) < w * 0.12f && touchY() > h * 0.88f
    }

    internal fun inQuitButton(): Boolean {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        return abs(touchX() - w / 2f) < w * 0.3f && touchY() < h * 0.2f
    }

    internal fun enterPhase(p: Phase) {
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

    internal fun updateCamera(dt: Float) {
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

    internal fun fogged(dist: Float, c: Float, sky: Float): Float {
        var f = ((dist - FOG_START) / (FOG_END - FOG_START)).coerceIn(0f, 1f)
        f *= f
        return c + (sky - c) * f
    }

    internal fun vert(x: Float, y: Float, z: Float, r: Float, g: Float, b: Float) {
        // Farben müssen in 0..1 liegen, sonst laufen sie beim Verpacken in den Nachbarkanal über (grüne Flecken)
        gfx.color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), 1f)
        gfx.vertex(x, y, z)
        vertexCount++
    }

    internal fun ensureRoom(n: Int) {
        if (vertexCount + n > MAX_VERTICES) {
            gfx.end()
            gfx.begin(activeMatrix, GL20.GL_TRIANGLES)
            vertexCount = 0
        }
    }

    internal fun quad(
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

    // Punkt auf der Strecke: seitlicher Abstand u von der Mitte des Samples, dy über der Oberfläche
    internal fun px(sm: Sample, u: Float) = sm.x + sm.rightX * u
    internal fun py(sm: Sample, u: Float, dy: Float) =
        sm.y - (sm.bank + (if (tiltPass) world.track.tiltSlopeAt(sm.s, world.time) else 0f)) * u + dy + layerOff
    internal fun pz(sm: Sample, u: Float) = sm.z + sm.rightZ * u

    /** Waagerechte Fläche zwischen zwei Samples, von u1 bis u2 (je Sample), in der Höhe dy. */
    internal fun flat(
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
    internal fun strip(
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
    internal fun cap(
        sm: Sample, u1: Float, u2: Float, y0: Float, y1: Float,
        r: Float, g: Float, bl: Float,
    ) = quad(
        px(sm, u1), py(sm, u1, y0), pz(sm, u1),
        px(sm, u1), py(sm, u1, y1), pz(sm, u1),
        px(sm, u2), py(sm, u2, y1), pz(sm, u2),
        px(sm, u2), py(sm, u2, y0), pz(sm, u2),
        r, g, bl,
    )

    // ------------------------------------------------------------------ Bahnpunkt (Röhre, Kippbahn)

    internal var tpX = 0f
    internal var tpY = 0f
    internal var tpZ = 0f

    /**
     * Punkt auf der Hauptbahn an der Stelle s (Frame f), seitlich u, h über der Oberfläche; level ist die Höhe der
     * Hauptbahn. In der Röhre liegt der Punkt auf der Röhrenwand, auf der Kippbahn auf der geneigten Fläche.
     * Ergebnis in tpX, tpY, tpZ.
     */
    internal fun trackPoint(f: Frame, s: Float, u: Float, h: Float, level: Float) {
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

    override fun dispose() {
        music.dispose()
        gfx.dispose()
    }
}
