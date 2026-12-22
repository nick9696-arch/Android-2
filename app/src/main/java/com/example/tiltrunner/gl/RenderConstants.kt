package com.example.tiltrunner.gl

import com.example.tiltrunner.game.GameWorld

// Maße und Farben der Darstellung.

internal const val FOV = 67f
internal const val MAX_VERTICES = 40000
internal const val COUNTDOWN_SECONDS = 2.5f
internal const val SHIELD_RADIUS = 0.75f
internal const val RESUME_SECONDS = 3.8f // 0,8 s Absturz zeigen, dann 3-2-1
internal const val RESUME_CRASH_SHOW = 0.8f
internal const val COINS_PER_LIFE = 1000
internal const val MUSIC_BUILD_DISTANCE = 2500f // nach so vielen Metern spielt die Musik mit allen Stimmen

internal const val CAM_BACK = 7f
internal const val CAM_AHEAD = 6f
internal const val CAM_HEIGHT = 3.4f
internal const val CAM_FOLLOW_FROM = 2.2f
internal const val HEADING_LOOKAHEAD = 7f
internal const val RONDELL_CAM_BACK = 4.5f
internal const val RONDELL_CAM_AHEAD = 0.5f
internal const val RONDELL_CAM_HEIGHT = 6.5f
internal const val VIEW_BEHIND = 15f
internal const val VIEW_AHEAD = 150f
internal const val NEAR_DETAIL = 45f
internal const val FOG_START = 60f
internal const val FOG_END = 150f

internal const val THICKNESS = 0.6f
internal const val MIN_PIECE = 0.02f
internal const val RIM_W = 0.14f
internal const val GAP_EDGE_W = 0.22f
internal const val RIM_H = 0.22f
internal const val BALL_R = GameWorld.BALL_RADIUS
internal const val COIN_R = 0.38f
internal const val STARS = 220
internal const val TRAIL_LEN = 22f // Länge der Lichtwand in Metern
internal const val TUBE_SEGMENTS = 24
internal const val TUBE_RING_SPACING = 4f
internal const val TRAIL_H = 0.5f // Höhe der Lichtwand
internal const val TRAIL_EDGE = 0.06f
internal const val TRAIL_FLOOR_W = 0.28f
internal const val GRID_DEPTH = 45f
internal const val GRID_SPACING = 12f
internal const val GRID_RANGE = 240f
internal const val GRID_SEGMENT = 30f
internal const val GRID_LINE_W = 0.45f
internal const val TRAIL_LIFT = 0.01f
internal const val HISTORY = 256
internal const val COIN_THICKNESS = 0.09f
internal const val COIN_SEGMENTS = 24

internal const val SPHERE_STACKS = 24
internal const val SPHERE_SLICES = 48

// Himmel und Nebel: dunkelblau oben, violetter Horizont
internal const val SKY_TOP_R = 0.01f
internal const val SKY_TOP_G = 0.02f
internal const val SKY_TOP_B = 0.08f
internal const val HOR_R = 0.14f
internal const val HOR_G = 0.09f
internal const val HOR_B = 0.30f

// Lichtrichtung (normiert): von oben rechts hinten
internal const val LIGHT_X = 0.3f
internal const val LIGHT_Y = 0.85f
internal const val LIGHT_Z = -0.43f
