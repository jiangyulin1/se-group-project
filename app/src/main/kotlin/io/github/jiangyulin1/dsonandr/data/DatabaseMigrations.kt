package io.github.jiangyulin1.dsonandr.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object DatabaseMigrations {
    /** Version 1 already contains the other six tables. Preserve every existing row. */
    val FROM_1_TO_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""
                CREATE TABLE IF NOT EXISTS `model_profiles` (
                    `id` TEXT NOT NULL, `name` TEXT NOT NULL, `presetId` TEXT NOT NULL,
                    `baseUrl` TEXT NOT NULL, `modelId` TEXT NOT NULL,
                    `maxContextTurns` INTEGER NOT NULL, `isActive` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`)
                )
            """.trimIndent())
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_model_profiles_isActive` ON `model_profiles` (`isActive`)")
        }
    }
}
