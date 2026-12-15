package dev.tubolsillo.app.domain.repo

import dev.tubolsillo.app.core.platform.NoOpWidgetUpdater
import dev.tubolsillo.app.core.platform.WidgetUpdater
import dev.tubolsillo.app.core.time.nowMillis

import androidx.room.Transactor
import androidx.room.useWriterConnection
import dev.tubolsillo.app.core.db.TubolsilloDatabase
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.core.db.dao.SavingsGoalDao
import dev.tubolsillo.app.core.db.dao.SplitDao
import dev.tubolsillo.app.core.db.dao.TagDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.dao.TransactionWithTags
import dev.tubolsillo.app.core.db.dao.TransferPairDao
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.entity.TagEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransactionSplitEntity
import dev.tubolsillo.app.core.db.entity.TransferPairEntity
import dev.tubolsillo.app.core.text.MerchantNormalizer
import dev.tubolsillo.app.domain.model.InstallmentPaymentKind
import dev.tubolsillo.app.domain.model.InstallmentStatus
import dev.tubolsillo.app.domain.model.LoanStatus
import dev.tubolsillo.app.domain.model.SourceType
import dev.tubolsillo.app.domain.model.TransactionCategory
import dev.tubolsillo.app.domain.model.TxStatus
import dev.tubolsillo.app.domain.usecase.BankMatchCandidate
import dev.tubolsillo.app.domain.usecase.ManualBankMatcher
import dev.tubolsillo.app.domain.usecase.RateProvider
import dev.tubolsillo.app.domain.usecase.RuleEngine
import kotlinx.coroutines.flow.Flow
import kotlin.math.abs

class TransactionRepository(
    private val transactionDao: TransactionDao,
    private val tagDao: TagDao,
    private val splitDao: SplitDao,
    private val transferPairDao: TransferPairDao,
    private val installmentDao: InstallmentDao,
    private val savingsGoalDao: SavingsGoalDao,
    private val personalLoanDao: PersonalLoanDao,
    private val database: TubolsilloDatabase,
    private val ruleEngine: RuleEngine,
    private val rateProvider: RateProvider,
    private val accountRepository: AccountRepository,
    private val usdEquivalence: dev.tubolsillo.app.domain.usecase.UsdEquivalence,
    private val widgetUpdater: WidgetUpdater = NoOpWidgetUpdater,
) {

    fun observeAll(): Flow<List<TransactionEntity>> = transactionDao.observeAll()

    fun observeAllWithTags(): Flow<List<TransactionWithTags>> =
        transactionDao.observeAllWithTags()

    fun observeRecent(limit: Int): Flow<List<TransactionEntity>> =
        transactionDao.observeRecent(limit)

    fun observeByAccount(accountId: Long): Flow<List<TransactionEntity>> =
        transactionDao.observeByAccount(accountId)

    fun observeWithTagsByAccount(accountId: Long): Flow<List<TransactionWithTags>> =
        transactionDao.observeWithTagsByAccount(accountId)

    fun observeById(id: Long): Flow<TransactionEntity?> = transactionDao.observeById(id)

    suspend fun getById(id: Long): TransactionEntity? = transactionDao.getById(id)

    suspend fun getWithTagsById(id: Long): TransactionWithTags? =
        transactionDao.getWithTagsById(id)

    /**
     * Entrada manual. Signo del monto: gasto = negativo, ingreso = positivo.
     * Las entradas manuales no generan dedupKey (solo las capturas automáticas dedupean).
     * Aplica auto-etiquetado: si existe una regla para el comercio, la transacción
     * nace etiquetada ("FARMACIA X" → Salud) sin intervención del usuario.
     */
    suspend fun insertManual(
        accountId: Long,
        amountMinor: Long,
        currencyCode: String,
        description: String,
        category: TransactionCategory,
        occurredAt: Long = nowMillis(),
        status: TxStatus = TxStatus.CONFIRMED,
    ): Long {
        val usdEquiv = usdEquivalent(amountMinor, currencyCode)
        val id = transactionDao.insert(
            TransactionEntity(
                accountId = accountId,
                occurredAt = occurredAt,
                amountMinor = amountMinor,
                currency = currencyCode,
                description = description,
                rawDescription = description,
                category = category.key,
                status = status.key,
                source = SourceType.MANUAL.key,
                usdEquivalentMinor = usdEquiv,
            )
        )
        applyRules(id, description, category)
        runCatching { widgetUpdater.refresh() }
        return id
    }

    /**
     * Equivalente en USD congelado al momento de la transacción, con la tasa
     * vigente. Para monedas ya en USD es el mismo monto.
     */
    /**
     * Congelado con la tasa BCV del día del movimiento (ver [UsdEquivalence]).
     * Los saldos, en cambio, se valoran siempre a la tasa vigente.
     */
    private suspend fun usdEquivalent(
        amountMinor: Long,
        currencyCode: String,
        occurredAt: Long = nowMillis(),
    ): Long? = usdEquivalence.usdMinor(amountMinor, currencyCode, occurredAt)

    /** Aplica las reglas de auto-etiquetado existentes a una transacción. */
    suspend fun applyRules(transactionId: Long, rawDescription: String, defaultCategory: TransactionCategory) {
        val rule = ruleEngine.match(MerchantNormalizer.normalize(rawDescription)) ?: return
        rule.tagName?.let { tagName ->
            tagDao.link(transactionId, tagDao.getOrCreate(tagName).id)
        }
        val effectiveCategory = rule.categoryKey ?: defaultCategory.key
        if (effectiveCategory != defaultCategory.key) {
            transactionDao.updateCategory(transactionId, effectiveCategory)
        }
    }

    suspend fun updateCategory(id: Long, category: TransactionCategory) =
        transactionDao.updateCategory(id, category.key)

    /**
     * Asigna la categoría de presupuesto a una transacción y, si [learnMerchant]
     * es true, aplica automáticamente esa misma categoría a cualquier otro
     * movimiento sin categoría del mismo comercio normalizado.
     */
    suspend fun setUserCategory(id: Long, categoryId: Long?, learnMerchant: Boolean = true) {
        transactionDao.setCategory(id, categoryId)
        if (learnMerchant && categoryId != null) {
            val tx = transactionDao.getById(id) ?: return
            val pattern = MerchantNormalizer.normalize(tx.description)
            if (pattern.length >= 3) {
                val all = transactionDao.getAllForExport()
                for (other in all) {
                    if (other.id != id && other.categoryId == null) {
                        val normOther = MerchantNormalizer.normalize(other.description)
                        if (normOther.isNotBlank() && (normOther.contains(pattern) || pattern.contains(normOther))) {
                            transactionDao.setCategory(other.id, categoryId)
                        }
                    }
                }
            }
        }
    }

    suspend fun updateAmount(id: Long, amountMinor: Long) =
        transactionDao.updateAmount(id, amountMinor)

    suspend fun updateDetails(id: Long, description: String, amountMinor: Long, currencyCode: String) {
        if (amountMinor == 0L) return
        inRoomTransaction {
            val previous = transactionDao.getById(id) ?: return@inRoomTransaction
            val usdEquiv = usdEquivalent(amountMinor, currencyCode)
            transactionDao.updateDetails(id, description.trim(), amountMinor, usdEquiv)
            // Solo los movimientos manuales mueven el saldo: los capturados por el
            // banco ya vienen reflejados en el saldo que reporta el banco.
            if (previous.source == SourceType.MANUAL.key &&
                previous.amountMinor != amountMinor &&
                previous.currency.equals(currencyCode, ignoreCase = true)
            ) {
                accountRepository.applyTransactionDelta(
                    accountId = previous.accountId,
                    deltaMinor = amountMinor - previous.amountMinor,
                    currencyCode = previous.currency,
                )
            }
            syncInstallmentAmount(id, amountMinor, currencyCode)
        }
        notifyWidgets()
    }

    /** Si el movimiento es la pata de pago de una cuota, su monto sigue al de la cuota. */
    private suspend fun syncInstallmentAmount(
        transactionId: Long,
        amountMinor: Long,
        currencyCode: String,
    ) {
        val amount = abs(amountMinor)
        if (amount <= 0L) return
        installmentDao.getByPaymentTxId(transactionId)
            .filter { it.currency.equals(currencyCode, ignoreCase = true) }
            .forEach { installment ->
                if (installment.amountMinor != amount) {
                    installmentDao.updateAmount(installment.id, amount)
                }
            }
    }

    /**
     * Edición completa de un movimiento: descripción, monto, fecha y cuenta.
     * Si es MANUAL, mover de cuenta revierte el saldo de la anterior y aplica
     * el monto en la nueva; en la misma cuenta solo se ajusta la diferencia.
     * Las cuentas deben compartir la moneda del movimiento.
     */
    suspend fun updateMovement(
        id: Long,
        description: String,
        amountMinor: Long,
        currencyCode: String,
        occurredAt: Long,
        accountId: Long,
    ) {
        if (amountMinor == 0L) return
        inRoomTransaction {
            val previous = transactionDao.getById(id) ?: return@inRoomTransaction
            if (previous.transferPairId != null && previous.accountId != accountId) {
                return@inRoomTransaction
            }
            val target = accountRepository.getById(accountId) ?: return@inRoomTransaction
            val usdEquiv = usdEquivalent(amountMinor, currencyCode, occurredAt)
            transactionDao.update(
                previous.copy(
                    accountId = accountId,
                    occurredAt = occurredAt,
                    amountMinor = amountMinor,
                    currency = currencyCode,
                    description = description.trim(),
                    usdEquivalentMinor = usdEquiv,
                    updatedAt = nowMillis(),
                )
            )
            if (previous.source == SourceType.MANUAL.key) {
                if (previous.accountId != accountId) {
                    accountRepository.applyTransactionDelta(
                        accountId = previous.accountId,
                        deltaMinor = -previous.amountMinor,
                        currencyCode = previous.currency,
                    )
                    accountRepository.applyTransactionDelta(
                        accountId = target.id,
                        deltaMinor = amountMinor,
                        currencyCode = currencyCode,
                    )
                } else if (previous.amountMinor != amountMinor) {
                    accountRepository.applyTransactionDelta(
                        accountId = target.id,
                        deltaMinor = amountMinor - previous.amountMinor,
                        currencyCode = currencyCode,
                    )
                }
            }
            syncInstallmentAmount(id, amountMinor, currencyCode)
        }
        notifyWidgets()
    }

    /**
     * Candidatos bancarios parecidos a un movimiento manual recién guardado.
     * Solo aplica a manuales sin par y no TRANSFER; la ventana y la tolerancia
     * son las del [ManualBankMatcher].
     */
    suspend fun findBankMatchesForManual(manualTxId: Long): List<BankMatchCandidate> {
        val manual = transactionDao.getById(manualTxId) ?: return emptyList()
        if (!isCombinableManual(manual) || manual.amountMinor == 0L) return emptyList()
        val sign = if (manual.amountMinor < 0) -1L else 1L
        val candidates = transactionDao.findManualBankCandidates(
            accountId = manual.accountId,
            manualId = manual.id,
            sign = sign,
            currency = manual.currency,
            from = manual.occurredAt - ManualBankMatcher.WINDOW_MS,
            to = manual.occurredAt + ManualBankMatcher.WINDOW_MS,
        )
        return ManualBankMatcher.rank(manual, candidates)
    }

    /**
     * Pares manual <-> banco que ya conviven en la base y aún no se combinaron.
     * Revisa solo los últimos 180 días y evita repetir un manual o un banco en
     * dos pares: se queda con el mejor candidato de cada manual.
     */
    suspend fun findManualBankMatches(nowMs: Long = nowMillis()): List<ManualBankMatch> {
        val manuals = transactionDao.findManualMatchCandidates(
            from = nowMs - MANUAL_MATCH_LOOKBACK_MS,
            limit = MANUAL_MATCH_SCAN_LIMIT,
        )
        val usedBanks = mutableSetOf<Long>()
        val matches = mutableListOf<ManualBankMatch>()
        for (manual in manuals) {
            val candidate = findBankMatchesForManual(manual.id)
                .firstOrNull { it.transaction.id !in usedBanks }
                ?: continue
            usedBanks += candidate.transaction.id
            matches += ManualBankMatch(manual = manual, bank = candidate)
        }
        return matches
    }

    /**
     * Combina un movimiento manual con la transacción bancaria equivalente:
     * queda solo el banco, con la categoría/etiquetas/reparto del manual, y se
     * revierte el delta de saldo que había aplicado el manual. Devuelve lo
     * necesario para [undoCombine] o null si no son combinables.
     */
    suspend fun combineManualWithBank(manualTxId: Long, bankTxId: Long): CombineResult? {
        val result = inRoomTransaction {
            if (manualTxId == bankTxId) return@inRoomTransaction null
            val manual = transactionDao.getById(manualTxId) ?: return@inRoomTransaction null
            val bank = transactionDao.getById(bankTxId) ?: return@inRoomTransaction null
            if (!isCombinableManual(manual) || !isCombinableBank(bank)) return@inRoomTransaction null
            if (manual.accountId != bank.accountId) return@inRoomTransaction null
            if (!manual.currency.equals(bank.currency, ignoreCase = true)) return@inRoomTransaction null
            if (!ManualBankMatcher.isMatch(manual, bank)) return@inRoomTransaction null
            if (installmentDao.getByTxId(manual.id).isNotEmpty()) return@inRoomTransaction null
            if (installmentDao.getByPaymentTxId(bank.id).isNotEmpty()) return@inRoomTransaction null
            if (personalLoanDao.getLoanByTxId(manual.id) != null) return@inRoomTransaction null
            if (personalLoanDao.getPaymentByTxId(manual.id) != null) return@inRoomTransaction null
            if (personalLoanDao.getPaymentByTxId(bank.id) != null) return@inRoomTransaction null
            if (savingsGoalDao.getContributionByTxId(manual.id) != null) return@inRoomTransaction null

            val snapshot = snapshotForDelete(manual.id) ?: return@inRoomTransaction null
            val bankTagIdsBefore = transactionDao.getWithTagsById(bank.id)
                ?.tags?.map { it.id }?.toSet() ?: emptySet()
            val moveSplits = snapshot.splits.isNotEmpty() && splitDao.getByTx(bank.id).isEmpty()

            transactionDao.update(
                bank.copy(
                    description = bank.description.ifBlank { manual.description },
                    category = if (manual.categoryId != null) manual.category else bank.category,
                    categoryId = if (manual.categoryId != null) manual.categoryId else bank.categoryId,
                    isReconciled = true,
                    updatedAt = nowMillis(),
                )
            )
            snapshot.tags.forEach { tag -> tagDao.link(bank.id, tag.id) }
            if (moveSplits) {
                splitDao.deleteForTx(manual.id)
                splitDao.insertAll(
                    scaleSplits(snapshot.splits, abs(bank.amountMinor))
                        .map { it.copy(id = 0, txId = bank.id) }
                )
            }
            removeTransaction(manual.id)
            CombineResult(
                manualId = manual.id,
                bankId = bank.id,
                manualSnapshot = snapshot,
                bankBefore = bank,
                bankTagIdsBefore = bankTagIdsBefore,
                movedSplits = moveSplits,
            )
        }
        if (result != null) notifyWidgets()
        return result
    }

    private fun scaleSplits(
        splits: List<TransactionSplitEntity>,
        targetMinor: Long,
    ): List<TransactionSplitEntity> {
        val total = splits.sumOf { it.amountMinor }
        if (total <= 0L) return splits
        var assigned = 0L
        return splits.mapIndexed { index, split ->
            val amount = if (index == splits.lastIndex) {
                targetMinor - assigned
            } else {
                val scaled = (split.amountMinor * targetMinor) / total
                assigned += scaled
                scaled
            }
            split.copy(amountMinor = amount)
        }
    }

    /** Deshace una combinación manual/banco: restaura el manual y los campos del banco. */
    suspend fun undoCombine(result: CombineResult) {
        inRoomTransaction {
            val bankExists = transactionDao.getById(result.bankId) != null
            if (bankExists) {
                transactionDao.update(result.bankBefore)
                result.manualSnapshot.tags.forEach { tag ->
                    if (tag.id !in result.bankTagIdsBefore) {
                        tagDao.unlink(result.bankId, tag.id)
                    }
                }
                if (result.movedSplits) splitDao.deleteForTx(result.bankId)
            }
            restoreSnapshot(result.manualSnapshot)
        }
        notifyWidgets()
    }

    private fun isCombinableManual(tx: TransactionEntity): Boolean =
        tx.source == SourceType.MANUAL.key &&
            tx.transferPairId == null &&
            tx.category != TransactionCategory.TRANSFER.key

    private fun isCombinableBank(tx: TransactionEntity): Boolean =
        tx.source != SourceType.MANUAL.key &&
            tx.transferPairId == null &&
            tx.category != TransactionCategory.TRANSFER.key

    suspend fun delete(id: Long) {
        val previous = transactionDao.getById(id) ?: return
        val pair = previous.transferPairId?.let { transferPairDao.getById(it) }
        val otherId = pair?.let {
            if (it.outTransactionId == id) it.inTransactionId else it.outTransactionId
        }
        val other = otherId?.let { transactionDao.getById(it) }
        // Una transferencia creada en la app tiene las dos patas MANUAL: borrar
        // una pata tiene que revertir y borrar la otra. En transferencias
        // detectadas (banco/portal) la otra pata es un movimiento real y solo
        // se desenlaza.
        val deleteBothLegs = pair != null && other != null &&
            previous.source == SourceType.MANUAL.key && other.source == SourceType.MANUAL.key
        val paymentInstallments = buildList {
            addAll(installmentDao.getByPaymentTxId(id))
            if (otherId != null) addAll(installmentDao.getByPaymentTxId(otherId))
        }.distinctBy { it.id }
        if (paymentInstallments.isNotEmpty()) {
            deletePaymentLegs(id, paymentInstallments)
            notifyWidgets()
            return
        }

        inRoomTransaction {
            if (deleteBothLegs && otherId != null) {
                installmentDao.getByTxId(otherId).forEach { installment ->
                    installmentDao.updateStatus(installment.id, InstallmentStatus.SKIPPED.key)
                }
                removeTransaction(otherId)
            } else if (pair != null && otherId != null) {
                // La otra pata es real: se desenlaza y se elimina el par.
                transactionDao.setTransferPair(otherId, null)
            }
            if (pair != null) transferPairDao.delete(pair.id)
            // Una compra a cuotas borrada no puede dejar sus cuotas vivas:
            // se marcan SKIPPED y viajan en el snapshot para el "Deshacer".
            installmentDao.getByTxId(id).forEach { installment ->
                installmentDao.updateStatus(installment.id, InstallmentStatus.SKIPPED.key)
            }
            // Si el movimiento era un aporte a una meta, se retira el aporte:
            // archivar/deshacer la meta y borrar/restaurar el movimiento
            // mantienen el mismo avance.
            savingsGoalDao.deleteContributionByTxId(id)
            // Un movimiento de préstamo no puede quedar apuntando a una fila
            // borrada: el pago se elimina y el principal se desvincula.
            personalLoanDao.getPaymentByTxId(id)?.let { payment ->
                personalLoanDao.deletePayment(payment.id)
                syncLoanStatus(payment.loanId)
            }
            personalLoanDao.getLoanByTxId(id)?.let { loan ->
                personalLoanDao.updateMovement(loan.id, null, null)
            }
            removeTransaction(id)
        }
        notifyWidgets()
    }

    /** Al quitar un pago, un préstamo saldado vuelve a abrirse si queda saldo. */
    private suspend fun syncLoanStatus(loanId: Long) {
        val loan = personalLoanDao.getLoan(loanId) ?: return
        if (loan.status != LoanStatus.SETTLED.key) return
        val paid = personalLoanDao.getPayments(loanId).sumOf { abs(it.amountMinor) }
        if (paid < loan.principalMinor) {
            personalLoanDao.updateStatus(loanId, LoanStatus.OPEN.key)
        }
    }

    /**
     * Borra las dos patas de un pago de cuota. En LINKED se conserva el
     * movimiento bancario y se le restaura la categoría; en REGISTERED se
     * borran las dos porque ambas las creó la app.
     */
    private suspend fun deletePaymentLegs(id: Long, installments: List<InstallmentEntity>) {
        inRoomTransaction {
            installments.forEach { installment ->
                val inTxId = installment.paymentTxId
                val inTx = inTxId?.let { transactionDao.getById(it) }
                if (inTx != null) {
                    val pair = inTx.transferPairId?.let { transferPairDao.getById(it) }
                    if (pair != null) {
                        val otherId = if (pair.inTransactionId == inTx.id) {
                            pair.outTransactionId
                        } else {
                            pair.inTransactionId
                        }
                        when (InstallmentPaymentKind.fromKey(installment.paymentKind)) {
                            InstallmentPaymentKind.LINKED -> {
                                if (inTx.id == id) {
                                    transactionDao.setTransferPair(otherId, null)
                                    installment.linkedPrevCategory?.let {
                                        transactionDao.updateCategory(otherId, it)
                                    }
                                }
                            }
                            InstallmentPaymentKind.CAPTURED -> {
                                // La otra pata (si existe) es un movimiento real:
                                // se desenlaza, no se borra.
                                if (otherId != id) transactionDao.setTransferPair(otherId, null)
                            }
                            else -> if (otherId != id) removeTransaction(otherId)
                        }
                        transferPairDao.delete(pair.id)
                    }
                    // CAPTURED es un movimiento real: solo se borra si el
                    // usuario pidió borrar esa transacción.
                    if (inTx.id != id &&
                        InstallmentPaymentKind.fromKey(installment.paymentKind) !=
                        InstallmentPaymentKind.CAPTURED
                    ) {
                        removeTransaction(inTx.id)
                    }
                }
                installmentDao.clearPayment(installment.id)
            }
            removeTransaction(id)
        }
    }

    /**
     * Copia todo lo necesario para deshacer un borrado: la fila, sus etiquetas,
     * el reparto en categorías y, si era una transferencia, su par. El saldo se
     * revierte en [delete] y se reaplica en [restore].
     */
    suspend fun snapshotForDelete(id: Long): DeletedTransaction? {
        val row = transactionDao.getWithTagsById(id) ?: return null
        val pair = row.transaction.transferPairId?.let { transferPairDao.getById(it) }
        val otherId = pair?.let {
            if (it.outTransactionId == id) it.inTransactionId else it.outTransactionId
        }
        val paymentInstallments = buildList {
            addAll(installmentDao.getByPaymentTxId(id))
            if (otherId != null) addAll(installmentDao.getByPaymentTxId(otherId))
        }.distinctBy { it.id }
        val relatedTransactions = mutableListOf<TransactionEntity>()
        val relatedPairs = mutableListOf<TransferPairEntity>()
        // [delete] borra las dos patas cuando ambas las creó la app: el
        // snapshot tiene que llevarse también la otra para poder deshacer.
        val other = otherId?.let { transactionDao.getById(it) }
        if (pair != null && other != null &&
            row.transaction.source == SourceType.MANUAL.key &&
            other.source == SourceType.MANUAL.key &&
            paymentInstallments.isEmpty()
        ) {
            relatedTransactions += other
        }
        paymentInstallments.forEach { installment ->
            val inTxId = installment.paymentTxId ?: return@forEach
            val inTx = transactionDao.getById(inTxId) ?: return@forEach
            val paymentPair = inTx.transferPairId?.let { transferPairDao.getById(it) }
            if (paymentPair != null) {
                relatedPairs += paymentPair
                val other = if (paymentPair.inTransactionId == inTx.id) {
                    paymentPair.outTransactionId
                } else {
                    paymentPair.inTransactionId
                }
                val kind = InstallmentPaymentKind.fromKey(installment.paymentKind)
                val preserved = kind == InstallmentPaymentKind.LINKED ||
                    kind == InstallmentPaymentKind.CAPTURED
                if ((!preserved || other == id) && other != id) {
                    transactionDao.getById(other)?.let { relatedTransactions += it }
                }
            }
            if (inTx.id != id &&
                InstallmentPaymentKind.fromKey(installment.paymentKind) !=
                InstallmentPaymentKind.CAPTURED
            ) {
                relatedTransactions += inTx
            }
        }
        val installments = (installmentDao.getByTxId(id) + paymentInstallments)
            .distinctBy { it.id }
        val loanPayment = personalLoanDao.getPaymentByTxId(id)
        return DeletedTransaction(
            transaction = row.transaction,
            tags = row.tags,
            splits = row.splits,
            transferPair = pair,
            installments = installments,
            savingsContribution = savingsGoalDao.getContributionByTxId(id),
            relatedTransactions = relatedTransactions.distinctBy { it.id },
            relatedPairs = relatedPairs.distinctBy { it.id },
            personalLoan = personalLoanDao.getLoanByTxId(id),
            loanPayment = loanPayment,
            loanForPayment = loanPayment?.let { personalLoanDao.getLoan(it.loanId) },
        )
    }

    private suspend fun removeTransaction(transactionId: Long) {
        val tx = transactionDao.getById(transactionId) ?: return
        splitDao.deleteForTx(tx.id)
        tagDao.unlinkAll(tx.id)
        if (tx.source == SourceType.MANUAL.key) {
            accountRepository.applyTransactionDelta(tx.accountId, -tx.amountMinor, tx.currency)
        }
        transactionDao.deleteById(tx.id)
    }

    /** Reinserta un movimiento borrado con su mismo id y sus relaciones. */
    suspend fun restore(deleted: DeletedTransaction) {
        inRoomTransaction { restoreSnapshot(deleted) }
        notifyWidgets()
    }

    private suspend fun restoreSnapshot(deleted: DeletedTransaction) {
        val tx = deleted.transaction
        // Si la fila ya volvió (mismo id o dedupKey), no se toca el saldo.
        if (transactionDao.insert(tx) != -1L) {
            deleted.relatedTransactions.forEach { related ->
                if (transactionDao.insert(related) != -1L) {
                    if (related.source == SourceType.MANUAL.key) {
                        accountRepository.applyTransactionDelta(
                            accountId = related.accountId,
                            deltaMinor = related.amountMinor,
                            currencyCode = related.currency,
                        )
                    }
                }
            }
            val pairs = (listOfNotNull(deleted.transferPair) + deleted.relatedPairs)
                .distinctBy { it.id }
            pairs.forEach { pair ->
                transferPairDao.upsertAll(listOf(pair))
                transactionDao.setTransferPair(pair.outTransactionId, pair.id)
                transactionDao.setTransferPair(pair.inTransactionId, pair.id)
            }
            deleted.tags.forEach { tag -> tagDao.link(tx.id, tag.id) }
            if (deleted.splits.isNotEmpty()) splitDao.insertAll(deleted.splits)
            // Las cuotas no se borraron: se devuelve su fila original
            // (estado, vínculo de pago y categoría previa incluidos).
            installmentDao.upsertAll(deleted.installments)
            deleted.savingsContribution?.let { contribution ->
                savingsGoalDao.upsertContributions(listOf(contribution))
            }
            // Deshacer un borrado de préstamo: se devuelve el vínculo del
            // principal, la fila del pago y el estado que tenía el préstamo.
            deleted.personalLoan?.let { personalLoanDao.upsertLoans(listOf(it)) }
            deleted.loanPayment?.let { personalLoanDao.upsertPayments(listOf(it)) }
            deleted.loanForPayment?.let { personalLoanDao.upsertLoans(listOf(it)) }
            deleted.installments.forEach { installment ->
                if (installment.paymentKind == InstallmentPaymentKind.LINKED.key &&
                    installment.paymentTxId != null
                ) {
                    pairs.firstOrNull {
                        it.inTransactionId == installment.paymentTxId ||
                            it.outTransactionId == installment.paymentTxId
                    }?.let { pair ->
                        val bankId = if (pair.inTransactionId == installment.paymentTxId) {
                            pair.outTransactionId
                        } else {
                            pair.inTransactionId
                        }
                        transactionDao.updateCategory(bankId, TransactionCategory.TRANSFER.key)
                    }
                }
            }
            if (tx.source == SourceType.MANUAL.key) {
                accountRepository.applyTransactionDelta(
                    accountId = tx.accountId,
                    deltaMinor = tx.amountMinor,
                    currencyCode = tx.currency,
                )
            }
        }
    }

    /** Los widgets leen la base aparte; se les avisa después de mutar. */
    private suspend fun notifyWidgets() {
        runCatching { widgetUpdater.refresh() }
    }

    /**
     * Transacción sobre la conexión del driver (BundledSQLiteDriver). La
     * `withTransaction` de Android exige un SupportSQLiteOpenHelper que esta
     * app no configura; esta es la variante KMP equivalente.
     */
    private suspend fun <T> inRoomTransaction(block: suspend () -> T): T =
        database.useWriterConnection { transactor ->
            transactor.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { block() }
        }

    companion object {
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        /** Ventana de búsqueda de duplicados existentes: 180 días. */
        const val MANUAL_MATCH_LOOKBACK_MS = 180 * DAY_MS
        private const val MANUAL_MATCH_SCAN_LIMIT = 500
    }
}

/** Par manual/banco parecido detectado para revisar desde Registros. */
data class ManualBankMatch(
    val manual: TransactionEntity,
    val bank: BankMatchCandidate,
)

/** Instantánea de un movimiento borrado para el "Deshacer" de la snackbar. */
data class DeletedTransaction(
    val transaction: TransactionEntity,
    val tags: List<TagEntity>,
    val splits: List<TransactionSplitEntity>,
    val transferPair: TransferPairEntity? = null,
    val installments: List<InstallmentEntity> = emptyList(),
    /** Aporte a una meta de ahorro asociado al movimiento borrado. */
    val savingsContribution: SavingsContributionEntity? = null,
    /** Otras patas/anulaciones que se borraron junto con el movimiento principal. */
    val relatedTransactions: List<TransactionEntity> = emptyList(),
    val relatedPairs: List<TransferPairEntity> = emptyList(),
    /** Préstamo cuyo movimiento principal es este (se desvincula al borrar). */
    val personalLoan: PersonalLoanEntity? = null,
    /** Pago de préstamo vinculado a este movimiento. */
    val loanPayment: PersonalLoanPaymentEntity? = null,
    /** Estado del préstamo antes de borrar el pago; se restaura al deshacer. */
    val loanForPayment: PersonalLoanEntity? = null,
)

/** Lo necesario para deshacer la combinación de un manual con su banco. */
data class CombineResult(
    val manualId: Long,
    val bankId: Long,
    val manualSnapshot: DeletedTransaction,
    val bankBefore: TransactionEntity,
    val bankTagIdsBefore: Set<Long>,
    val movedSplits: Boolean,
)
