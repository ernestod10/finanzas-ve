package dev.tubolsillo.app.core.di

import dev.tubolsillo.app.data.source.binance.BinanceSync
import dev.tubolsillo.app.data.source.csv.CsvImporter
import dev.tubolsillo.app.domain.repo.AccountRepository
import dev.tubolsillo.app.data.source.portal.PortalImporter
import dev.tubolsillo.app.domain.repo.CategoryRepository
import dev.tubolsillo.app.domain.repo.BalanceRepository
import dev.tubolsillo.app.domain.repo.BudgetRepository
import dev.tubolsillo.app.domain.repo.BudgetAlertSource
import dev.tubolsillo.app.domain.repo.BudgetAlertStore
import dev.tubolsillo.app.domain.repo.RepositoryBudgetAlertSource
import dev.tubolsillo.app.domain.repo.DashboardRepository
import dev.tubolsillo.app.domain.repo.PlanRepository
import dev.tubolsillo.app.domain.repo.RatesRefresher
import dev.tubolsillo.app.domain.repo.RatesStore
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.repo.StatsRepository
import dev.tubolsillo.app.domain.repo.SyncHealthRepository
import dev.tubolsillo.app.domain.repo.createSyncHealthDataStore
import dev.tubolsillo.app.domain.repo.SavingsRepository
import dev.tubolsillo.app.domain.repo.PersonalLoanRepository
import dev.tubolsillo.app.domain.repo.SplitsRepository
import dev.tubolsillo.app.domain.repo.SubscriptionRepository
import dev.tubolsillo.app.domain.repo.UpdateRepository
import dev.tubolsillo.app.domain.repo.CreditsRepository
import dev.tubolsillo.app.domain.assistant.AssistantEngine
import dev.tubolsillo.app.domain.repo.TagRepository
import dev.tubolsillo.app.domain.repo.TransactionRepository
import dev.tubolsillo.app.domain.backup.AutoBackupEncryptor
import dev.tubolsillo.app.domain.backup.AutoBackupExporter
import dev.tubolsillo.app.domain.backup.AutoBackupSettings
import dev.tubolsillo.app.domain.backup.BackupCipherEncryptor
import dev.tubolsillo.app.domain.usecase.AutoBackupRunner
import dev.tubolsillo.app.domain.usecase.BackupExporter
import dev.tubolsillo.app.domain.usecase.BudgetCalculator
import dev.tubolsillo.app.domain.usecase.BudgetAlertMonitor
import dev.tubolsillo.app.domain.usecase.CapturePipeline
import dev.tubolsillo.app.domain.usecase.CreateCasheaPurchase
import dev.tubolsillo.app.domain.usecase.CreateTransfer
import dev.tubolsillo.app.domain.usecase.CurrencyConverter
import dev.tubolsillo.app.domain.usecase.ImportBnplDebt
import dev.tubolsillo.app.domain.usecase.PayInstallment
import dev.tubolsillo.app.domain.usecase.UpdateInstallment
import dev.tubolsillo.app.domain.usecase.CreatePersonalLoan
import dev.tubolsillo.app.domain.usecase.RecordLoanPayment
import dev.tubolsillo.app.domain.usecase.UpdatePersonalLoanStatus
import dev.tubolsillo.app.core.platform.UndoRunner
import dev.tubolsillo.app.domain.usecase.DeletePersonalLoan
import dev.tubolsillo.app.domain.usecase.LinkCapturedCasheaPayment
import dev.tubolsillo.app.domain.usecase.CancelCasheaPurchase
import dev.tubolsillo.app.domain.usecase.DedupGate
import dev.tubolsillo.app.domain.usecase.BalanceTrendBuilder
import dev.tubolsillo.app.domain.usecase.PeriodMetricsCalculator
import dev.tubolsillo.app.domain.usecase.PlanCalculator
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.domain.usecase.UsdEquivalence
import dev.tubolsillo.app.domain.usecase.UsdBackfill
import dev.tubolsillo.app.domain.usecase.RuleEngine
import dev.tubolsillo.app.domain.usecase.SavingsAutoContributionRunner
import dev.tubolsillo.app.domain.usecase.TotalsCalculator
import dev.tubolsillo.app.domain.usecase.TransferMatcher
import dev.tubolsillo.app.ui.account.AccountViewModel
import dev.tubolsillo.app.ui.budget.BudgetViewModel
import dev.tubolsillo.app.ui.dashboard.DashboardViewModel
import dev.tubolsillo.app.ui.events.EventsViewModel
import dev.tubolsillo.app.ui.health.ConnectionsHealthViewModel
import dev.tubolsillo.app.ui.categories.CategoriesViewModel
import dev.tubolsillo.app.ui.capture.ScreenshotImportViewModel
import dev.tubolsillo.app.ui.settings.BinanceSettingsViewModel
import dev.tubolsillo.app.ui.settings.ExportViewModel
import dev.tubolsillo.app.ui.settings.RatesViewModel
import dev.tubolsillo.app.ui.settings.UpdateViewModel
import dev.tubolsillo.app.ui.settings.AiModelViewModel
import dev.tubolsillo.app.ui.credits.CreditsViewModel
import dev.tubolsillo.app.ui.credits.PurchasesViewModel
import dev.tubolsillo.app.ui.csv.CsvImportViewModel
import dev.tubolsillo.app.ui.savings.SavingsViewModel
import dev.tubolsillo.app.ui.loans.LoansViewModel
import dev.tubolsillo.app.ui.subscriptions.SubscriptionsViewModel
import dev.tubolsillo.app.ui.classifier.ClassifierViewModel
import dev.tubolsillo.app.ui.assistant.AssistantViewModel
import dev.tubolsillo.app.ui.transactions.TransactionsViewModel
import dev.tubolsillo.app.ui.portal.PortalViewModel
import dev.tubolsillo.app.ui.plan.PlanViewModel
import dev.tubolsillo.app.ui.period.PeriodState
import dev.tubolsillo.app.ui.review.EntryDraftHolder
import dev.tubolsillo.app.ui.review.ReviewReadingCache
import dev.tubolsillo.app.ui.review.ReviewViewModel
import org.koin.core.module.dsl.singleOf
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Repositorios y casos de uso (singleton de dominio, inyección por constructor). */
val domainModule = module {
    singleOf(::AccountRepository)
    singleOf(::UndoRunner)
    singleOf(::CategoryRepository)
    singleOf(::BalanceRepository)
    singleOf(::BudgetRepository)
    singleOf(::DashboardRepository)
    singleOf(::SettingsRepository)
    single<RatesStore> { get<SettingsRepository>() }
    single(named("syncHealth")) { createSyncHealthDataStore() }
    single { SyncHealthRepository(get(named("syncHealth"))) }
    singleOf(::TagRepository)
    singleOf(::TransactionRepository)
    singleOf(::SplitsRepository)
    singleOf(::SubscriptionRepository)
    singleOf(::UpdateRepository)
    singleOf(::CreditsRepository)
    singleOf(::AssistantEngine)
    singleOf(::BackupExporter)
    single<AutoBackupExporter> { get<BackupExporter>() }
    single<AutoBackupSettings> { get<SettingsRepository>() }
    single<AutoBackupEncryptor> { BackupCipherEncryptor }
    single { AutoBackupRunner(get(), get(), get(), get(), get(), get()) }
    singleOf(::BudgetCalculator)
    single<BudgetAlertStore> { get<SettingsRepository>() }
    single<BudgetAlertSource> { RepositoryBudgetAlertSource(get(), get()) }
    singleOf(::BudgetAlertMonitor)
    single { PortalImporter(get(), get(), get(), get(), get(), get()) }
    single { CsvImporter(get(), get(), get(), get(), get(), get()) }
    single { dev.tubolsillo.app.data.source.portal.PortalAutoSync(get(), get(), get(), get(), get(), get()) }
    singleOf(::CapturePipeline)
    singleOf(::DedupGate)
    singleOf(::RateProvider)
    singleOf(::RatesRefresher)
    singleOf(::RuleEngine)
    singleOf(::TotalsCalculator)
    singleOf(::TransferMatcher)
    singleOf(::UsdEquivalence)
    single<CurrencyConverter> { get<UsdEquivalence>() }
    singleOf(::CreateCasheaPurchase)
    singleOf(::ImportBnplDebt)
    singleOf(::CreateTransfer)
    singleOf(::PayInstallment)
    singleOf(::UpdateInstallment)
    singleOf(::LinkCapturedCasheaPayment)
    singleOf(::CancelCasheaPurchase)
    singleOf(::UsdBackfill)
    singleOf(::PlanCalculator)
    singleOf(::PlanRepository)
    singleOf(::PeriodMetricsCalculator)
    singleOf(::BalanceTrendBuilder)
    singleOf(::StatsRepository)
    singleOf(::SavingsRepository)
    singleOf(::SavingsAutoContributionRunner)
    singleOf(::PersonalLoanRepository)
    singleOf(::CreatePersonalLoan)
    singleOf(::RecordLoanPayment)
    singleOf(::UpdatePersonalLoanStatus)
    singleOf(::DeletePersonalLoan)
    singleOf(::PeriodState)
    singleOf(::EntryDraftHolder)
    singleOf(::ReviewReadingCache)
    singleOf(::BinanceSync)
}

/** ViewModels (koinViewModel() los resuelve por clase). */
val viewModelModule = module {
    viewModelOf(::DashboardViewModel)
    viewModelOf(::TransactionsViewModel)
    viewModelOf(::BudgetViewModel)
    viewModelOf(::AccountViewModel)
    viewModelOf(::EventsViewModel)
    viewModelOf(::ConnectionsHealthViewModel)
    viewModelOf(::RatesViewModel)
    viewModelOf(::BinanceSettingsViewModel)
    viewModelOf(::ExportViewModel)
    viewModelOf(::PortalViewModel)
    viewModelOf(::CategoriesViewModel)
    viewModelOf(::ScreenshotImportViewModel)
    viewModelOf(::PlanViewModel)
    viewModelOf(::ReviewViewModel)
    viewModelOf(::UpdateViewModel)
    viewModelOf(::AiModelViewModel)
    viewModelOf(::CreditsViewModel)
    viewModelOf(::PurchasesViewModel)
    viewModelOf(::CsvImportViewModel)
    viewModelOf(::SavingsViewModel)
    viewModelOf(::LoansViewModel)
    viewModelOf(::SubscriptionsViewModel)
    viewModelOf(::ClassifierViewModel)
    viewModelOf(::AssistantViewModel)
}
