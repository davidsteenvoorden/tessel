package dev.david.tessel.core.content

/**
 * How a player looks in a game with others: a shape, a fill and an outline,
 * packed in one Int. Solo play never uses these. The shapes keep the player's
 * round, faceted style and stay clear of every enemy outline.
 */
object Looks {
    val SHAPES = arrayOf("Orb", "Drop", "Capsule", "Clover", "Ring")

    /** Swatches, picked to stay readable on both the light and the dark floor. */
    val SWATCHES = intArrayOf(
        0xFFF4F4F2.toInt(), // Chalk
        0xFF4A4F57.toInt(), // Graphite
        0xFFE5484D.toInt(), // Red
        0xFFF27A1A.toInt(), // Orange
        0xFFF5C518.toInt(), // Yellow
        0xFF8BD43A.toInt(), // Lime
        0xFF2FB463.toInt(), // Green
        0xFF17A398.toInt(), // Teal
        0xFF3AA8F0.toInt(), // Sky
        0xFF3D63DD.toInt(), // Blue
        0xFF8E4EC6.toInt(), // Violet
        0xFFE5539A.toInt(), // Pink
    )
    val SWATCH_NAMES = arrayOf("Chalk", "Graphite", "Red", "Orange", "Yellow", "Lime", "Green", "Teal", "Sky", "Blue", "Violet", "Pink")

    /** Fills handed out by player number until someone picks their own. */
    private val STARTING_FILLS = intArrayOf(8, 3, 5, 11, 4, 10, 7, 2)
    private const val STARTING_OUTLINE = 0

    fun pack(shape: Int, fill: Int, outline: Int) =
        (shape.coerceIn(0, SHAPES.size - 1) shl 16) or (fill.coerceIn(0, SWATCHES.size - 1) shl 8) or outline.coerceIn(0, SWATCHES.size - 1)

    fun shape(look: Int) = (look shr 16 and 0xFF).coerceIn(0, SHAPES.size - 1)
    fun fill(look: Int) = (look shr 8 and 0xFF).coerceIn(0, SWATCHES.size - 1)
    fun outline(look: Int) = (look and 0xFF).coerceIn(0, SWATCHES.size - 1)

    fun starting(player: Int) = pack(0, STARTING_FILLS[player % STARTING_FILLS.size], STARTING_OUTLINE)

    /** A valid look from anything, such as a saved or received value. */
    fun clean(look: Int) = pack(shape(look), fill(look), outline(look))

    /**
     * [wanted], or the nearest look nobody in [taken] has: same shape and
     * outline with the next free fill, then other outlines, then other shapes.
     */
    fun free(wanted: Int, taken: Collection<Int>): Int {
        val w = clean(wanted)
        if (w !in taken) return w
        val s0 = shape(w)
        val f0 = fill(w)
        val o0 = outline(w)
        for (ds in SHAPES.indices) for (dout in SWATCHES.indices) for (df in 1..SWATCHES.size) {
            val c = pack((s0 + ds) % SHAPES.size, (f0 + df) % SWATCHES.size, (o0 + dout) % SWATCHES.size)
            if (c !in taken) return c
        }
        return w
    }
}

/** Where a player is in the lobby, before the game starts. */
object LobbyStatus {
    const val NOT_READY = 0
    const val CUSTOMIZING = 1
    const val READY = 2
}
