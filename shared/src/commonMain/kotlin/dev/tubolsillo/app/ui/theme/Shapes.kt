package dev.tubolsillo.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Tokens de forma del sistema (DESIGN.md §4): una escala corta para que los
 * radios no se elijan al azar en cada pantalla.
 */
object TubolsilloShapes {
    /** Chips, sellos y glifos pequeños. */
    val chip = RoundedCornerShape(8.dp)

    /** Teselas de cuenta y teclas. */
    val tile = RoundedCornerShape(12.dp)

    /** Campos de texto y controles. */
    val field = RoundedCornerShape(14.dp)

    /** Tarjetas y grupos. */
    val card = RoundedCornerShape(16.dp)

    /** Hojas y paneles flotantes. */
    val sheet = RoundedCornerShape(28.dp)
}

/** Mapeo de la escala anterior a los roles de forma de Material 3. */
internal val TubolsilloMaterialShapes = Shapes(
    extraSmall = TubolsilloShapes.chip,
    small = TubolsilloShapes.tile,
    medium = TubolsilloShapes.field,
    large = TubolsilloShapes.card,
    extraLarge = TubolsilloShapes.sheet,
)
