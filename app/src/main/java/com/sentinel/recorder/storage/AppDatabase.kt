package com.sentinel.recorder.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ChunkEntity::class,
        TagGroupEntity::class,
        TagGroupChunkCrossRef::class,
        SpeakerEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chunkDao(): ChunkDao
    abstract fun tagDao(): TagDao
    abstract fun speakerDao(): SpeakerDao

    companion object {
        const val DATABASE_NAME = "sentinel_recorder.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tag_groups` (
                        `id` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `note` TEXT NOT NULL,
                        `startTs` INTEGER NOT NULL,
                        `endTs` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tag_group_chunks` (
                        `groupId` TEXT NOT NULL,
                        `chunkId` TEXT NOT NULL,
                        PRIMARY KEY(`groupId`, `chunkId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tag_group_chunks_chunkId` ON `tag_group_chunks` (`chunkId`)"
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `speakers` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `displayName` TEXT NOT NULL,
                        `isPermanent` INTEGER NOT NULL,
                        `dayKey` TEXT NOT NULL,
                        `embeddingBytes` BLOB NOT NULL,
                        `sampleCount` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `lastSeenAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "ALTER TABLE `chunks` ADD COLUMN `speakerId` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE `chunks` ADD COLUMN `speakerLabel` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_chunks_status_startTs` ON `chunks` (`status`, `startTs`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tag_groups_startTs` ON `tag_groups` (`startTs`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_tag_group_chunks_chunkId` ON `tag_group_chunks` (`chunkId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_speakers_isPermanent_dayKey` ON `speakers` (`isPermanent`, `dayKey`)"
                )
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
