package dev.tubolsillo.app.domain.reminders

import dev.tubolsillo.app.core.money.Currency
import dev.tubolsillo.app.core.money.Money
import dev.tubolsillo.app.core.money.MoneyFormatter
import dev.tubolsillo.app.domain.model.BudgetLevel
import dev.tubolsillo.app.domain.model.TagBudgetView
import kotlin.math.round
import kotlin.math.roundToInt

/** Aviso de una categoría que se acercó o superó su límite mensual. */
data class BudgetAlert(
    /** Clave estable por mes, categoría y nivel para no repetir el aviso. */
    val key: String,
    val month: String,
    val categoryId: Long?,
    val categoryName: String,
    val level: BudgetLevel,
    val title: String,
    val message: String,
)

/**
 * Decide qué avisar y redacta el mensaje. Es puro y testeable: recibe el
 * presupuesto del mes y las claves ya avisadas. Cada nivel (WARN/OVER) se
 * avisa una sola vez por categoría y mes; bajar de nivel no genera aviso.
 */
object BudgetAlerts {

    fun decide(
        month: String,
        rows: List<TagBudgetView>,
        categoryIdByTag: Map<String, Long>,
        alreadyNotified: Set<String>,
        silenced: Set<String> = emptySet(),
    ): List<BudgetAlert> = rows.mapNotNull { row ->
        val limit = row.limitUsd ?: return@mapNotNull null
        if (limit <= 0.0) return@mapNotNull null
        val level = row.level
        if (level == BudgetLevel.OK) return@mapNotNull null
        if (muteKey(month, row.tagName) in silenced) return@mapNotNull null

        val categoryId = categoryIdByTag[row.tagName]
        val prefix = month + ":" + categoryRef(categoryId, row.tagName) + ":"
        // Solo se avisa al subir de nivel: OVER ya avisado no repite y volver
        // de OVER a WARN tampoco dispara nada. Subir el límite y luego bajarlo
        // en el mismo mes no re-notifica porque la clave del nivel ya existe.
        val previous = when {
            prefix + BudgetLevel.OVER.name in alreadyNotified -> BudgetLevel.OVER
            prefix + BudgetLevel.WARN.name in alreadyNotified -> BudgetLevel.WARN
            else -> BudgetLevel.OK
        }
        if (level.ordinal <= previous.ordinal) return@mapNotNull null

        val key = prefix + level.name

        BudgetAlert(
            key = key,
            month = month,
            categoryId = categoryId,
            categoryName = row.tagName,
            level = level,
            title = when (level) {
                BudgetLevel.WARN -> "Presupuesto de " + row.tagName
                BudgetLevel.OVER -> "Presupuesto excedido: " + row.tagName
                BudgetLevel.OK -> row.tagName
            },
            message = when (level) {
                BudgetLevel.WARN -> warnMessage(row)
                BudgetLevel.OVER -> overMessage(row)
                BudgetLevel.OK -> ""
            },
        )
    }

    /** "yyyy-MM:categoryId:nivel"; si la etiqueta no es una categoría, usa su nombre. */
    fun key(
        month: String,
        categoryId: Long?,
        tagName: String,
        level: BudgetLevel,
    ): String = month + ":" + categoryRef(categoryId, tagName) + ":" + level.name

    /**
     * Claves de todas las categorías que hoy están en WARN u OVER. Se usan para
     * el primer arranque y para absorber importaciones sin notificar.
     */
    /** Clave estable para silenciar una categoría durante un mes. */
    fun muteKey(month: String, tagName: String): String = month + ":mute:" + tagName

    fun currentKeys(
        month: String,
        rows: List<TagBudgetView>,
        categoryIdByTag: Map<String, Long>,
        silenced: Set<String> = emptySet(),
    ): Set<String> = rows
        .filter { it.level != BudgetLevel.OK && muteKey(month, it.tagName) !in silenced }
        .map { key(month, categoryIdByTag[it.tagName], it.tagName, it.level) }
        .toSet()

    /** Solo se registran los avisos que la plataforma confirmó como publicados. */
    fun keysToRecord(
        alerts: List<BudgetAlert>,
        published: (BudgetAlert) -> Boolean,
    ): Set<String> = alerts.filter(published).map { it.key }.toSet()

    private fun categoryRef(categoryId: Long?, tagName: String): String =
        categoryId?.toString() ?: "tag:" + tagName

    private fun warnMessage(row: TagBudgetView): String {
        val limit = row.limitUsd ?: return ""
        val percent = (row.spentUsd / limit * 100.0).roundToInt()
        val spent = compact(formatInBudgetCurrency(row, row.spentUsd, withSymbol = true))
        val cap = compact(formatLimit(row))
        return row.tagName + ": llevas el " + percent +
            " % del presupuesto (" + spent + " de " + cap + ")"
    }

    private fun overMessage(row: TagBudgetView): String {
        val limit = row.limitUsd ?: return ""
        val over = (row.spentUsd - limit).coerceAtLeast(0.0)
        return row.tagName + ": te pasaste del presupuesto por " +
            formatInBudgetCurrency(row, over, withSymbol = true)
    }

    /**
     * Convierte el monto en USD que usa el presupuesto a la moneda con la que se
     * cargó el límite (VES, USD...). El tipo implícito sale del propio límite,
     * así el aviso no depende de que la pantalla tenga las tasas cargadas.
     */
    private fun formatInBudgetCurrency(
        row: TagBudgetView,
        usd: Double,
        withSymbol: Boolean,
    ): String {
        val limitMinor = row.limitMinor
        val limitCurrency = row.limitCurrency
        val limitUsd = row.limitUsd
        if (limitMinor != null && limitCurrency != null && limitUsd != null && limitUsd > 0.0) {
            val currency = Currency.of(limitCurrency)
            val pow = Money.pow10(currency.decimals)
            val limitMajor = limitMinor / pow
            if (limitMajor > 0.0) {
                val usdPerUnit = limitUsd / limitMajor
                if (usdPerUnit > 0.0) {
                    val minor = round(usd / usdPerUnit * pow).toLong()
                    return MoneyFormatter.formatMinor(minor, currency, withSymbol)
                }
            }
        }
        return MoneyFormatter.formatUsd(usd)
    }

    private fun formatLimit(row: TagBudgetView): String {
        val limitMinor = row.limitMinor
        val limitCurrency = row.limitCurrency
        if (limitMinor != null && limitCurrency != null) {
            return MoneyFormatter.formatMinor(limitMinor, Currency.of(limitCurrency), withSymbol = false)
        }
        val limitUsd = row.limitUsd ?: return ""
        return MoneyFormatter.formatUsd(limitUsd).removePrefix(Currency.USD.symbol + " ")
    }

    /** "1.234,00" → "1.234"; deja los centavos cuando existen. */
    private fun compact(text: String): String =
        if (text.endsWith(",00")) text.dropLast(3) else text
}
