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
    ],
    version = 2,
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

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "ds-on-andr.db",
            ).addMigrations(DatabaseMigrations.FROM_1_TO_2)
                .build()
                .also { instance = it }
        }
    }
}
