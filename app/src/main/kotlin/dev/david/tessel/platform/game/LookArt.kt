package dev.david.tessel.platform.game

import android.graphics.Path
import android.graphics.RectF
import dev.david.tessel.core.content.Looks

/**
 * The player shapes of [Looks], built once at [PATH_UNIT] radius around the
 * origin: each body, and its lit upper-left facet cut from the same body.
 * Shared by the game and the lobby so a look is the same everywhere.
 */
object LookArt {
    val bodies = Array(Looks.SHAPES.size) { Path() }
    val facets = Array(Looks.SHAPES.size) { Path() }

    init {
        val u = PATH_UNIT
        // Orb.
        bodies[0].addCircle(0f, 0f, u, Path.Direction.CW)
        // Drop: a round body with a short point on top.
        bodies[1].apply {
            addCircle(0f, 0.16f * u, 0.86f * u, Path.Direction.CW)
            val tip = Path().apply {
                moveTo(0f, -1.18f * u)
                lineTo(0.62f * u, -0.24f * u)
                lineTo(-0.62f * u, -0.24f * u)
                close()
            }
            op(tip, Path.Op.UNION)
        }
        // Capsule: a short, wide pill.
        bodies[2].addRoundRect(RectF(-1.08f * u, -0.7f * u, 1.08f * u, 0.7f * u), 0.7f * u, 0.7f * u, Path.Direction.CW)
        // Clover: three round lobes.
        bodies[3].apply {
            for (deg in intArrayOf(-90, 30, 150)) {
                val a = Math.toRadians(deg.toDouble())
                val lobe = Path().apply { addCircle((Math.cos(a) * 0.46 * u).toFloat(), (Math.sin(a) * 0.46 * u).toFloat(), 0.58f * u, Path.Direction.CW) }
                op(lobe, Path.Op.UNION)
            }
        }
        // Ring: a disc with a hole.
        bodies[4].apply {
            addCircle(0f, 0f, u, Path.Direction.CW)
            op(Path().apply { addCircle(0f, 0f, 0.44f * u, Path.Direction.CW) }, Path.Op.DIFFERENCE)
        }
        // The lit facet: the upper-left wedge of each body, the same cut as the player's own.
        val wedge = Path().apply {
            moveTo(0f, 0f)
            lineTo(-1.6f * u, 0.9f * u)
            lineTo(-1.6f * u, -1.6f * u)
            lineTo(0.9f * u, -1.6f * u)
            close()
        }
        for (k in bodies.indices) facets[k].op(bodies[k], wedge, Path.Op.INTERSECT)
    }
}
