package com.telefam.company.android.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class InMemoryOfflineStore(
    val dao: TelefamLocalDao,
    private val onClose: () -> Unit
) {
    fun close() = onClose()
}

@Database(
    entities = [
        CachedProfileEntity::class,
        PendingUploadEntity::class,
        CachedContactEntity::class,
        ContactsSyncStateEntity::class,
        PendingFollowActionEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class TelefamLocalDatabase : RoomDatabase() {
    abstract fun telefamDao(): TelefamLocalDao

    companion object {
        @Volatile
        private var instance: TelefamLocalDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_contacts` (
                        `cacheKey` TEXT NOT NULL,
                        `ownerUserId` TEXT NOT NULL,
                        `targetUserId` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `handle` TEXT NOT NULL,
                        `avatarUrl` TEXT,
                        `countryIso` TEXT NOT NULL,
                        `countryName` TEXT NOT NULL,
                        `relationship` TEXT NOT NULL,
                        `mutualCount` INTEGER NOT NULL,
                        `suggestionScore` INTEGER NOT NULL,
                        `updatedAtEpochMillis` INTEGER NOT NULL,
                        `cachedAtEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`cacheKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cached_contacts_ownerUserId_relationship` " +
                        "ON `cached_contacts` (`ownerUserId`, `relationship`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cached_contacts_ownerUserId_countryIso` " +
                        "ON `cached_contacts` (`ownerUserId`, `countryIso`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cached_contacts_ownerUserId_suggestionScore` " +
                        "ON `cached_contacts` (`ownerUserId`, `suggestionScore`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `contacts_sync_state` (
                        `ownerUserId` TEXT NOT NULL,
                        `lastSyncedEpochMillis` INTEGER NOT NULL,
                        `availableCountriesJson` TEXT NOT NULL,
                        PRIMARY KEY(`ownerUserId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pending_follow_actions` (
                        `targetKey` TEXT NOT NULL,
                        `ownerUserId` TEXT NOT NULL,
                        `targetUserId` TEXT NOT NULL,
                        `actionType` TEXT NOT NULL,
                        `previousRelationship` TEXT NOT NULL,
                        `optimisticRelationship` TEXT NOT NULL,
                        `createdAtEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`targetKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_pending_follow_actions_ownerUserId_createdAtEpochMillis` " +
                        "ON `pending_follow_actions` (`ownerUserId`, `createdAtEpochMillis`)"
                )
            }
        }

        fun getInstance(context: Context): TelefamLocalDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TelefamLocalDatabase::class.java,
                    "telefam_offline_cache.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }

        fun openInMemoryForTest(context: Context): InMemoryOfflineStore {
            val db = Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                TelefamLocalDatabase::class.java
            )
                .allowMainThreadQueries()
                .build()
            return InMemoryOfflineStore(dao = db.telefamDao(), onClose = { db.close() })
        }
    }
}
