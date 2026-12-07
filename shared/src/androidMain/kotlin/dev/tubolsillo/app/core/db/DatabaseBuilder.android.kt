package dev.tubolsillo.app.core.db

import androidx.room.Room
import androidx.room.RoomDatabase
import org.koin.core.context.GlobalContext

actual fun getDatabaseBuilder(): RoomDatabase.Builder<TubolsilloDatabase> {
    val context = GlobalContext.get().get<android.content.Context>()
    // Normalmente ya terminó: la UI no compone la app hasta que el bootstrap
    // resuelve. Si un worker lo pide antes, espera (nunca en el hilo principal).
    val startup = DatabaseBootstrap.awaitBlocking(context)
    val driver = when (startup) {
        is DatabaseStartup.Ready -> startup.driver
        is DatabaseStartup.Blocked -> throw DatabaseKeyUnavailableException(startup.message)
    }
    return Room.databaseBuilder(
        context,
        TubolsilloDatabase::class.java,
        "tubolsillo.db",
    ).addMigrations(
        TubolsilloDatabase.MIGRATION_1_2,
        TubolsilloDatabase.MIGRATION_2_3,
        TubolsilloDatabase.MIGRATION_3_4,
        TubolsilloDatabase.MIGRATION_4_5,
        TubolsilloDatabase.MIGRATION_5_6,
        TubolsilloDatabase.MIGRATION_6_7,
        TubolsilloDatabase.MIGRATION_7_8,
        TubolsilloDatabase.MIGRATION_8_9,
        TubolsilloDatabase.MIGRATION_9_10,
        TubolsilloDatabase.MIGRATION_10_11,
        TubolsilloDatabase.MIGRATION_11_12,
    )
        // Room 2.8 abre con el driver de androidx.sqlite; openHelperFactory
        // (y su SupportOpenHelperFactory) no convive con setDriver. El driver
        // de SQLCipher implementa SQLiteDriver, inTransaction y el pool, así
        // que transacciones y flujos siguen usando la misma vía que SQLite.
        .setDriver(driver)
}
