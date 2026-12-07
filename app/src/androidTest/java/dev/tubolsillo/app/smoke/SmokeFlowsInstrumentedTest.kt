package dev.tubolsillo.app.smoke

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.tubolsillo.app.core.platform.BackgroundScheduler
import dev.tubolsillo.app.core.platform.NoOpWidgetUpdater
import dev.tubolsillo.app.core.platform.WidgetUpdater
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.PersonalLoanRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.usecase.PeriodMetricsCalculator
import dev.tubolsillo.app.ui.App
import dev.tubolsillo.app.ui.TestTags
import dev.tubolsillo.app.ui.credits.CreditsScreen
import dev.tubolsillo.app.ui.health.ConnectionsHealthScreen
import dev.tubolsillo.app.ui.home.HomeScreen
import dev.tubolsillo.app.ui.home.ArchivedAccountsScreen
import dev.tubolsillo.app.ui.loans.LoansScreen
import dev.tubolsillo.app.ui.record.NewRecordScreen
import dev.tubolsillo.app.ui.settings.RatesScreen
import dev.tubolsillo.app.ui.settings.SettingsScreen
import dev.tubolsillo.app.ui.transactions.TransactionsScreen
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke tests de los flujos principales. Se componen las pantallas con el
 * grafo Koin de producción y una Room de test con nombre propio (ver
 * [TubolsilloTestApp]), sin abrir MainActivity ni la base cifrada del usuario.
 */
@RunWith(AndroidJUnit4::class)
class SmokeFlowsInstrumentedTest : SmokeTestBase() {

    @Test
    fun arranqueMuestraInicio() {
        seedAccount(initialMinor = 10_000L)

        rule.setContent { App() }

        rule.waitUntil(15_000) {
            rule.onAllNodesWithText("Inicio").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("Inicio")[0].assertIsDisplayed()

        // Arranque hermético: sin WorkManager real, sin widgets y con red
        // interceptada por MockEngine (ver testOverridesModule).
        assertTrue(koin().get<BackgroundScheduler>()::class.java.simpleName == "NoOpBackgroundScheduler")
        assertTrue(koin().get<WidgetUpdater>() === NoOpWidgetUpdater)
        assertTrue(koin().get<HttpClient>().engine is MockEngine)
    }

    @Test
    fun altaManualDeGastoApareceEnRegistrosYCambiaElSaldo() {
        val accountId = seedAccount(name = "Efectivo", initialMinor = 10_000L)
        seedCategory("Comida")
        val showRecords = mutableStateOf(false)

        rule.setContent {
            SmokeTestHost {
                if (!showRecords.value) {
                    NewRecordScreen(
                        initialIncome = false,
                        onDone = { showRecords.value = true },
                    )
                } else {
                    TransactionsScreen()
                }
            }
        }

        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag(TestTags.RECORD_ACCOUNT_SELECTOR)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(TestTags.RECORD_ACCOUNT_SELECTOR).performClick()
        rule.onAllNodesWithTag(TestTags.accountOption("Efectivo"))[0].performClick()

        rule.onNodeWithTag(TestTags.RECORD_CATEGORY_SELECTOR).performClick()
        rule.onAllNodesWithTag(TestTags.categoryOption("Comida"))[0].performClick()

        rule.onNodeWithText("2").performClick()
        rule.onNodeWithText("5").performClick()

        rule.onNodeWithTag(TestTags.RECORD_DESCRIPTION).performTextInput("Café")
        rule.onNodeWithTag(TestTags.RECORD_SAVE).performClick()

        rule.waitUntil(10_000) {
            runBlocking(Dispatchers.IO) {
                koin().get<AccountRepository>().getById(accountId)?.lastBalanceMinor == 7_500L
            }
        }
        rule.waitUntil(10_000) { showRecords.value }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Café").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Café").assertIsDisplayed()

        assertEquals(-2_500L, transactions().single().amountMinor)
    }

    @Test
    fun transferenciaEntreCuentasNoCuentaComoGasto() {
        val origin = seedAccount(name = "Banco", initialMinor = 5_000L)
        val destination = seedAccount(name = "Efectivo", initialMinor = 0L)

        rule.setContent {
            SmokeTestHost {
                NewRecordScreen(initialIncome = false, onDone = {})
            }
        }

        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Transferencia").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Transferencia").performClick()
        rule.onNodeWithText("1").performClick()
        rule.onNodeWithText("0").performClick()
        rule.onNodeWithTag(TestTags.RECORD_SAVE).performClick()

        rule.waitUntil(10_000) {
            runBlocking(Dispatchers.IO) {
                koin().get<TransactionRepository>().observeAll().first().size == 2
            }
        }

        val txs = transactions()
        assertEquals(2, txs.size)
        assertEquals(0.0, koin().get<PeriodMetricsCalculator>().compute(txs, emptyMap()).expenseUsd, 0.0)
        runBlocking(Dispatchers.IO) {
            val accounts = koin().get<AccountRepository>()
            assertEquals(4_000L, accounts.getById(origin)?.lastBalanceMinor)
            assertEquals(1_000L, accounts.getById(destination)?.lastBalanceMinor)
        }
    }

    @Test
    fun borrarMovimientoConDeshacerLoRestaura() {
        val accountId = seedAccount(initialMinor = 10_000L)
        val txId = runBlocking(Dispatchers.IO) {
            koin().get<TransactionRepository>().insertManual(
                accountId = accountId,
                amountMinor = -500L,
                currencyCode = "USD",
                description = "Café",
                category = TransactionCategory.MERCHANT,
            )
        }

        rule.setContent {
            SmokeTestHost { TransactionsScreen() }
        }

        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Café").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Café").performClick()
        rule.onNodeWithText("Eliminar movimiento").performClick()
        rule.onNodeWithText("Eliminar").performClick()

        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Deshacer").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Deshacer").performClick()

        rule.waitUntil(10_000) {
            runBlocking(Dispatchers.IO) {
                koin().get<TransactionRepository>().getById(txId) != null
            }
        }
        assertTrue(
            runBlocking(Dispatchers.IO) {
                koin().get<TransactionRepository>().getById(txId) != null
            },
        )
    }

    @Test
    fun prestamoCreaCobroParcialYSaldoPendiente() {
        seedAccount(name = "Banco", initialMinor = 100_000L)

        rule.setContent {
            SmokeTestHost { LoansScreen(onBack = {}) }
        }

        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Nuevo").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Nuevo").performClick()

        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag(TestTags.LOAN_SAVE).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(TestTags.LOAN_PERSON).performTextInput("Ana")
        rule.onNodeWithTag(TestTags.LOAN_AMOUNT).performTextInput("50")
        rule.onNodeWithTag(TestTags.LOAN_SAVE).performClick()

        rule.waitUntil(10_000) {
            runBlocking(Dispatchers.IO) {
                koin().get<PersonalLoanRepository>().observe().first().size == 1
            }
        }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Registrar cobro").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodes(hasText("Registrar cobro") and hasClickAction())[0].performClick()

        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag(TestTags.LOAN_PAYMENT_SUBMIT).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(TestTags.LOAN_PAYMENT_AMOUNT).performTextInput("20")
        rule.onNodeWithTag(TestTags.LOAN_PAYMENT_SUBMIT).performClick()

        rule.waitUntil(10_000) {
            runBlocking(Dispatchers.IO) {
                koin().get<PersonalLoanRepository>().observe().first()
                    .singleOrNull()?.remainingMinor == 3_000L
            }
        }
    }

    @Test
    fun destinoTasasAbreSinCrash() {
        rule.setContent { SmokeTestHost { RatesScreen(onBack = {}) } }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Tasas y calculadora").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun destinoPrestamosAbreSinCrash() {
        rule.setContent { SmokeTestHost { LoansScreen(onBack = {}) } }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Préstamos").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun destinoCreditosAbreSinCrash() {
        rule.setContent { SmokeTestHost { CreditsScreen(onBack = {}, onOpenAccount = {}) } }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Créditos").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun destinoCuentasArchivadasAbreSinCrash() {
        rule.setContent { SmokeTestHost { ArchivedAccountsScreen(onBack = {}) } }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Cuentas archivadas").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun destinoPresupuestosAbreSinCrash() {
        seedAccount()
        rule.setContent {
            SmokeTestHost {
                HomeScreen(
                    onAccountClick = {},
                    onNewRecord = {},
                    onOpenPlan = {},
                    onOpenRates = {},
                    onManageCategories = {},
                )
            }
        }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Presupuestos").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("Presupuestos")[0].performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Plan del mes").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun destinoSaludAbreSinCrash() {
        rule.setContent {
            SmokeTestHost {
                ConnectionsHealthScreen(onBack = {}, onEventsClick = {})
            }
        }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Estado de conexiones").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun menuMuestraSusDestinos() {
        rule.setContent {
            SmokeTestHost {
                SettingsScreen(
                    onRatesClick = {},
                    onBinanceClick = {},
                    onEventsClick = {},
                )
            }
        }
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText("Menú").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onAllNodesWithText("Deudas")[0].assertIsDisplayed()
        rule.onAllNodesWithText("Préstamos")[0].assertIsDisplayed()
    }
}
