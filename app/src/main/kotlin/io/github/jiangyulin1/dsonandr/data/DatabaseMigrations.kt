package io.github.jiangyulin1.dsonandr.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object DatabaseMigrations {
    val FROM_2_TO_3 = object : Migration(2,3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `app_settings` (`key` TEXT NOT NULL, `valueJson` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))")
            db.execSQL("UPDATE model_profiles SET isActive=0 WHERE isActive=1 AND id NOT IN (SELECT id FROM model_profiles WHERE isActive=1 ORDER BY updatedAt DESC, id ASC LIMIT 1)")
            installProfileTriggers(db)
        }
    }

    fun installProfileTriggers(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TRIGGER IF NOT EXISTS model_profiles_single_active_insert AFTER INSERT ON model_profiles WHEN NEW.isActive=1 BEGIN UPDATE model_profiles SET isActive=0 WHERE id<>NEW.id AND isActive=1; END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS model_profiles_single_active_update AFTER UPDATE OF isActive ON model_profiles WHEN NEW.isActive=1 BEGIN UPDATE model_profiles SET isActive=0 WHERE id<>NEW.id AND isActive=1; END")
    }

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
