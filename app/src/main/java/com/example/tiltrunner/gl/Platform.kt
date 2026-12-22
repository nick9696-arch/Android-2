package com.example.tiltrunner.gl

/** Steuerung des Spiels. Auf Android liefert sie MotionInput (Neigung und Ruck), in Tests ein Autopilot. */
interface GameControls {
    /** false, wenn kein Beschleunigungssensor da ist (dann springt nur ein Tipp). */
    val hasSensors: Boolean

    /** -1 (links) .. 1 (rechts). */
    fun steer(): Float

    /** true, wenn seit dem letzten Aufruf ein Sprung ausgelöst wurde. */
    fun consumeJump(): Boolean

    /** Aktuelle Haltung als "geradeaus" übernehmen. */
    fun calibrate()
}

/** Speicher für Rekord, Leben und Toneinstellungen. */
interface ScoreStore {
    val highScore: Int
    fun saveHighScore(score: Int)

    /** Leben auf Vorrat. */
    val lives: Int
    fun addLives(n: Int)

    /** Verbraucht ein Leben. false, wenn keins mehr da ist. */
    fun useLife(): Boolean

    /** Ton (Musik und Effekte) an oder aus, wird im Hauptmenü eingestellt. */
    val soundOn: Boolean

    /** Lautstärke der Musik, 0..1 (0,5 = normal). */
    val musicVolume: Float

    /** Lautstärke des Coin-Tons, 0..1 (0,5 = normal). */
    val coinVolume: Float
}
