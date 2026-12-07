package dev.tubolsillo.app.core.notify

import dev.tubolsillo.app.domain.reminders.BudgetAlert

/** Aviso local de presupuesto; cada plataforma define su canal. */
interface BudgetAlertNotifier {
    /** true solo si la notificación quedó publicada. */
    fun notifyBudget(alert: BudgetAlert): Boolean
}
