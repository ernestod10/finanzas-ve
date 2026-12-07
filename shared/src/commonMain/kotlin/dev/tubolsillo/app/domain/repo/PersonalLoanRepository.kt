package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.domain.model.LoansBuilder
import dev.tubolsillo.app.domain.model.PersonalLoanView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/** Préstamos personales con su saldo e historial. */
class PersonalLoanRepository(
    private val dao: PersonalLoanDao,
) {

    fun observe(): Flow<List<PersonalLoanView>> = combine(
        dao.observeLoans(),
        dao.observePayments(),
    ) { loans, payments ->
        LoansBuilder.build(loans, payments)
    }.flowOn(Dispatchers.Default)

    fun observePersonNames(): Flow<List<String>> = dao.observePersonNames()

    /** Movimientos ya vinculados a un préstamo o a un pago. */
    fun observeLinkedTxIds(): Flow<Set<Long>> = combine(
        dao.observeLoans(),
        dao.observePayments(),
    ) { loans, payments ->
        (loans.mapNotNull { it.txId } + payments.mapNotNull { it.txId }).toSet()
    }
}
