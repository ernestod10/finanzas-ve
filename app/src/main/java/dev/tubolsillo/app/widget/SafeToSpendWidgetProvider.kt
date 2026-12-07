package dev.tubolsillo.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import dev.tubolsillo.app.R
import dev.tubolsillo.app.core.db.DatabaseBootstrap
import dev.tubolsillo.app.core.db.DatabaseStartup
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.di.sharedKoin
import dev.tubolsillo.app.core.time.MonthBuckets
import dev.tubolsillo.app.core.time.nowMillis
import dev.tubolsillo.app.domain.model.SafeToSpend
import dev.tubolsillo.app.domain.model.SafeToSpendCalculator
import dev.tubolsillo.app.domain.repo.BudgetRepository
import dev.tubolsillo.app.domain.repo.DashboardRepository
import dev.tubolsillo.app.domain.repo.PlanRepository
import dev.tubolsillo.app.domain.repo.SettingsRepository
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.ui.widget.SafeToSpendWidgetUi
import dev.tubolsillo.app.ui.widget.WidgetUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Widget "Disponible para gastar": lo que queda del mes menos lo comprometido,
 * el equivalente por día y el avance del presupuesto. El monto es del mes en
 * curso, igual que el número de Inicio, y el rótulo muestra ese mes.
 *
 * Lee en IO y espera a [DatabaseBootstrap] para no abrir la base antes de que
 * esté lista. Si el bloqueo de la app está activo, muestra "Oculto" en vez de
 * montos, salvo que el usuario haya forzado "Mostrar montos en widgets".
 */
class SafeToSpendWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val views = withTimeoutOrNull(READ_TIMEOUT_MS) {
                    runCatching { render(context) }.getOrElse { fallback(context) }
                } ?: fallback(context)
                appWidgetManager.updateAppWidget(appWidgetIds, views)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun render(context: Context): RemoteViews {
        val settings = runCatching { sharedKoin<SettingsRepository>() }.getOrNull()
        val startup = DatabaseBootstrap.await(context)
        // Ante cualquier duda, se ocultan: el widget nunca debe filtrar montos.
        val showAmounts = runCatching { settings?.showAmountsInWidgets() }
            .getOrNull() ?: false
        val blocked = startup is DatabaseStartup.Blocked
        val monthKey = MonthBuckets.monthKeyNow()
        val loaded = if (blocked || !showAmounts) null else load()

        val model = WidgetUi.safeToSpend(
            safe = loaded?.safe,
            budgetProgress = loaded?.budgetProgress,
            budgetLimitUsd = loaded?.budgetLimitUsd,
            budgetSpentUsd = loaded?.budgetSpentUsd,
            showAmounts = showAmounts,
            databaseBlocked = blocked,
            monthKey = monthKey,
        )
        return buildViews(context, settings, model)
    }

    private suspend fun buildViews(
        context: Context,
        settings: SettingsRepository?,
        model: SafeToSpendWidgetUi,
    ): RemoteViews {
        val palette = widgetPalette(context, settings)
        val views = RemoteViews(context.packageName, R.layout.widget_safe_to_spend)
        views.setInt(
            R.id.widget_safe_root,
            "setBackgroundResource",
            palette.backgroundRes,
        )
        views.setTextColor(R.id.widget_safe_title, palette.muted)
        views.setTextColor(
            R.id.widget_safe_amount,
            if (model.hidden || model.blocked) palette.muted else palette.accent,
        )
        views.setTextColor(R.id.widget_safe_detail, palette.muted)
        views.setTextColor(R.id.widget_safe_budget, palette.muted)

        views.setTextViewText(
            R.id.widget_safe_title,
            if (model.monthText.isBlank()) "DISPONIBLE PARA GASTAR"
            else "DISPONIBLE · " + model.monthText.uppercase(),
        )
        views.setTextViewText(R.id.widget_safe_amount, model.availableText)
        views.setTextViewText(R.id.widget_safe_detail, model.detailText)

        val progress = model.budgetProgressPercent
        if (progress != null) {
            views.setViewVisibility(R.id.widget_safe_progress, android.view.View.VISIBLE)
            views.setProgressBar(R.id.widget_safe_progress, 100, progress, false)
            views.setViewVisibility(R.id.widget_safe_budget, android.view.View.VISIBLE)
            views.setTextViewText(R.id.widget_safe_budget, model.budgetText)
        } else {
            views.setViewVisibility(R.id.widget_safe_progress, android.view.View.GONE)
            views.setViewVisibility(R.id.widget_safe_budget, android.view.View.GONE)
        }

        views.setContentDescription(
            R.id.widget_safe_root,
            "Disponible para gastar: " + model.availableText + ". " + model.detailText,
        )
        views.setOnClickPendingIntent(
            R.id.widget_safe_root,
            openAppPendingIntent(context, OPEN_HOME_REQUEST, dev.tubolsillo.app.MainActivity.EXTRA_OPEN_HOME),
        )
        return views
    }

    private fun fallback(context: Context): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_safe_to_spend).apply {
            setTextColor(R.id.widget_safe_amount, 0xFF6A707D.toInt())
            setOnClickPendingIntent(
                R.id.widget_safe_root,
                openAppPendingIntent(context, OPEN_HOME_REQUEST, dev.tubolsillo.app.MainActivity.EXTRA_OPEN_HOME),
            )
        }

    private suspend fun load(): Loaded {
        val now = nowMillis()
        val dashboard = sharedKoin<DashboardRepository>().observeDashboard().first()
        val rateProvider = sharedKoin<RateProvider>()
        val rates = rateProvider.ratesState.value + ("VES" to rateProvider.getRate("VES"))
        val vesRate = rates["VES"]?.takeIf { it > 0.0 }
        val vesPerDollar = vesRate?.let { 1.0 / it } ?: 1.0
        val month = MonthBuckets.monthKeyNow()
        val plan = sharedKoin<PlanRepository>().observeMonth(month).first()
        val installments = sharedKoin<InstallmentDao>().observePending().first()
        val budget = sharedKoin<BudgetRepository>().observeMonth(month).first()
        val safe = SafeToSpendCalculator.compute(
            liquidUsd = dashboard.totals.assetsUsd,
            plan = plan,
            accounts = dashboard.accounts,
            vesPerDollar = vesPerDollar,
            nowMs = now,
            installments = installments,
            usdPerUnit = rates,
        )
        return Loaded(
            safe = safe,
            budgetProgress = budget.totalProgress,
            budgetLimitUsd = budget.totalLimitUsd,
            budgetSpentUsd = budget.totalSpentUsd,
        )
    }

    private data class Loaded(
        val safe: SafeToSpend?,
        val budgetProgress: Float?,
        val budgetLimitUsd: Double?,
        val budgetSpentUsd: Double?,
    )

    private companion object {
        private const val READ_TIMEOUT_MS = 8_000L
        private const val OPEN_HOME_REQUEST = 11
    }
}
