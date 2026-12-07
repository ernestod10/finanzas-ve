package dev.tubolsillo.app.ui

/**
 * Etiquetas estables para los tests de UI instrumentados. Solo se marcan los
 * controles que no se pueden ubicar de forma fiable por su texto visible.
 */
object TestTags {
    const val RECORD_ACCOUNT_SELECTOR = "record_account_selector"
    const val RECORD_CATEGORY_SELECTOR = "record_category_selector"
    const val RECORD_DESCRIPTION = "record_description"
    const val RECORD_SAVE = "record_save"
    const val LOAN_PERSON = "loan_person"
    const val LOAN_AMOUNT = "loan_amount"
    const val LOAN_SAVE = "loan_save"
    const val LOAN_PAYMENT_AMOUNT = "loan_payment_amount"
    const val LOAN_PAYMENT_SUBMIT = "loan_payment_submit"

    fun accountOption(name: String): String = "record_account_option_$name"

    fun categoryOption(name: String): String = "record_category_option_$name"
}
