package dev.tubolsillo.app.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.ui.theme.TNUM
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import kotlin.math.abs

/**
 * Monto con números tabulares. Usa el signo menos U+2212 en toda la app, igual
 * que el resto de las cifras con signo. [showSign] agrega el `+` explícito;
 * [colorize] pinta según el signo sin agregarlo (DESIGN.md §1). Si el texto ya
 * viene formateado como String, alcanza con aplicar [TNUM] al estilo.
 */
@Composable
fun MoneyText(
    amountMinor: Long,
    currency: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    showSign: Boolean = false,
    colorize: Boolean = false,
    maxLines: Int = 1,
    textAlign: TextAlign? = null,
) {
    val negative = amountMinor < 0
    val sign = when {
        negative -> "−"
        amountMinor > 0 && showSign -> "+"
        else -> ""
    }
    val color = when {
        !colorize -> Color.Unspecified
        negative -> TubolsilloColors.negative
        amountMinor > 0 -> TubolsilloColors.positive
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = sign + MoneyFormatter.formatMinor(abs(amountMinor), currency),
        style = style.copy(fontFeatureSettings = TNUM),
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        textAlign = textAlign,
        modifier = modifier,
    )
}
