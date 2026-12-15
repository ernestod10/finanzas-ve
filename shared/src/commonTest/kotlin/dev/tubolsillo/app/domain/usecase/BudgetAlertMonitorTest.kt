package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.db.entity.CategoryEntity
import dev.tubolsillo.app.core.notify.BudgetAlertNotifier
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.domain.model.BudgetMonthData
import dev.tubolsillo.app.domain.model.TagBudgetView
import dev.tubolsillo.app.domain.reminders.BudgetAlert
import dev.tubolsillo.app.domain.repo.BudgetAlertSource
import dev.tubolsillo.app.domain.repo.BudgetAlertStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BudgetAlertMonitorTest {

    private val month = MonthBuckets.monthKeyNow()

    private fun row(tag: String = "Comida", spent: Double, limit: Double) = TagBudgetView(
        tagName = tag,
        limitUsd = limit,
        spentUsd = spent,
        limitMinor = (limit * 100).toLong(),
        limitCurrency = "USD",
    )

    private fun monthData(vararg rows: TagBudgetView) = BudgetMonthData(
        month = month,
        rows = rows.toList(),
        totalSpentUsd = rows.sumOf { it.spentUsd },
        totalLimitUsd = rows.mapNotNull { it.limitUsd }.sum(),
    )

    private class FakeSource(var data: BudgetMonthData) : BudgetAlertSource {
        override fun observeMonth(month: String): Flow<BudgetMonthData> = flowOf(data)
        override fun observeCategories(): Flow<List<CategoryEntity>> =
            flowOf(listOf(CategoryEntity(id = 7, name = "Comida")))
    }

    private class FakeStore(
        var primed: Boolean,
        private var keys: Set<String> = emptySet(),
        enabled: Boolean = true,
        private val muted: Set<String> = emptySet(),
    ) : BudgetAlertStore {
        override val budgetAlertsEnabled = MutableStateFlow(enabled)
        val recorded = mutableListOf<Set<String>>()

        override suspend fun budgetAlertSentKeys(): Set<String> = keys

        override suspend fun recordBudgetAlertKeys(month: String, keys: Set<String>) {
            this.keys = this.keys + keys
            recorded += keys
        }

        override suspend fun budgetAlertsPrimed(): Boolean = primed

        override suspend fun setBudgetAlertsPrimed() {
            primed = true
        }

        override suspend fun budgetMutedKeys(): Set<String> = muted
    }

    private class FakeNotifier(private val result: Boolean = true) : BudgetAlertNotifier {
        val alerts = mutableListOf<BudgetAlert>()
        override fun notifyBudget(alert: BudgetAlert): Boolean {
            alerts += alert
            return result
        }
    }

    @Test
    fun `primer arranque absorbe el estado sin notificar`() = runTest {
        val store = FakeStore(primed = false)
        val notifier = FakeNotifier()
        val monitor = BudgetAlertMonitor(
            FakeSource(monthData(row(spent = 1200.0, limit = 1500.0))),
            store,
            notifier,
        )

        monitor.primeIfNeeded()

        assertTrue(store.primed)
        assertTrue(notifier.alerts.isEmpty())
        assertTrue(store.budgetAlertSentKeys().any { it.endsWith(":7:WARN") })
    }

    @Test
    fun `sin permiso no se registra la clave`() = runTest {
        val store = FakeStore(primed = true)
        val notifier = FakeNotifier(result = false)
        val monitor = BudgetAlertMonitor(
            FakeSource(monthData(row(spent = 1200.0, limit = 1500.0))),
            store,
            notifier,
        )

        monitor.evaluateNow()

        assertEquals(1, notifier.alerts.size)
        assertTrue(store.budgetAlertSentKeys().isEmpty())
    }

    @Test
    fun `la cancelacion no deja la supresion encendida`() = runTest {
        val store = FakeStore(primed = true)
        val notifier = FakeNotifier()
        val monitor = BudgetAlertMonitor(
            FakeSource(monthData(row(spent = 1200.0, limit = 1500.0))),
            store,
            notifier,
        )

        val job = launch {
            monitor.runSilenced { throw CancellationException("prueba") }
        }
        job.join()

        // absorbCurrent corrió en NonCancellable: quedó registrada la clave.
        assertTrue(store.budgetAlertSentKeys().any { it.endsWith(":7:WARN") })
        assertTrue(notifier.alerts.isEmpty())
    }

    @Test
    fun `subir el limite y volver a bajar no re-notifica el mismo nivel`() = runTest {
        val store = FakeStore(
            primed = true,
            keys = setOf("$month:7:WARN"),
        )
        val notifier = FakeNotifier()
        val source = FakeSource(monthData(row(spent = 500.0, limit = 1500.0)))
        val monitor = BudgetAlertMonitor(source, store, notifier)

        // Subió el límite: la categoría vuelve a OK.
        monitor.evaluateNow()
        assertTrue(notifier.alerts.isEmpty())

        // Volvió a bajar el límite: WARN otra vez, pero ya se avisó ese nivel.
        source.data = monthData(row(spent = 1200.0, limit = 1500.0))
        monitor.evaluateNow()

        assertTrue(notifier.alerts.isEmpty())
        assertTrue(store.budgetAlertSentKeys().any { it.endsWith(":7:WARN") })
    }

    @Test
    fun `una categoria silenciada este mes no notifica`() = runTest {
        val store = FakeStore(
            primed = true,
            muted = setOf(dev.tubolsillo.app.domain.reminders.BudgetAlerts.muteKey(month, "Comida")),
        )
        val notifier = FakeNotifier()
        val monitor = BudgetAlertMonitor(
            FakeSource(monthData(row(spent = 1600.0, limit = 1500.0))),
            store,
            notifier,
        )

        monitor.evaluateNow()

        assertTrue(notifier.alerts.isEmpty())
        assertTrue(store.budgetAlertSentKeys().isEmpty())
    }
}
