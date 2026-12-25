package com.llpop.koil.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.llpop.koil.data.local.dao.KOiLPriceDao
import com.llpop.koil.data.local.dao.KOiLRecordDao
import com.llpop.koil.data.local.entity.KOiLPriceEntity
import com.llpop.koil.data.local.entity.KOiLRecordEntity

/**
 * KOiL's local database (the app's only database). Full mechanics: docs/fuel-price-database.md
 * (anchor chain / projection / seeding / stranding / purge / statistics basis / known boundaries).
 *
 * Data model (koil_prices): primary key (province, grade, effectiveDate); effectiveDate = the NDRC window day
 * + 1 day (windows take effect at "24:00"); price is CNY/L, and a stranded window stores the holding price; isStranded 0 = adjustment / 1 = stranded window.
 *
 * Seeding: one full load from the 2026 start (31 provinces × 4 grades × past windows, stranding included), then incremental by each new window day;
 * the database is never cleared across years (purge removes only fake dates in the current year and keeps earlier years).
 *
 * schema: the database file and the settings file are named separately; the two tables (koil_record / koil_prices) are the whole structure,
 * tables are created from the current entities on install, and exportSchema's 1.json is the schema baseline;
 * fallbackToDestructiveMigration is forbidden (a clear-the-database upgrade would lose data).
 *
 * Version rule: Room's version lives in the database file header. This repository is rebuilt from a single baseline (version 1, the current
 * code-valued schema, no upgrade history), so the tables are created from the current entities on install. From here on, every schema change
 * needs version+1 plus a migration and a migration unit test; a released version must never go down.
 *
 * "Migration unit test" means an instrumented test on `androidx.room:room-testing`'s MigrationTestHelper, opening the exported schema of
 * version N and N+1 side by side; nothing here can substitute for it, because a fresh install always creates the newest schema and never
 * runs the migration. The rule that matters operationally: version bump, Migration object, room-testing dependency and its test case all
 * land in the same PR -- splitting them means main carries a schema version nobody can upgrade to, and the crash only appears on a real
 * upgrade. `1.json` under app/schemas is committed on purpose: it is the only record of what a released database looks like.
 */
@Database(
    entities = [
        KOiLRecordEntity::class,
        KOiLPriceEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun KOiLRecordDao(): KOiLRecordDao
    abstract fun koilPriceDao(): KOiLPriceDao

    companion object {
        /** Separate database name: no file of that name exists on the device, so installing creates an empty database; it never reads or renames any existing data file */
        const val DB_NAME = "KOiL.db"

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME,
                )
                    // WAL: with bulk seeding/adjustment writes the overview query reads an old snapshot without blocking, avoiding "queries queue up and slow down during writes"
                    .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { instance = it }
            }
    }
}
