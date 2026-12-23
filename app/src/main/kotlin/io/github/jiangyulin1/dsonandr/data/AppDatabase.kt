package io.github.jiangyulin1.dsonandr.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        SessionEntity::class,
        ChatMessageEntity::class,
        AuditSnapshotEntity::class,
        SkillEntity::class,
        ToolDecisionCacheEntity::class,
        ApprovalRecordEntity::class,
        ModelProfileEntity::class,
        AppSettingEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun auditSnapshotDao(): AuditSnapshotDao
    abstract fun skillDao(): SkillDao
    abstract fun toolDecisionCacheDao(): ToolDecisionCacheDao
    abstract fun approvalRecordDao(): ApprovalRecordDao
    abstract fun modelProfileDao(): ModelProfileDao
    abstract fun appSettingsDao(): AppSettingsDao

    companion object {
        val callbacks = object : RoomDatabase.Callback() {
            override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                DatabaseMigrations.installProfileTriggers(db)
            }
        }
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "ds-on-andr.db",
            ).addMigrations(DatabaseMigrations.FROM_1_TO_2,DatabaseMigrations.FROM_2_TO_3)
                .addCallback(callbacks)
                .build()
                .also { instance = it }
        }
    }
}
