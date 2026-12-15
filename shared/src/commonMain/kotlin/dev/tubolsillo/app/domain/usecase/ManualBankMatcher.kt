package dev.tubolsillo.app.domain.usecase

import dev.tubolsillo.app.core.db.entity.TransactionEntity
import kotlin.math.abs

/** Candidato bancario parecido a un movimiento registrado a mano. */
data class BankMatchCandidate(
    val transaction: TransactionEntity,
    val amountDiffRatio: Double,
    val timeDiffMs: Long,
)

/**
 * Lógica pura para detectar cuándo un movimiento manual corresponde al mismo
 * gasto/ingreso que una transacción ya capturada del banco: mismo signo, misma
 * moneda, monto dentro de 2% del mayor y fecha dentro de ±24h. No toca la base
 * ni conoce la fuente: eso lo filtra la consulta del DAO.
 */
object ManualBankMatcher {
    const val TOLERANCE = 0.02
    const val WINDOW_MS = 24 * 60 * 60 * 1000L

    fun ratio(amountA: Long, amountB: Long): Double? {
        val absA = abs(amountA)
        val absB = abs(amountB)
        if (absA == 0L || absB == 0L) return null
        return abs(absA - absB).toDouble() / maxOf(absA, absB).toDouble()
    }

    fun isMatch(manual: TransactionEntity, bank: TransactionEntity): Boolean {
        if (manual.amountMinor == 0L || bank.amountMinor == 0L) return false
        if ((manual.amountMinor < 0) != (bank.amountMinor < 0)) return false
        if (!manual.currency.equals(bank.currency, ignoreCase = true)) return false
        val ratio = ratio(manual.amountMinor, bank.amountMinor) ?: return false
        if (ratio > TOLERANCE) return false
        if (abs(manual.occurredAt - bank.occurredAt) > WINDOW_MS) return false
        return true
    }

    fun rank(manual: TransactionEntity, candidates: List<TransactionEntity>): List<BankMatchCandidate> =
        candidates
            .filter { isMatch(manual, it) }
            .map { candidate ->
                BankMatchCandidate(
                    transaction = candidate,
                    amountDiffRatio = ratio(manual.amountMinor, candidate.amountMinor)!!,
                    timeDiffMs = abs(manual.occurredAt - candidate.occurredAt),
                )
            }
            .sortedWith(compareBy({ it.amountDiffRatio }, { it.timeDiffMs }))
}
