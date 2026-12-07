package dev.tubolsillo.app.smoke

import android.app.Application
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.domain.model.AccountKind
import dev.tubolsillo.app.domain.model.Institution
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.domain.repo.CategoryRepository
import dev.tubolsillo.app.domain.repo.PersonalLoanRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.koin.core.context.GlobalContext

/** Base común: regla de Compose, base limpia y atajos para sembrar datos. */
abstract class SmokeTestBase {

    @get:Rule
    val rule: ComposeContentTestRule = createComposeRule()

    protected fun koin() = GlobalContext.get()

    @Before
    fun resetBetweenTests() {
        // Estado limpio: DataStore, SharedPreferences y base de datos de test.
        (ApplicationProvider.getApplicationContext<Application>() as? TubolsilloTestApp)
            ?.resetStorage()
        runBlocking(Dispatchers.IO) {
            koin().get<TubolsilloDatabase>().clearAllTables()
        }
    }

    protected fun seedAccount(
        name: String = "Efectivo",
        currency: String = "USD",
        initialMinor: Long = 10_000L,
        kind: AccountKind = AccountKind.CASH,
    ): Long = runBlocking(Dispatchers.IO) {
        koin().get<AccountRepository>().create(
            institution = Institution.BANESCO,
            name = name,
            kind = kind,
            currencyCode = currency,
            initialBalanceMinor = initialMinor,
            creditLimitMinor = null,
        )
    }

    protected fun seedCategory(name: String = "Comida"): Long = runBlocking(Dispatchers.IO) {
        koin().get<CategoryRepository>().add(name, "#2E5E43")
    }

    protected fun transactions(): List<TransactionEntity> = runBlocking(Dispatchers.IO) {
        koin().get<TransactionRepository>().observeAll().first()
    }

    protected fun loans() = runBlocking(Dispatchers.IO) {
        koin().get<PersonalLoanRepository>().observe().first()
    }
}
