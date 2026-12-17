package dev.tubolsillo.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.domain.usecase.ExchangeGapSummary
import dev.tubolsillo.app.ui.components.GroupedGroup
import dev.tubolsillo.app.ui.components.HeaderAction
import dev.tubolsillo.app.ui.components.IOSScreen
import dev.tubolsillo.app.ui.components.PrimaryButton
import dev.tubolsillo.app.ui.components.SecondaryButton
import dev.tubolsillo.app.ui.components.charts.TrendChart
import dev.tubolsillo.app.ui.components.dayMonthLabel
import dev.tubolsillo.app.ui.components.rateAsOfLabel
import dev.tubolsillo.app.ui.theme.TNUM
import org.koin.compose.viewmodel.koinViewModel

/** Símbolo de la divisa que define la fuente. */
private fun sourceSymbol(source: String): String = when (source) {
    "EUR_BCV" -> "€"
    "P2P" -> "1 USDT"
    else -> "$ 1"
}

private fun sourceLabel(source: String): String = when (source) {
    "EUR_BCV" -> "Euro (BCV)"
    "P2P" -> "Tasa USDT (prom. venta 100)"
    "MANUAL" -> "Manual"
    else -> "BCV oficial"
}

/**
 * Editor de la tasa VES + monitor de brecha cambiaria BCV vs USDT +
 * calculadora rápida de conversión para Pago Móvil.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RatesScreen(
    onBack: () -> Unit,
    viewModel: RatesViewModel = koinViewModel(),
) {
    val vesPerDollar by viewModel.vesPerDollar.collectAsState()
    val rateSource by viewModel.rateSource.collectAsState()
    val status by viewModel.status.collectAsState()
    val statusError by viewModel.statusError.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val lastFetch by viewModel.lastFetch.collectAsState()
    val lastResult by viewModel.lastResult.collectAsState()
    val offerManual by viewModel.offerManual.collectAsState()
    val exchangeGap by viewModel.exchangeGap.collectAsState()
    var rateText by remember { mutableStateOf("") }
    var dropdownOpen by remember { mutableStateOf(false) }

    // Calculadora rápida
    var calcAmountText by remember { mutableStateOf("20") }
    var calcUnit by remember { mutableStateOf("USD_BCV") } // USD_BCV | EUR_BCV | USDT | VES
    var copiedMsg by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current

    val bcvUsd = lastFetch?.bcv_usd_bs ?: vesPerDollar
    val bcvEur = lastFetch?.bcv_eur_bs ?: (bcvUsd * 1.08)
    val p2pUsdt = lastFetch?.p2p_usdt_ves ?: vesPerDollar
    val spreadPct = if (bcvUsd > 0 && p2pUsdt > 0) ((p2pUsdt - bcvUsd) / bcvUsd) * 100.0 else 0.0

    IOSScreen(
        title = "Tasas y calculadora",
        onBack = onBack,
        actions = {
            if (!busy && rateSource != "MANUAL") {
                HeaderAction("Actualizar") { viewModel.refresh() }
            }
        },
    ) {
        item(key = "rates-content") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Text(
                    text = "Tasa activa: " + MoneyFormatter.formatMinor(
                        (vesPerDollar * 100).toLong(), "VES",
                    ) + " por " + sourceSymbol(rateSource) + "  ·  " + sourceLabel(rateSource),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )

            // Tarjeta de referencia y brecha cambiaria
            lastFetch?.let { dto ->
                Spacer(Modifier.height(14.dp))
                GroupedGroup {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RateRow(
                            label = "BCV Dólar ($)",
                            value = fmt(dto.bcv_usd_bs),
                            caption = lastResult?.let {
                                "BCV · " + rateAsOfLabel(it.bcvEffectiveAt, it.bcvStale, it.bcvFromCache)
                            },
                        )
                        RateRow(
                            label = "BCV Euro (€)",
                            value = fmt(dto.bcv_eur_bs),
                            caption = lastResult?.let {
                                "BCV · " + rateAsOfLabel(it.bcvEffectiveAt, it.bcvStale, it.bcvFromCache)
                            },
                        )
                        RateRow(
                            label = "Binance P2P (1 USDT)",
                            value = fmt(dto.p2p_usdt_ves),
                            caption = lastResult?.let {
                                "Paralelo · " + rateAsOfLabel(it.p2pEffectiveAt, it.p2pStale, it.p2pFromCache)
                            },
                        )
                        if (dto.bcv_usd_bs != null && dto.p2p_usdt_ves != null && dto.bcv_usd_bs > 0) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            )
                            val currentGap = exchangeGap.current?.percent ?: spreadPct
                            val usdtFor100Bcv = 100.0 * dto.bcv_usd_bs / dto.p2p_usdt_ves
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Brecha BCV vs USDT",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.padding(start = 8.dp))
                                Text(
                                    text = signedPercent(currentGap) +
                                        "  ($100 BCV = ${decimal2(usdtFor100Bcv)} USDT)",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFeatureSettings = TNUM,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.widthIn(max = 170.dp),
                                )
                            }
                            exchangeGap.change7Days?.let { change ->
                                Text(
                                    text = "Variación en 7 días: ${signedPoints(change)}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            exchangeGap.change30Days?.let { change ->
                                Text(
                                    text = "Variación en 30 días: ${signedPoints(change)}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (exchangeGap.series.size >= 2) {
                                Spacer(Modifier.height(4.dp))
                                TrendChart(
                                    values = exchangeGap.series.map { it.percent },
                                    xLabels = gapLabels(exchangeGap),
                                    chartHeight = 72.dp,
                                    semanticsValueFormatter = { signedPercent(it) },
                                )
                            }
                        }
                    }
                }
            }

            // --- Calculadora rápida de Pago Móvil / Divisas ---
            Text(
                text = "CALCULADORA RÁPIDA (PAGO MÓVIL / BRECHA)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.2.sp,
                modifier = Modifier.padding(top = 18.dp, bottom = 8.dp),
            )
            GroupedGroup {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        listOf(
                            "USD_BCV" to "$ BCV",
                            "EUR_BCV" to "€ BCV",
                            "USDT" to "USDT",
                            "VES" to "Bs",
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = calcUnit == key,
                                onClick = { calcUnit = key },
                                label = { Text(label) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = calcAmountText,
                        onValueChange = { calcAmountText = it },
                        label = { Text("Monto a convertir") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val inputMinor = AmountNormalizer.parseMinor(calcAmountText, "USD") ?: 0L
                    val inputMajor = inputMinor / 100.0
                    val totalVes = when (calcUnit) {
                        "USD_BCV" -> inputMajor * bcvUsd
                        "EUR_BCV" -> inputMajor * bcvEur
                        "USDT" -> inputMajor * p2pUsdt
                        else -> inputMajor
                    }
                    val equivUsdBcv = if (bcvUsd > 0) totalVes / bcvUsd else 0.0
                    val equivUsdt = if (p2pUsdt > 0) totalVes / p2pUsdt else 0.0
                    val vesMinor = kotlin.math.round(totalVes * 100.0).toLong()
                    val plainVesForCopy = run {
                        val whole = vesMinor / 100
                        val cents = kotlin.math.abs(vesMinor % 100)
                        "$whole,${cents.toString().padStart(2, '0')}"
                    }

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Monto en Bolívares",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = MoneyFormatter.formatMinor(vesMinor, "VES"),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFeatureSettings = TNUM,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(plainVesForCopy))
                                copiedMsg = "Copiado: $plainVesForCopy Bs"
                            },
                            modifier = Modifier.align(Alignment.End),
                        ) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 4.dp),
                            )
                            Text("Copiar Bs", maxLines = 1)
                        }
                    }
                    Text(
                        text = "Equivale a " + MoneyFormatter.formatUsd(equivUsdBcv) + " (BCV)  ·  " +
                            MoneyFormatter.formatUsd(equivUsdt).replace("$", "") + " USDT (P2P)",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = TNUM),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (equivUsdBcv > equivUsdt && equivUsdt > 0) {
                        val savedUsd = equivUsdBcv - equivUsdt
                        Text(
                            text = "Pagando en Bs con USDT te ahorras " + MoneyFormatter.formatUsd(savedUsd),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFeatureSettings = TNUM,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    copiedMsg?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // --- Dropdown de fuente + botón actualizar ---
            Text(
                text = "FUENTE DE LA TASA PARA PATRIMONIO",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.2.sp,
                modifier = Modifier.padding(top = 18.dp, bottom = 8.dp),
            )
            ExposedDropdownMenuBox(
                expanded = dropdownOpen,
                onExpandedChange = { dropdownOpen = it },
            ) {
                OutlinedTextField(
                    value = sourceLabel(rateSource),
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = dropdownOpen) },
                    singleLine = true,
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth(),
                )
                ExposedDropdownMenu(
                    expanded = dropdownOpen,
                    onDismissRequest = { dropdownOpen = false },
                ) {
                    listOf("BCV", "EUR_BCV", "P2P", "MANUAL").forEach { src ->
                        DropdownMenuItem(
                            text = { Text(sourceLabel(src)) },
                            onClick = {
                                viewModel.selectSource(src)
                                dropdownOpen = false
                            },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrimaryButton(
                    onClick = { viewModel.refresh() },
                    enabled = !busy && rateSource != "MANUAL",
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Actualizar", modifier = Modifier.padding(end = 6.dp))
                    Text("Actualizar tasa")
                }
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(start = 12.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }
            if (rateSource == "MANUAL") {
                Text(
                    text = "Con fuente Manual el botón queda desactivado: define la tasa abajo.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            status?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (statusError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (offerManual) {
                TextButton(
                    onClick = { viewModel.selectSource("MANUAL") },
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text("Fijar una tasa manual")
                }
            }

            // --- Manual ---
            Text(
                text = "O MANUAL",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.2.sp,
                modifier = Modifier.padding(top = 18.dp, bottom = 6.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = rateText,
                    onValueChange = { rateText = it },
                    label = { Text("Nueva tasa (Bs. por $)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                SecondaryButton(
                    enabled = rateText.isNotBlank(),
                    onClick = { viewModel.saveVesRate(rateText); rateText = "" },
                    modifier = Modifier.padding(start = 8.dp),
                ) { Text("Guardar") }
            }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private fun fmt(v: Double?): String =
    v?.let { MoneyFormatter.formatMinor((it * 100).toLong(), "VES") } ?: "—"

@Composable
private fun RateRow(label: String, value: String, caption: String?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            caption?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFeatureSettings = TNUM,
                fontWeight = FontWeight.SemiBold,
            ),
            modifier = Modifier
                .padding(start = 8.dp)
                .widthIn(max = 130.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
    }
}

/** Etiquetas del mini gráfico: primer día, mitad y hoy. */
private fun gapLabels(gap: ExchangeGapSummary): List<String> {
    if (gap.series.isEmpty()) return emptyList()
    val first = gap.series.first()
    val middle = gap.series[gap.series.size / 2]
    val last = gap.series.last()
    return listOf(first, middle, last)
        .distinctBy { it.date }
        .map { dayMonthLabel(it.date) }
}

/** "34,2 %" con coma decimal y signo solo si es negativo. */
private fun signedPercent(value: Double): String {
    val sign = if (value < -0.05) "−" else ""
    return sign + decimal1(kotlin.math.abs(value)) + " %"
}

/** "+2,1 puntos" / "−1,4 puntos". */
private fun signedPoints(value: Double): String {
    val sign = if (value < 0) "−" else "+"
    return sign + decimal1(kotlin.math.abs(value)) + " puntos"
}

private fun decimal1(value: Double): String {
    val scaled = kotlin.math.round(value * 10.0).toLong()
    return (scaled / 10).toString() + "," + kotlin.math.abs(scaled % 10).toString()
}

/** Dos decimales con coma: "71,43". */
private fun decimal2(value: Double): String {
    val scaled = kotlin.math.round(value * 100.0).toLong()
    val cents = kotlin.math.abs(scaled % 100).toString().padStart(2, '0')
    return (scaled / 100).toString() + "," + cents
}
