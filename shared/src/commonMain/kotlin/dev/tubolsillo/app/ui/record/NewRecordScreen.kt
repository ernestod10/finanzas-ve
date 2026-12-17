package dev.tubolsillo.app.ui.record

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tubolsillo.app.core.money.AmountNormalizer
import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.MinorText
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.RecordDraft
import dev.tubolsillo.app.domain.usecase.BankMatchCandidate
import dev.tubolsillo.app.ui.TestTags
import dev.tubolsillo.app.ui.components.AmountDisplay
import dev.tubolsillo.app.ui.components.AmountKeypad
import dev.tubolsillo.app.ui.components.LocalSnackbar
import dev.tubolsillo.app.ui.components.MoneyText
import dev.tubolsillo.app.ui.components.dayLabel
import dev.tubolsillo.app.ui.components.formatDate
import dev.tubolsillo.app.ui.dashboard.AddAccountDialog
import dev.tubolsillo.app.ui.dashboard.DashboardViewModel
import dev.tubolsillo.app.ui.review.EntryDraftHolder
import dev.tubolsillo.app.ui.theme.TubolsilloColors
import dev.tubolsillo.app.ui.theme.TubolsilloShapes
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.abs

/**
 * Nuevo registro a pantalla completa, como en la referencia: tipo, monto con
 * teclado propio, cuenta, categoría, fecha y descripción.
 *
 * Guarda con `DashboardViewModel.addManualTransaction`, que ya conoce el
 * agendado de cuotas de Cashea; la captura automática no interviene.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewRecordScreen(
    initialIncome: Boolean,
    onDone: () -> Unit,
    initialScan: Boolean = false,
    repeatLast: Boolean = false,
    viewModel: DashboardViewModel = koinViewModel(),
) {
    val dashboard by viewModel.dashboard.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val accounts = dashboard?.accounts ?: emptyList()
    val lastManualExpense by viewModel.lastManualExpense.collectAsState()

    // Si venimos de la cola de revisión, el formulario arranca con lo que el
    // modelo leyó; el usuario lo corrige y confirma.
    val draftHolder: EntryDraftHolder = koinInject()
    val draft = remember { draftHolder.take() }
    val settings: dev.tubolsillo.app.domain.repo.SettingsRepository = koinInject()

    // 0 = gasto, 1 = ingreso, 2 = transferencia entre cuentas propias.
    var recordType by rememberSaveable {
        mutableStateOf(if (draft?.let { !it.income } ?: !initialIncome) 0 else 1)
    }
    val isExpense = recordType == 0
    val isTransfer = recordType == 2
    var amountText by rememberSaveable { mutableStateOf(draft?.amount ?: "") }
    var amountInText by rememberSaveable { mutableStateOf("") }
    var accountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var transferToAccountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var categoryId by rememberSaveable { mutableStateOf(draft?.categoryId) }
    var description by rememberSaveable { mutableStateOf(draft?.description ?: "") }
    var occurredAt by rememberSaveable { mutableStateOf(nowMillis()) }
    var casheaEnabled by rememberSaveable { mutableStateOf(false) }
    var casheaInstallments by rememberSaveable { mutableStateOf(3) }
    // 0 = cerrado, 1 = elegir origen, 2 = elegir destino.
    var accountTarget by remember { mutableStateOf(0) }
    var showAddAccount by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    var showDate by remember { mutableStateOf(false) }
    var describeText by rememberSaveable { mutableStateOf("") }
    var recentCategoryIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var recentsRefreshKey by remember { mutableIntStateOf(0) }
    var draftRecovered by remember { mutableStateOf(false) }
    var draftLoadDone by remember { mutableStateOf(false) }
    var pendingAccountId by remember { mutableStateOf<Long?>(null) }
    var pendingToAccountId by remember { mutableStateOf<Long?>(null) }
    var repeatApplied by remember { mutableStateOf(false) }

    var scanError by remember { mutableStateOf<String?>(null) }
    val snackbar = LocalSnackbar.current
    val rates by viewModel.rates.collectAsState()

    // Instantánea inicial para saber si hay cambios sin guardar.
    var initialAmount by remember { mutableStateOf(amountText) }
    var initialAmountIn by remember { mutableStateOf(amountInText) }
    var initialDescription by remember { mutableStateOf(description) }
    var initialRecordType by remember { mutableStateOf(recordType) }
    var initialCategoryId by remember { mutableStateOf(categoryId) }
    var initialAccountId by remember { mutableStateOf(accountId) }
    var initialToAccountId by remember { mutableStateOf(transferToAccountId) }
    var initialOccurredAt by remember { mutableStateOf(occurredAt) }
    val dirty = amountText != initialAmount || amountInText != initialAmountIn ||
        description != initialDescription || recordType != initialRecordType ||
        categoryId != initialCategoryId || accountId != initialAccountId ||
        transferToAccountId != initialToAccountId || occurredAt != initialOccurredAt
    var confirmDiscard by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var lastSaveCloseAfter by remember { mutableStateOf(true) }
    var pendingMatches by remember { mutableStateOf<List<BankMatchCandidate>>(emptyList()) }
    var pendingManualId by remember { mutableStateOf<Long?>(null) }
    var pendingCloseAfter by remember { mutableStateOf(true) }
    var selectedBankId by remember { mutableStateOf<Long?>(null) }
    var combining by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    val interpreted by viewModel.interpreted.collectAsState()
    val interpreting by viewModel.interpreting.collectAsState()
    val analyzerAvailability by viewModel.analyzerAvailability.collectAsState()

    // "gasté 20 en taxi ayer" → precarga monto, descripción, tipo, fecha y categoría.
    androidx.compose.runtime.LaunchedEffect(interpreted) {
        interpreted?.let { reading ->
            reading.amount?.let { value ->
                amountText = if (value == value.toLong().toDouble()) value.toLong().toString()
                else value.toString()
            }
            reading.merchant?.takeIf { it.isNotBlank() }?.let { description = it }
            reading.kind?.let { kind ->
                if (kind.contains("income", true) || kind.contains("credit", true)) {
                    recordType = 1
                } else if (kind.contains("expense", true) || kind.contains("purchase", true)) {
                    recordType = 0
                }
            }
            reading.dayOffset?.let { offset -> occurredAt = nowMillis() + offset * DAY_MS }
            reading.category?.let { name ->
                categoryId = categories.firstOrNull { it.name.equals(name, true) }?.id
            }
            viewModel.clearInterpreted()
        }
    }

    val account = accounts.firstOrNull { it.id == (accountId ?: accounts.firstOrNull()?.id) }
    val toAccount = accounts.firstOrNull { it.id == transferToAccountId && it.id != account?.id }
    val currency = account?.currency ?: "USD"
    val amountMinor = AmountNormalizer.parseMinor(amountText, currency)
    val differentCurrencies = isTransfer && account != null && toAccount != null &&
        !account.currency.equals(toAccount.currency, ignoreCase = true)
    val amountInMinor = if (differentCurrencies) {
        toAccount?.let { AmountNormalizer.parseMinor(amountInText, it.currency) }
    } else {
        amountMinor
    }
    // Escaneo de factura: OCR en el teléfono. Primero se precarga con las
    // reglas (funciona sin IA) y después el modelo refina si está disponible.
    val scanReceipt = dev.tubolsillo.app.core.platform.rememberReceiptScanner { text, error ->
        scanError = error
        if (!text.isNullOrBlank()) {
            val parsed = dev.tubolsillo.app.domain.receipts.ReceiptParser.parse(text, currency)
            parsed.totalMinor?.let { minor ->
                val value = minor / 100.0
                amountText = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
            }
            parsed.merchant?.let { description = it }
            parsed.occurredAt?.let { occurredAt = it }
            viewModel.analyzeReceipt(text)
        }
    }

    // Desde el menú del "+", la opción Factura entra directo al escáner.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (initialScan) scanReceipt()
    }

    val canSave = when {
        account == null -> false
        isTransfer -> toAccount != null && account.id != toAccount.id &&
            amountMinor != null && abs(amountMinor) > 0L &&
            (!differentCurrencies || (amountInMinor != null && abs(amountInMinor) > 0L))
        else -> amountMinor != null && amountMinor != 0L
    }
    val isBnpl = !isTransfer && account?.let {
        dev.tubolsillo.app.domain.model.AccountKind.fromKey(it.kind) ==
            dev.tubolsillo.app.domain.model.AccountKind.BNPL
    } == true

    // Cuenta inicial: la última usada para esta dirección; si no hay, la
    // primera que no sea de deuda (antes abría en Cashea por orden de lista).
    androidx.compose.runtime.LaunchedEffect(accounts, isExpense, accountId) {
        if (accountId == null && accounts.isNotEmpty()) {
            val saved = settings.lastAccountId(isExpense)
            val chosen = accounts.firstOrNull { it.id == saved }?.id
                ?: accounts.firstOrNull {
                    !dev.tubolsillo.app.domain.model.AccountKind.fromKey(it.kind).isDebt
                }?.id
                ?: accounts.first().id
            accountId = chosen
            initialAccountId = chosen
        }
    }

    // Destino por defecto: la primera cuenta distinta de la de origen.
    androidx.compose.runtime.LaunchedEffect(accounts, isTransfer, account?.id, transferToAccountId) {
        if (isTransfer && transferToAccountId == null) {
            val chosen = accounts.firstOrNull { it.id != account?.id }?.id
            transferToAccountId = chosen
            initialToAccountId = chosen
        }
    }

    // Borrador guardado por tipo: se recupera al abrir (salvo si el alta viene
    // de revisión, factura, escáner o "Repetir último gasto").
    val draftRestoreAttempted = remember { mutableSetOf<String>() }
    androidx.compose.runtime.LaunchedEffect(recordType, repeatLast) {
        if (repeatLast || draft != null || initialScan) {
            draftLoadDone = true
            return@LaunchedEffect
        }
        val kind = RecordDraft.kindOf(isTransfer, recordType == 1)
        if (!draftRestoreAttempted.add(kind)) return@LaunchedEffect
        if (amountText.isNotBlank() || amountInText.isNotBlank() || description.isNotBlank()) {
            draftLoadDone = true
            return@LaunchedEffect
        }
        val loaded = settings.loadRecordDraft(kind)
        if (loaded != null) {
            val loadedType = if (loaded.isTransfer) 2 else if (loaded.income) 1 else 0
            recordType = loadedType
            amountText = loaded.amountText
            amountInText = loaded.amountInText
            description = loaded.description
            categoryId = loaded.categoryId
            occurredAt = loaded.occurredAt ?: occurredAt
            initialRecordType = loadedType
            initialAmount = loaded.amountText
            initialAmountIn = loaded.amountInText
            initialDescription = loaded.description
            initialCategoryId = loaded.categoryId
            initialOccurredAt = occurredAt
            pendingAccountId = loaded.accountId
            pendingToAccountId = if (loaded.isTransfer) loaded.toAccountId else null
            draftRecovered = true
        } else {
            draftRecovered = false
        }
        draftLoadDone = true
    }

    // "Repetir último gasto": precarga la última transacción manual de gasto
    // con fecha de hoy.
    androidx.compose.runtime.LaunchedEffect(repeatLast, lastManualExpense) {
        if (!repeatLast || repeatApplied) return@LaunchedEffect
        val last = lastManualExpense ?: return@LaunchedEffect
        repeatApplied = true
        recordType = 0
        val txCurrency = Currency.of(last.currency)
        amountText = MinorText.of(abs(last.amountMinor), txCurrency)
        description = last.description
        categoryId = last.categoryId
        occurredAt = nowMillis()
        initialRecordType = 0
        initialAmount = amountText
        initialDescription = description
        initialCategoryId = last.categoryId
        initialOccurredAt = occurredAt
        pendingAccountId = last.accountId
        draftRecovered = false
    }

    // Resuelve las cuentas del borrador o del último gasto cuando ya cargaron.
    androidx.compose.runtime.LaunchedEffect(accounts, pendingAccountId, pendingToAccountId) {
        if (accounts.isEmpty()) return@LaunchedEffect
        pendingAccountId?.let { wanted ->
            pendingAccountId = null
            if (accounts.any { it.id == wanted }) {
                accountId = wanted
                initialAccountId = wanted
            }
        }
        pendingToAccountId?.let { wanted ->
            pendingToAccountId = null
            if (accounts.any { it.id == wanted } && wanted != accountId) {
                transferToAccountId = wanted
                initialToAccountId = wanted
            }
        }
    }

    // Categorías recientes del tipo actual; si no hay categoría elegida se
    // preselecciona la última usada.
    androidx.compose.runtime.LaunchedEffect(
        categories,
        isExpense,
        isTransfer,
        draftLoadDone,
        recentsRefreshKey,
    ) {
        if (isTransfer) return@LaunchedEffect
        val ids = settings.recentCategoryIds(isExpense)
        recentCategoryIds = ids
        if (!draftLoadDone) return@LaunchedEffect
        if (!repeatLast && categoryId == null) {
            val lastExisting = ids.firstNotNullOfOrNull { id ->
                categories.firstOrNull { it.id == id }?.id
            }
            if (lastExisting != null) {
                categoryId = lastExisting
                initialCategoryId = lastExisting
            }
        }
    }

    // Si las monedas difieren, el monto de entrada se prellena con la tasa
    // vigente. El usuario puede corregirlo y la tasa implícita se recalcula.
    androidx.compose.runtime.LaunchedEffect(isTransfer, account?.id, toAccount?.id, amountText, rates) {
        if (!isTransfer || account == null || toAccount == null ||
            account.currency.equals(toAccount.currency, ignoreCase = true)
        ) {
            amountInText = ""
            return@LaunchedEffect
        }
        val out = AmountNormalizer.parseMinor(amountText, account.currency)
        amountInText = if (out != null && out > 0L) {
            TransferPreview.convertMinor(
                amountMinor = out,
                from = Currency.of(account.currency),
                to = Currency.of(toAccount.currency),
                rates = rates,
            )?.let { MinorText.of(it, Currency.of(toAccount.currency)) } ?: ""
        } else {
            ""
        }
    }

    val fallbackDescription = categories.firstOrNull { it.id == categoryId }?.name
        ?: when {
            isTransfer -> "Transferencia"
            isExpense -> "Gasto"
            else -> "Ingreso"
        }
    val effectiveDescription = description.trim().ifBlank { fallbackDescription }
    val recentCategories = recentCategoryIds
        .mapNotNull { id -> categories.firstOrNull { it.id == id } }
        .distinctBy { it.id }
        .take(4)

    val noConversionRate = isTransfer && differentCurrencies && account != null && toAccount != null &&
        amountMinor != null && abs(amountMinor) > 0L &&
        TransferPreview.convertMinor(
            amountMinor = abs(amountMinor),
            from = Currency.of(account.currency),
            to = Currency.of(toAccount.currency),
            rates = rates,
        ) == null

    // Por qué no se puede guardar todavía: sin esto el botón apagado no dice nada.
    val missing = when {
        account == null ->
            if (isTransfer) "Elige la cuenta de origen para guardar" else "Elige la cuenta para guardar"
        isTransfer && toAccount == null -> "Elige la cuenta de destino"
        isTransfer && toAccount != null && account.id == toAccount.id ->
            "La cuenta de destino debe ser distinta"
        amountText.isBlank() -> "Escribe el monto para guardar"
        amountMinor == null ->
            "El monto no es válido para " + currency + ". Revisa que uses solo números y coma decimal."
        amountMinor == 0L -> "El monto debe ser mayor que cero"
        isTransfer && differentCurrencies && toAccount != null -> when {
            amountInText.isBlank() && noConversionRate ->
                "No hay tasa de cambio para " + toAccount.currency +
                    ". Actualiza las tasas o escribe el monto de entrada."
            amountInText.isBlank() -> "Escribe el monto de entrada en " + toAccount.currency
            amountInMinor == null ->
                "El monto de entrada no es válido para " + toAccount.currency + "."
            amountInMinor == 0L -> "El monto de entrada debe ser mayor que cero"
            else -> null
        }
        else -> null
    }

    fun finishWithoutDialog(closeAfter: Boolean, combined: Boolean = false) {
        if (closeAfter) {
            onDone()
        } else {
            amountText = ""
            amountInText = ""
            description = ""
            describeText = ""
            initialAmount = ""
            initialAmountIn = ""
            initialDescription = ""
            if (!combined) snackbar?.show("Guardado")
        }
    }

    fun triggerSave(closeAfter: Boolean) {
        if (!canSave || saving || pendingMatches.isNotEmpty() || combining) return
        val acc = account ?: return
        val minor = amountMinor ?: return
        val kind = RecordDraft.kindOf(isTransfer, recordType == 1)
        val validCategoryId = categoryId?.takeIf { id -> categories.any { it.id == id } }
        saving = true
        saveError = null
        lastSaveCloseAfter = closeAfter
        scope.launch {
            val manualTxId = runCatching {
                when {
                    isTransfer -> {
                        val target = toAccount ?: error("Elige la cuenta de destino")
                        val out = abs(minor)
                        val inn = if (differentCurrencies) {
                            abs(amountInMinor ?: error("Revisa el monto de entrada"))
                        } else {
                            out
                        }
                        viewModel.saveTransfer(
                            fromAccountId = acc.id,
                            toAccountId = target.id,
                            amountOutMinor = out,
                            amountInMinor = inn,
                            occurredAt = occurredAt,
                            description = effectiveDescription,
                        )
                        null
                    }

                    isExpense && isBnpl && casheaEnabled -> {
                        // Compra a cuotas: un solo gasto por el total en la
                        // línea BNPL; las cuotas son su desglose.
                        viewModel.saveCasheaPurchase(
                            accountId = acc.id,
                            totalMinor = abs(minor),
                            installmentsCount = casheaInstallments,
                            currencyCode = acc.currency,
                            description = effectiveDescription,
                            category = TransactionCategory.MERCHANT,
                            userCategoryId = validCategoryId,
                            occurredAt = occurredAt,
                        )
                        null
                    }

                    else -> {
                        val signed = if (isExpense) -abs(minor) else abs(minor)
                        viewModel.saveManualTransaction(
                            accountId = acc.id,
                            amountMinor = signed,
                            currencyCode = acc.currency,
                            description = effectiveDescription,
                            category = TransactionCategory.MERCHANT,
                            userCategoryId = validCategoryId,
                            occurredAt = occurredAt,
                        )
                    }
                }
            }.getOrElse { error ->
                saveError = manualSaveErrorMessage(error)
                saving = false
                return@launch
            }
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (!isTransfer) settings.setLastAccountId(isExpense, acc.id)
            settings.clearRecordDraft(kind)
            draftRecovered = false
            recentsRefreshKey += 1
            if (manualTxId != null) {
                val matches = runCatching {
                    viewModel.findBankMatches(manualTxId)
                }.getOrDefault(emptyList()).take(5)
                if (matches.isNotEmpty()) {
                    pendingManualId = manualTxId
                    pendingMatches = matches
                    pendingCloseAfter = closeAfter
                    selectedBankId = matches.first().transaction.id
                    saving = false
                    return@launch
                }
            }
            finishWithoutDialog(closeAfter)
            saving = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { if (dirty) confirmDiscard = true else onDone() }) { Text("Cancelar") }
            Text(
                text = "Nuevo registro",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
            )
            TextButton(
                enabled = canSave && !saving && pendingMatches.isEmpty() && !combining,
                onClick = { triggerSave(true) },
                modifier = Modifier.testTag(TestTags.RECORD_SAVE),
            ) { Text(if (saving) "Guardando…" else "Guardar", fontWeight = FontWeight.SemiBold) }
        }

        if (draftRecovered) {
            Surface(
                shape = TubolsilloShapes.field,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Borrador recuperado",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            val kind = RecordDraft.kindOf(isTransfer, recordType == 1)
                            scope.launch { settings.clearRecordDraft(kind) }
                            draftRecovered = false
                            amountText = ""
                            amountInText = ""
                            description = ""
                            categoryId = null
                            occurredAt = nowMillis()
                            accountId = null
                            transferToAccountId = null
                            pendingAccountId = null
                            pendingToAccountId = null
                            initialAmount = ""
                            initialAmountIn = ""
                            initialDescription = ""
                            initialCategoryId = null
                            initialAccountId = null
                            initialToAccountId = null
                            initialOccurredAt = occurredAt
                        },
                    ) { Text("Descartar") }
                }
            }
        }

        if (!canSave) {
            missing?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 4.dp),
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        // Alta en lenguaje natural: el modelo interpreta y el formulario se
        // precarga; el usuario siempre revisa antes de guardar.
        OutlinedTextField(
            value = describeText,
            onValueChange = { describeText = it },
            label = { Text("Describir (ej. gasté 20 en taxi ayer)") },
            singleLine = true,
            shape = TubolsilloShapes.field,
            modifier = Modifier.fillMaxWidth(),
        )
        val interpretStatus = when {
            analyzerAvailability == dev.tubolsillo.app.domain.ai.AnalyzerAvailability.UNAVAILABLE ->
                "Requiere Gemini Nano"

            interpreting -> "Interpretando…"
            else -> ""
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            if (interpretStatus.isNotEmpty()) {
                Text(
                    text = interpretStatus,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { viewModel.interpretEntry(describeText) },
                    enabled = describeText.isNotBlank() && !interpreting,
                ) { Text("Interpretar", maxLines = 1) }
                TextButton(onClick = scanReceipt) { Text("Escanear factura", maxLines = 1) }
            }
        }
        scanError?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        saveError?.let { message ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { triggerSave(lastSaveCloseAfter) },
                    enabled = canSave && !saving && pendingMatches.isEmpty() && !combining,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Reintentar", maxLines = 1) }
            }
        }
        Spacer(Modifier.height(8.dp))
        TypeSegment(selected = recordType, onChange = { recordType = it })

        Spacer(Modifier.height(20.dp))
        AmountDisplay(text = amountText, currencyCode = currency)
        if (!isTransfer) {
            TransferPreview.equivalentLine(
                amountMinor = amountMinor ?: 0L,
                currency = Currency.of(currency),
                rates = rates,
            )?.let { line ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (isTransfer && differentCurrencies && account != null && toAccount != null) {
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = amountInText,
                onValueChange = { amountInText = it },
                label = { Text("Monto de entrada (" + toAccount.currency + ")") },
                singleLine = true,
                shape = TubolsilloShapes.field,
                modifier = Modifier.fillMaxWidth(),
            )
            val inMinor = amountInMinor
            val outMinor = amountMinor
            if (inMinor != null && outMinor != null && outMinor > 0L && inMinor > 0L) {
                val rate = TransferPreview.implicitRate(
                    amountOutMinor = outMinor,
                    from = Currency.of(account.currency),
                    amountInMinor = inMinor,
                    to = Currency.of(toAccount.currency),
                )
                if (rate != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "1 " + account.currency + " = " +
                            TransferPreview.formatRate(rate) + " " + toAccount.currency,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // El keypad va pegado al monto: escribir y ver el resultado en el mismo
        // lugar, sin bajar por cuenta, categoría y fecha antes de teclear.
        AmountKeypad(
            value = amountText,
            onValueChange = { amountText = it },
            decimals = Currency.of(currency).decimals,
        )
        if (!isTransfer) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    enabled = canSave && !saving && pendingMatches.isEmpty() && !combining,
                    onClick = { triggerSave(false) },
                ) { Text("Guardar y otro") }
            }
        }

        Spacer(Modifier.height(20.dp))
        SelectorRow(
            icon = { Icon(Icons.Filled.AccountBalanceWallet, null, tint = MaterialTheme.colorScheme.primary) },
            label = account?.name
                ?: if (isTransfer) "Elegir cuenta de origen" else "Elegir cuenta",
            value = account?.currency ?: "—",
            onClick = { accountTarget = 1 },
            modifier = Modifier.testTag(TestTags.RECORD_ACCOUNT_SELECTOR),
        )
        if (isTransfer) {
            Spacer(Modifier.height(8.dp))
            SelectorRow(
                icon = { Icon(Icons.Filled.AccountBalanceWallet, null, tint = MaterialTheme.colorScheme.primary) },
                label = toAccount?.name ?: "Elegir cuenta de destino",
                value = toAccount?.currency ?: "—",
                onClick = { accountTarget = 2 },
            )
        }
        if (!isTransfer) {
            Spacer(Modifier.height(8.dp))
            if (recentCategories.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(recentCategories, key = { it.id }) { category ->
                        androidx.compose.material3.FilterChip(
                            selected = categoryId == category.id,
                            onClick = { categoryId = category.id },
                            label = { Text(category.name) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            SelectorRow(
                icon = { Icon(Icons.Filled.Category, null, tint = MaterialTheme.colorScheme.primary) },
                label = categories.firstOrNull { it.id == categoryId }?.name ?: "Sin categoría",
                value = "Opcional",
                onClick = { showCategories = true },
                modifier = Modifier.testTag(TestTags.RECORD_CATEGORY_SELECTOR),
            )
        }

        Spacer(Modifier.height(14.dp))
        DateChips(
            occurredAt = occurredAt,
            onToday = { occurredAt = nowMillis() },
            onYesterday = { occurredAt = nowMillis() - DAY_MS },
            onPick = { showDate = true },
        )

        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text("Descripción (opcional)") },
            singleLine = true,
            shape = TubolsilloShapes.field,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(TestTags.RECORD_DESCRIPTION),
        )

        if (isExpense && isBnpl) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = casheaEnabled, onCheckedChange = { casheaEnabled = it })
                Text(
                    text = "Agendar cuotas cada 15 días (se ven en Créditos)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (casheaEnabled) {
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(3, 6, 9, 12).forEach { option ->
                        androidx.compose.material3.FilterChip(
                            selected = casheaInstallments == option,
                            onClick = { casheaInstallments = option },
                            label = { Text(option.toString()) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("¿Descartar cambios?") },
            text = { Text("Lo que escribiste no se ha guardado. Puedes guardarlo como borrador para continuar después.") },
            confirmButton = {
                Row {
                    TextButton(
                        onClick = {
                            val kind = RecordDraft.kindOf(isTransfer, recordType == 1)
                            scope.launch {
                                settings.clearRecordDraft(kind)
                                confirmDiscard = false
                                onDone()
                            }
                        },
                    ) { Text("Descartar", color = MaterialTheme.colorScheme.error) }
                    TextButton(
                        onClick = {
                            val kind = RecordDraft.kindOf(isTransfer, recordType == 1)
                            val toSave = RecordDraft(
                                isTransfer = isTransfer,
                                income = recordType == 1,
                                accountId = accountId ?: account?.id,
                                toAccountId = transferToAccountId,
                                amountText = amountText,
                                amountInText = amountInText,
                                description = description,
                                categoryId = categoryId,
                                occurredAt = occurredAt,
                            )
                            scope.launch {
                                settings.saveRecordDraft(kind, toSave)
                                confirmDiscard = false
                                onDone()
                            }
                        },
                    ) { Text("Guardar borrador") }
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text("Seguir editando") }
            },
        )
    }

    if (pendingMatches.isNotEmpty()) {
        val selected = pendingMatches.firstOrNull { it.transaction.id == selectedBankId }
            ?: pendingMatches.first()
        val dismissDialog = {
            if (!combining) {
                val close = pendingCloseAfter
                pendingMatches = emptyList()
                pendingManualId = null
                finishWithoutDialog(close)
            }
        }
        AlertDialog(
            onDismissRequest = dismissDialog,
            title = { Text("Se parece a esta transacción bancaria") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = "¿Quieres combinarlos?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    pendingMatches.forEach { candidate ->
                        val bank = candidate.transaction
                        val bankAccountName = accounts.firstOrNull { it.id == bank.accountId }?.name
                            ?: account?.name ?: "Cuenta"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = pendingMatches.size > 1 && !combining) {
                                    selectedBankId = bank.id
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (pendingMatches.size > 1) {
                                RadioButton(
                                    selected = selected.transaction.id == bank.id,
                                    onClick = { selectedBankId = bank.id },
                                    enabled = !combining,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = bank.description.ifBlank { "Movimiento bancario" },
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = bankAccountName + " · " + formatDate(bank.occurredAt),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                MoneyText(
                                    amountMinor = bank.amountMinor,
                                    currency = bank.currency,
                                    style = MaterialTheme.typography.titleSmall,
                                    showSign = true,
                                    colorize = true,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !combining,
                    onClick = {
                        val manualId = pendingManualId
                        val bankTxId = selected.transaction.id
                        if (manualId != null && !combining) {
                            combining = true
                            scope.launch {
                                val result = runCatching {
                                    viewModel.combineManualWithBank(manualId, bankTxId)
                                }.getOrNull()
                                if (result == null) {
                                    combining = false
                                    snackbar?.show("No se pudo combinar. Inténtalo otra vez.")
                                } else {
                                    val close = pendingCloseAfter
                                    pendingMatches = emptyList()
                                    pendingManualId = null
                                    combining = false
                                    snackbar?.show("Movimientos combinados", actionLabel = "Deshacer") {
                                        viewModel.undoCombine(result)
                                    }
                                    finishWithoutDialog(close, combined = true)
                                }
                            }
                        }
                    },
                ) { Text("Combinar") }
            },
            dismissButton = {
                TextButton(
                    enabled = !combining,
                    onClick = dismissDialog,
                ) { Text("Dejar ambos") }
            },
        )
    }

    if (accountTarget != 0) {
        val pickingDestination = accountTarget == 2
        val options = if (pickingDestination) {
            accounts.filter { it.id != account?.id }
        } else {
            accounts
        }
        AlertDialog(
            onDismissRequest = { accountTarget = 0 },
            title = {
                Text(
                    if (pickingDestination) "Cuenta de destino"
                    else if (isTransfer) "Cuenta de origen" else "Cuenta"
                )
            },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    if (options.isEmpty()) {
                        Text(
                            text = "No hay cuentas para elegir. Crea una para continuar.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                    options.forEach { acc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(TestTags.accountOption(acc.name))
                                .clickable {
                                    if (pickingDestination) {
                                        transferToAccountId = acc.id
                                    } else {
                                        accountId = acc.id
                                    }
                                    accountTarget = 0
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = acc.name,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = acc.currency,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                accountTarget = 0
                                showAddAccount = true
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Crear cuenta",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { accountTarget = 0 }) { Text("Cerrar") }
            },
        )
    }

    if (showAddAccount) {
        AddAccountDialog(
            onDismiss = { showAddAccount = false },
            onSave = { institution, name, kind, currencyCode, initialMinor, limitMinor, colorHex ->
                viewModel.addAccount(
                    institution = institution,
                    name = name,
                    kind = kind,
                    currencyCode = currencyCode,
                    initialBalanceMinor = initialMinor,
                    creditLimitMinor = limitMinor,
                    colorHex = colorHex,
                )
                showAddAccount = false
            },
        )
    }

    if (showCategories) {
        AlertDialog(
            onDismissRequest = { showCategories = false },
            title = { Text("Categoría") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    CategoryOption(
                        label = "Sin categoría",
                        selected = categoryId == null,
                        tag = TestTags.categoryOption("Sin categoría"),
                    ) {
                        categoryId = null
                        showCategories = false
                    }
                    categories.forEach { category ->
                        CategoryOption(
                            label = category.name,
                            selected = categoryId == category.id,
                            tag = TestTags.categoryOption(category.name),
                        ) {
                            categoryId = category.id
                            showCategories = false
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCategories = false }) { Text("Cerrar") }
            },
        )
    }

    if (showDate) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = MonthBuckets.toPickerMillis(occurredAt),
        )
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let { picked ->
                            val timeOfDay = nowMillis() - MonthBuckets.startOfDay(nowMillis())
                            occurredAt = MonthBuckets.fromPickerMillis(picked) + timeOfDay
                        }
                        showDate = false
                    },
                ) { Text("Listo") }
            },
            dismissButton = {
                TextButton(onClick = { showDate = false }) { Text("Cancelar") }
            },
        ) {
            DatePicker(state = picker)
        }
    }
}

@Composable
private fun TypeSegment(selected: Int, onChange: (Int) -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = TubolsilloColors.tileFill,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(4.dp)) {
            SegmentOption("Gasto", selected = selected == 0, modifier = Modifier.weight(1f)) {
                onChange(0)
            }
            SegmentOption("Ingreso", selected = selected == 1, modifier = Modifier.weight(1f)) {
                onChange(1)
            }
            SegmentOption("Transferencia", selected = selected == 2, modifier = Modifier.weight(1f)) {
                onChange(2)
            }
        }
    }
}

@Composable
private fun SegmentOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SelectorRow(
    icon: @Composable () -> Unit,
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = TubolsilloShapes.field,
        color = TubolsilloColors.tileFill,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = 110.dp),
            )
        }
    }
}

@Composable
private fun DateChips(
    occurredAt: Long,
    onToday: () -> Unit,
    onYesterday: () -> Unit,
    onPick: () -> Unit,
) {
    val today = MonthBuckets.startOfDay(nowMillis())
    val yesterday = today - DAY_MS
    val day = MonthBuckets.startOfDay(occurredAt)
    val todaySelected = day == today
    val yesterdaySelected = day == yesterday

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DateChip("Hoy", todaySelected, onToday, Modifier.weight(1f))
        DateChip("Ayer", yesterdaySelected, onYesterday, Modifier.weight(1f))
        DateChip(
            label = if (!todaySelected && !yesterdaySelected) dayLabel(occurredAt) else "Otra fecha",
            selected = !todaySelected && !yesterdaySelected,
            onClick = onPick,
            modifier = Modifier.weight(1.2f),
        )
    }
}

@Composable
private fun DateChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else TubolsilloColors.tileFill,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.DateRange,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.size(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun CategoryOption(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(tag)
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Text(
                    text = "Elegida",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
        )
    }
}

private const val DAY_MS = 86_400_000L
