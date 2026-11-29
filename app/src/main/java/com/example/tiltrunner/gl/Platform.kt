package com.example.tiltrunner.gl

/** Steuerung des Spiels. Auf Android liefert sie MotionInput (Neigung und Ruck), in Tests ein Autopilot. */
interface GameControls {
    /** false, wenn kein Beschleunigungssensor da ist (dann springt nur ein Tipp). */
    val hasSensors: Boolean

    /** -1 (links) .. 1 (rechts). */
    fun steer(): Float

    /** -1 .. 1, nur positive Werte beschleunigen. */
    fun throttle(): Float

    /** true, wenn seit dem letzten Aufruf ein Sprung ausgelöst wurde. */
    fun consumeJump(): Boolean

    /** Aktuelle Haltung als "geradeaus" übernehmen. */
    fun calibrate()
}

/** Speicher für den Rekord und das Münzkonto. */
interface ScoreStore {
    val highScore: Int
    fun saveHighScore(score: Int)

    /** Gesammelte Coins aus allen Läufen. */
    val coins: Int
    fun addCoins(n: Int)

    /** Bezahlt mit Coins vom Konto. false, wenn nicht genug da sind. */
    fun spendCoins(n: Int): Boolean
}
