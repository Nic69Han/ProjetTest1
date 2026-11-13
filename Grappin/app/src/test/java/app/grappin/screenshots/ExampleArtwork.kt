package app.grappin.screenshots

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.painter.Painter
import kotlin.math.PI
import kotlin.math.sin

/**
 * Original abstract artwork drawn with plain gradients and shapes, so the screenshots need no image files and show
 * nothing that belongs to anybody. An artwork is named "art:<key>"; the key picks a palette and a composition.
 */
object ExampleArtwork {
    private class Palette(val sky: List<Color>, val a: Color, val b: Color, val c: Color)

    private val palettes = mapOf(
        "ocean" to Palette(listOf(Color(0xFF1D2B6B), Color(0xFF2E7FA6)), Color(0xFFFFB547), Color(0xFF6FC5D6), Color(0xFF123A5C)),
        "mix" to Palette(listOf(Color(0xFFFF8A5B), Color(0xFF6B3FA0)), Color(0xFFFFD27A), Color(0xFFFFB3A0), Color(0xFF3C2470)),
        "dunes" to Palette(listOf(Color(0xFFFFD27A), Color(0xFFE8734A)), Color(0xFFFFF1C9), Color(0xFFC85A3A), Color(0xFF8A3B2A)),
        "grid" to Palette(listOf(Color(0xFF0E1220), Color(0xFF2A3B8F)), Color(0xFFFFB547), Color(0xFF6E86F0), Color(0xFF1D2B6B)),
        "aurora" to Palette(listOf(Color(0xFF0B2A2F), Color(0xFF1B6B6B)), Color(0xFF7DF0C0), Color(0xFF4FA8E8), Color(0xFF0E4A55)),
        "peaks" to Palette(listOf(Color(0xFFF6B7C8), Color(0xFF5B5FC7)), Color(0xFFFFF2D8), Color(0xFF3B3F9A), Color(0xFF23266B)),
    )
    private val order = palettes.keys.toList()

    /** The resolver installed as [app.grappin.ui.LocalArtworkResolver]: "art:<key>" strings become painters. */
    fun resolve(model: Any?): Painter? {
        val key = (model as? String)?.takeIf { it.startsWith("art:") }?.removePrefix("art:") ?: return null
        val name = if (key in palettes) key else order[(key.hashCode() and 0x7fffffff) % order.size]
        return Art(name, palettes.getValue(name))
    }

    private class Art(val style: String, val p: Palette) : Painter() {
        override val intrinsicSize: Size = Size.Unspecified

        override fun DrawScope.onDraw() {
            drawRect(Brush.linearGradient(p.sky, Offset(0f, 0f), Offset(size.width * 0.3f, size.height)))
            when (style) {
                "ocean" -> ocean()
                "mix" -> rings()
                "dunes" -> dunes()
                "grid" -> tiles()
                "aurora" -> aurora()
                else -> peaks()
            }
        }

        private fun DrawScope.wave(y: Float, amp: Float, cycles: Float, phase: Float, color: Color) {
            val path = Path().apply {
                moveTo(0f, size.height)
                lineTo(0f, y)
                val steps = 48
                for (i in 0..steps) {
                    val x = size.width * i / steps
                    lineTo(x, y + amp * sin(2 * PI * (cycles * i / steps) + phase).toFloat())
                }
                lineTo(size.width, size.height)
                close()
            }
            drawPath(path, color)
        }

        private fun DrawScope.ocean() {
            val w = size.width; val h = size.height
            drawCircle(Brush.radialGradient(listOf(p.a, p.a.copy(alpha = 0f)), Offset(w * 0.68f, h * 0.52f), w * 0.5f), w * 0.5f, Offset(w * 0.68f, h * 0.52f))
            drawCircle(p.a, w * 0.15f, Offset(w * 0.68f, h * 0.52f))
            wave(h * 0.62f, h * 0.025f, 2f, 0f, p.b.copy(alpha = 0.55f))
            wave(h * 0.72f, h * 0.03f, 2.5f, 1.4f, p.c.copy(alpha = 0.75f))
            wave(h * 0.84f, h * 0.03f, 1.5f, 3f, p.c)
        }

        private fun DrawScope.rings() {
            val w = size.width; val h = size.height
            val c = Offset(w * 0.3f, h * 0.7f)
            for (i in 1..6) drawCircle(p.a.copy(alpha = 0.10f + 0.10f * (6 - i) / 5f), w * 0.16f * i, c, style = Stroke(w * 0.035f))
            drawCircle(p.a, w * 0.1f, c)
            drawCircle(p.b.copy(alpha = 0.45f), w * 0.22f, Offset(w * 0.85f, h * 0.2f))
        }

        private fun DrawScope.dunes() {
            val w = size.width; val h = size.height
            drawCircle(p.a, w * 0.14f, Offset(w * 0.28f, h * 0.3f))
            wave(h * 0.55f, h * 0.06f, 1f, 0.6f, p.b.copy(alpha = 0.7f))
            wave(h * 0.7f, h * 0.07f, 1.2f, 2.4f, p.b)
            wave(h * 0.86f, h * 0.05f, 0.8f, 4.2f, p.c)
        }

        private fun DrawScope.tiles() {
            val w = size.width
            val n = 4
            val cell = w / n
            for (r in 0 until n) for (c in 0 until n) {
                val on = (r * 3 + c * 5) % 4
                if (on == 0) continue
                val color = when (on) { 1 -> p.a; 2 -> p.b.copy(alpha = 0.8f); else -> p.c }
                rotate(if (on == 2) 45f else 0f, Offset(cell * (c + 0.5f), cell * (r + 0.5f))) {
                    drawRoundRect(color, Offset(cell * c + cell * 0.16f, cell * r + cell * 0.16f), Size(cell * 0.68f, cell * 0.68f), androidx.compose.ui.geometry.CornerRadius(cell * 0.12f))
                }
            }
        }

        private fun DrawScope.aurora() {
            val w = size.width; val h = size.height
            for ((i, col) in listOf(p.a, p.b, p.c).withIndex()) {
                val c = Offset(w * (0.25f + 0.25f * i), h * (0.35f + 0.18f * i))
                drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.75f), col.copy(alpha = 0f)), c, w * 0.55f), w * 0.55f, c)
            }
            wave(h * 0.9f, h * 0.02f, 2f, 0f, Color(0xFF06181C))
        }

        private fun DrawScope.peaks() {
            val w = size.width; val h = size.height
            drawCircle(p.a, w * 0.12f, Offset(w * 0.72f, h * 0.28f))
            fun mountain(x: Float, base: Float, width: Float, height: Float, color: Color) {
                val path = Path().apply { moveTo(x - width / 2, base); lineTo(x, base - height); lineTo(x + width / 2, base); close() }
                drawPath(path, color)
            }
            mountain(w * 0.3f, h * 0.9f, w * 0.95f, h * 0.55f, p.b)
            mountain(w * 0.72f, h * 0.9f, w * 0.8f, h * 0.4f, p.c.copy(alpha = 0.9f))
            drawRect(p.c, Offset(0f, h * 0.88f), Size(w, h * 0.12f))
        }
    }
}
