package dev.tubolsillo.app.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import dev.tubolsillo.app.core.money.AmountValidation

/**
 * Campo de monto con teclado decimal y validación opcional. Usa el mismo
 * estilo que los demás campos de la app; para enteros (meses, día del cobro)
 * se cambia [keyboardType] a [KeyboardType.Number].
 */
@Composable
fun AmountField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    currencyCode: String? = null,
    keyboardType: KeyboardType = KeyboardType.Decimal,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
    isError: Boolean = false,
    supportingText: String? = null,
    enabled: Boolean = true,
    textStyle: TextStyle = LocalTextStyle.current,
) {
    val amountError = if (currencyCode != null && value.isNotBlank()) {
        if (AmountValidation.parsePositive(value, currencyCode) == null) {
            "Escribe un monto mayor que cero."
        } else {
            null
        }
    } else {
        null
    }
    val support = supportingText ?: amountError
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        textStyle = textStyle,
        isError = isError || amountError != null,
        supportingText = if (support != null) {
            { Text(support) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction,
        ),
        keyboardActions = KeyboardActions(
            onNext = { onImeAction() },
            onDone = { onImeAction() },
        ),
        modifier = modifier.fillMaxWidth(),
    )
}
