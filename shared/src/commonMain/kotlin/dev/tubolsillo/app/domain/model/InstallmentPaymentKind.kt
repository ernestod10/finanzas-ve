package dev.tubolsillo.app.domain.model

/** Cómo se pagó una cuota BNPL, para poder revertirlo después de reiniciar. */
enum class InstallmentPaymentKind(val key: String) {
    LINKED("LINKED"),
    REGISTERED("REGISTERED"),
    MARKED("MARKED"),
    /** Pago capturado por notificación: no se creó ninguna pata nueva. */
    CAPTURED("CAPTURED");

    companion object {
        fun fromKey(key: String?): InstallmentPaymentKind? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}
