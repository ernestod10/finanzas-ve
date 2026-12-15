package dev.tubolsillo.app.core.platform

/**
 * Sincronización en segundo plano por plataforma.
 * Android: WorkManager (sync de Binance periódica). iOS (M5): BGTaskScheduler.
 * Los conectores la implementan y registran en el módulo Koin de plataforma.
 */
interface BackgroundScheduler {
    fun schedulePeriodicSync()
    fun syncNow()

    /** Recordatorio diario de pagos que se acercan (tarjetas y cuotas). */
    fun scheduleDailyReminders() {}

    /** Refresco periódico de tasas con reintento (WorkManager, único por nombre). */
    fun scheduleRatesRefresh() {}

    /** Respaldo automático periódico: "DAILY" o "WEEKLY". */
    fun scheduleAutoBackup(frequency: String) {}

    /** Cancela el respaldo automático al desactivarlo. */
    fun cancelAutoBackup() {}

    /** Aporte mensual automático de metas de ahorro (revisión diaria). */
    fun scheduleSavingsAutoContribution() {}

    /** Cancela el aporte mensual automático cuando ya no queda ninguno activo. */
    fun cancelSavingsAutoContribution() {}
}
