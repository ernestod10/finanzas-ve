package dev.tubolsillo.app.core.platform

/**
 * Avisa a los widgets de la pantalla de inicio que sus datos cambiaron.
 * Android lo implementa repintando los RemoteViews; en tests es un no-op.
 */
interface WidgetUpdater {
    suspend fun refresh()
}

/** Implementación neutra para shared y tests donde no hay widgets. */
object NoOpWidgetUpdater : WidgetUpdater {
    override suspend fun refresh() = Unit
}
