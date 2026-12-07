package dev.tubolsillo.app.core.db

import androidx.room.Database
import androidx.room.RoomDatabase
import dev.tubolsillo.app.core.db.entity.CategoryEntity
import dev.tubolsillo.app.core.db.dao.CategoryDao
import dev.tubolsillo.app.core.db.dao.AccountDao
import dev.tubolsillo.app.core.db.dao.BalanceSnapshotDao
import dev.tubolsillo.app.core.db.dao.BudgetDao
import dev.tubolsillo.app.core.db.dao.CaptureEventDao
import dev.tubolsillo.app.core.db.dao.CategoryRuleDao
import dev.tubolsillo.app.core.db.dao.CurrencyRateDao
import dev.tubolsillo.app.core.db.dao.InstallmentDao
import dev.tubolsillo.app.core.db.dao.PlanItemDao
import dev.tubolsillo.app.core.db.dao.PlanItemStateDao
import dev.tubolsillo.app.core.db.dao.PersonalLoanDao
import dev.tubolsillo.app.core.db.dao.TagDao
import dev.tubolsillo.app.core.db.dao.TransactionDao
import dev.tubolsillo.app.core.db.dao.TransferPairDao
import dev.tubolsillo.app.core.db.entity.AccountEntity
import dev.tubolsillo.app.core.db.entity.BalanceSnapshotEntity
import dev.tubolsillo.app.core.db.entity.BudgetEntity
import dev.tubolsillo.app.core.db.entity.CaptureEventEntity
import dev.tubolsillo.app.core.db.entity.CategoryRuleEntity
import dev.tubolsillo.app.core.db.entity.CurrencyRateEntity
import dev.tubolsillo.app.core.db.entity.InstallmentEntity
import dev.tubolsillo.app.core.db.entity.PlanItemEntity
import dev.tubolsillo.app.core.db.entity.PlanItemStateEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanEntity
import dev.tubolsillo.app.core.db.entity.PersonalLoanPaymentEntity
import dev.tubolsillo.app.core.db.entity.SavingsGoalEntity
import dev.tubolsillo.app.core.db.entity.SavingsContributionEntity
import dev.tubolsillo.app.core.db.dao.SavingsGoalDao
import dev.tubolsillo.app.core.db.entity.TagEntity
import dev.tubolsillo.app.core.db.entity.TransactionEntity
import dev.tubolsillo.app.core.db.entity.TransactionTagCrossRef
import dev.tubolsillo.app.core.db.entity.TransactionSplitEntity
import dev.tubolsillo.app.core.db.entity.SubscriptionEntity
import dev.tubolsillo.app.core.db.dao.SubscriptionDao
import dev.tubolsillo.app.core.db.dao.SplitDao
import dev.tubolsillo.app.core.db.entity.TransferPairEntity

/** Base de datos local de TuBolsillo. Los esquemas exportados quedan en app/schemas/. */
@Database(
    entities = [
        AccountEntity::class,
        TransactionEntity::class,
        BalanceSnapshotEntity::class,
        TransferPairEntity::class,
        CurrencyRateEntity::class,
        CaptureEventEntity::class,
        InstallmentEntity::class,
        BudgetEntity::class,
        TagEntity::class,
        TransactionTagCrossRef::class,
        TransactionSplitEntity::class,
        SubscriptionEntity::class,
        CategoryRuleEntity::class,
        CategoryEntity::class,
        PlanItemEntity::class,
        PlanItemStateEntity::class,
        SavingsGoalEntity::class,
        SavingsContributionEntity::class,
        PersonalLoanEntity::class,
        PersonalLoanPaymentEntity::class,
    ],
    version = 12,
    exportSchema = true,
)
abstract class TubolsilloDatabase : RoomDatabase() {

    companion object {
        /** v1→v2: color personal por cuenta (API del driver KMP). */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare("ALTER TABLE accounts ADD COLUMN colorHex TEXT").use { it.step() }
            }
        }

        /** v2→v3: equivalente en USD congelado por transacción. */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare("ALTER TABLE transactions ADD COLUMN usdEquivalentMinor INTEGER").use { it.step() }
            }
        }

        /** v3→v4: categorías de gasto (presupuesto) + categoryId en transacciones. */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                // Recrea limpia por si una versión previa dejó la tabla a medias.
                connection.prepare("DROP TABLE IF EXISTS categories").use { it.step() }
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS categories (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "name TEXT NOT NULL, colorHex TEXT, sortOrder INTEGER NOT NULL)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_categories_name ON categories (name)"
                ).use { it.step() }
                val presets = listOf(
                    "Comida|#2E5E43|0", "Transporte|#1E6FA3|1", "Salud|#A63D36|2",
                    "Gimnasio|#7A3FA0|3", "Entretenimiento|#8A5A2B|4", "Hogar|#B08A3E|5",
                    "Educación|#3E7C74|6", "Ropa|#9B3E6E|7", "Servicios|#5E5E8C|8",
                    "Viajes|#4F6D9E|9", "Otros|#8A7A2E|10",
                )
                presets.forEachIndexed { i, p ->
                    val parts = p.split("|")
                    connection.prepare(
                        "INSERT OR IGNORE INTO categories (id, name, colorHex, sortOrder) VALUES (?, ?, ?, ?)"
                    ).use { st ->
                        st.bindLong(1, (i + 1).toLong())
                        st.bindText(2, parts[0])
                        st.bindText(3, parts[1])
                        st.bindLong(4, parts[2].toLong())
                        st.step()
                    }
                }
                connection.prepare("ALTER TABLE transactions ADD COLUMN categoryId INTEGER").use { it.step() }
            }
        }

        /**
         * v4→v5: plan del mes (ingresos y gastos estimados) + estado por mes.
         * El DDL replica exactamente lo que genera Room (mismos nombres de
         * índice, sin DEFAULT espurios): Room valida con validateMigration al
         * abrir y lanza si difiere.
         */
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS `plan_items` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`kind` TEXT NOT NULL, " +
                        "`label` TEXT NOT NULL, " +
                        "`amountMinor` INTEGER NOT NULL, " +
                        "`currency` TEXT NOT NULL, " +
                        "`recurrence` TEXT NOT NULL, " +
                        "`dueAt` INTEGER, " +
                        "`dayOfMonth` INTEGER, " +
                        "`startMonth` TEXT, " +
                        "`endMonth` TEXT, " +
                        "`categoryId` INTEGER, " +
                        "`isActive` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE INDEX IF NOT EXISTS `index_plan_items_categoryId` ON `plan_items` (`categoryId`)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS `plan_item_states` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`itemId` INTEGER NOT NULL, " +
                        "`month` TEXT NOT NULL, " +
                        "`status` TEXT NOT NULL, " +
                        "`txId` INTEGER, " +
                        "`amountMinor` INTEGER, " +
                        "`paidAt` INTEGER)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_plan_item_states_itemId_month` " +
                        "ON `plan_item_states` (`itemId`, `month`)"
                ).use { it.step() }
            }
        }

        /** v7→v8: objetivos de ahorro y sus aportes. */
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS `savings_goals` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`targetMinor` INTEGER NOT NULL, " +
                        "`currency` TEXT NOT NULL, " +
                        "`deadlineAt` INTEGER, " +
                        "`colorHex` TEXT, " +
                        "`isActive` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS `savings_contributions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`goalId` INTEGER NOT NULL, " +
                        "`amountMinor` INTEGER NOT NULL, " +
                        "`contributedAt` INTEGER NOT NULL, " +
                        "`txId` INTEGER)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE INDEX IF NOT EXISTS `index_savings_contributions_goalId` " +
                        "ON `savings_contributions` (`goalId`)"
                ).use { it.step() }
            }
        }

        /** v9→v10: suscripciones cargadas a mano. */
        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS `manual_subscriptions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`amountMinor` INTEGER NOT NULL, " +
                        "`currency` TEXT NOT NULL, " +
                        "`dayOfMonth` INTEGER NOT NULL, " +
                        "`isActive` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE INDEX IF NOT EXISTS `index_manual_subscriptions_dayOfMonth` " +
                        "ON `manual_subscriptions` (`dayOfMonth`)"
                ).use { it.step() }
            }
        }

        /** v10→v11: vínculo de una cuota con el pago que la marcó como pagada. */
        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare("ALTER TABLE installments ADD COLUMN paymentTxId INTEGER")
                    .use { it.step() }
                connection.prepare("ALTER TABLE installments ADD COLUMN paymentKind TEXT")
                    .use { it.step() }
                connection.prepare("ALTER TABLE installments ADD COLUMN linkedPrevCategory TEXT")
                    .use { it.step() }
            }
        }

        /** v11→v12: préstamos personales y sus cobros/pagos. */
        val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS `personal_loans` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`direction` TEXT NOT NULL, " +
                        "`personName` TEXT NOT NULL, " +
                        "`principalMinor` INTEGER NOT NULL, " +
                        "`currency` TEXT NOT NULL, " +
                        "`startedAt` INTEGER NOT NULL, " +
                        "`dueAt` INTEGER, " +
                        "`note` TEXT, " +
                        "`status` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`archived` INTEGER NOT NULL, " +
                        "`txId` INTEGER, " +
                        "`linkedPrevCategory` TEXT)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE INDEX IF NOT EXISTS `index_personal_loans_personName` " +
                        "ON `personal_loans` (`personName`)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS `personal_loan_payments` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`loanId` INTEGER NOT NULL, " +
                        "`amountMinor` INTEGER NOT NULL, " +
                        "`currency` TEXT NOT NULL, " +
                        "`paidAt` INTEGER NOT NULL, " +
                        "`txId` INTEGER, " +
                        "`note` TEXT, " +
                        "`linkedPrevCategory` TEXT)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE INDEX IF NOT EXISTS `index_personal_loan_payments_loanId` " +
                        "ON `personal_loan_payments` (`loanId`)"
                ).use { it.step() }
            }
        }

        /** v8→v9: reparto de un gasto en varias categorías. */
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare(
                    "CREATE TABLE IF NOT EXISTS `transaction_splits` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`txId` INTEGER NOT NULL, " +
                        "`categoryId` INTEGER, " +
                        "`amountMinor` INTEGER NOT NULL)"
                ).use { it.step() }
                connection.prepare(
                    "CREATE INDEX IF NOT EXISTS `index_transaction_splits_txId` " +
                        "ON `transaction_splits` (`txId`)"
                ).use { it.step() }
            }
        }

        /**
         * v6→v7: `dedupKey` pasa a ser ÚNICO (la ingesta ya no puede insertar la
         * misma operación dos veces) e icono por categoría.
         *
         * Antes de crear el índice se borran los duplicados que hayan quedado:
         * se conserva el registro más viejo de cada clave.
         */
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare(
                    "DELETE FROM transactions WHERE dedupKey IS NOT NULL AND id NOT IN (" +
                        "SELECT MIN(id) FROM transactions WHERE dedupKey IS NOT NULL GROUP BY dedupKey)"
                ).use { it.step() }
                connection.prepare("DROP INDEX IF EXISTS `index_transactions_dedupKey`").use { it.step() }
                connection.prepare(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_dedupKey` " +
                        "ON `transactions` (`dedupKey`)"
                ).use { it.step() }
                connection.prepare("ALTER TABLE categories ADD COLUMN iconKey TEXT").use { it.step() }
            }
        }

        /**
         * v5→v6: ficha de la tarjeta de crédito leída del portal. El límite ya
         * existía; se suman el disponible impreso, el pago mínimo y el día de
         * pago, que antes se perdían al no tener dónde guardarse.
         */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(connection: androidx.sqlite.SQLiteConnection) {
                connection.prepare("ALTER TABLE accounts ADD COLUMN creditAvailableMinor INTEGER").use { it.step() }
                connection.prepare("ALTER TABLE accounts ADD COLUMN minPaymentMinor INTEGER").use { it.step() }
                connection.prepare("ALTER TABLE accounts ADD COLUMN creditDueAt INTEGER").use { it.step() }
            }
        }
    }
    abstract fun categoryDao(): CategoryDao

        abstract fun accountDao(): AccountDao
    abstract fun transactionDao(): TransactionDao
    abstract fun balanceSnapshotDao(): BalanceSnapshotDao
    abstract fun transferPairDao(): TransferPairDao
    abstract fun currencyRateDao(): CurrencyRateDao
    abstract fun captureEventDao(): CaptureEventDao
    abstract fun installmentDao(): InstallmentDao
    abstract fun budgetDao(): BudgetDao
    abstract fun tagDao(): TagDao
    abstract fun categoryRuleDao(): CategoryRuleDao
    abstract fun planItemDao(): PlanItemDao
    abstract fun planItemStateDao(): PlanItemStateDao
    abstract fun savingsGoalDao(): SavingsGoalDao
    abstract fun splitDao(): SplitDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun personalLoanDao(): PersonalLoanDao
}
