package io.github.jiangyulin1.dsonandr.data

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.jiangyulin1.dsonandr.core.agent.CachedToolDecision
import io.github.jiangyulin1.dsonandr.core.model.AuditSnapshotRecord
import io.github.jiangyulin1.dsonandr.core.model.AuditStatus
import io.github.jiangyulin1.dsonandr.core.model.RiskLevel
import io.github.jiangyulin1.dsonandr.core.model.GateDecision
import io.github.jiangyulin1.dsonandr.core.model.ApprovalDecision
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PersistenceDatabaseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "persistence-test.db"
    private var database: AppDatabase? = null

    private fun open(): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .addMigrations(DatabaseMigrations.FROM_1_TO_2,DatabaseMigrations.FROM_2_TO_3).addCallback(AppDatabase.callbacks)
        .allowMainThreadQueries()
        .build().also { database = it }

    @After
    fun close() {
        database?.close()
        context.deleteDatabase(name)
    }

    @Test
    fun versionOneMigrationPreservesEveryLegacyTable() = runBlocking {
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            val sql = javaClass.getResource("/database-v1.sql")!!.readText()
                .lineSequence().filterNot { it.startsWith("--") }.joinToString("\n")
            sql.split(';').filter { it.isNotBlank() }.forEach { old.execSQL(it) }
            old.execSQL("INSERT INTO sessions VALUES ('s','old title','COMPLETED',0,NULL,1)")
            old.execSQL("INSERT INTO chat_messages VALUES ('m','s','USER','hello','[]','[]','[]',1)")
            old.execSQL("INSERT INTO audit_snapshots VALUES ('a','s','app_op_set','com.demo','MEDIUM','{}',NULL,NULL,'APPLIED',1)")
            old.execSQL("INSERT INTO skills VALUES ('skill','/skill','title','trigger','body','[]',1,1)")
            old.execSQL("INSERT INTO tool_decision_cache VALUES ('cache','intent','context','plan',3,1000)")
            old.execSQL("INSERT INTO approval_records VALUES ('approval','s','HIGH',1,'title','detail','DENY',1,2)")
            old.version = 1
        }
        val db = open()
        assertEquals("old title", db.sessionDao().getById("s")!!.title)
        assertEquals("hello", db.chatMessageDao().getForSession("s").single().content)
        assertEquals("APPLIED", db.auditSnapshotDao().getById("a")!!.status)
        assertEquals("body", db.skillDao().getById("skill")!!.markdownBody)
        assertEquals(3, db.toolDecisionCacheDao().getByKey("cache")!!.hitCount)
        assertEquals("DENY", db.approvalRecordDao().getById("approval")!!.decision)
        db.modelProfileDao().upsert(ModelProfileEntity("p","model","custom","https://example.com","m",updatedAt=3))
        assertEquals("p", db.modelProfileDao().getAll().single().id)
        assertEquals(3, db.openHelper.writableDatabase.version)
    }

    @Test
    fun deletingSessionCascadesMessagesAndApprovalsButRetainsAudit() = runBlocking {
        val db = open()
        db.sessionDao().upsert(SessionEntity("s","title","IDLE",updatedAt=1))
        db.chatMessageDao().insert(ChatMessageEntity("m","s","USER","hello",createdAt=1))
        db.approvalRecordDao().insert(ApprovalRecordEntity("p","s","HIGH",true,"title","detail",createdAt=1))
        db.auditSnapshotDao().insert(AuditSnapshotEntity("a","s","tool","target","HIGH","{}",createdAt=1))
        db.sessionDao().deleteById("s")
        assertTrue(db.chatMessageDao().getForSession("s").isEmpty())
        assertNull(db.approvalRecordDao().getById("p"))
        assertNotNull(db.auditSnapshotDao().getById("a"))
    }

    @Test
    fun storesPersistStatusAndCacheExpiryAcrossReopen() = runBlocking {
        var db = open()
        val record = AuditSnapshotRecord("a","s","tool","target",RiskLevel.MEDIUM,"{\"mode\":\"allow\"}",createdAt=1)
        val audits = RoomAuditSnapshotStore(db.auditSnapshotDao())
        audits.save(record)
        audits.updateStatus("a",AuditStatus.APPLIED,"{\"mode\":\"ignore\"}")
        audits.updateStatus("a",AuditStatus.ROLLED_BACK,null)
        val cache = RoomDecisionCacheStore(db.toolDecisionCacheDao())
        cache.put(CachedToolDecision("k","intent","context","plan",0,100))
        assertEquals(1, cache.lookup("k",99)!!.hitCount)
        db.close()
        db = open()
        val restored = RoomAuditSnapshotStore(db.auditSnapshotDao()).getById("a")!!
        assertEquals(AuditStatus.ROLLED_BACK, restored.status)
        assertEquals("{\"mode\":\"ignore\"}", restored.afterStateJson)
        assertNull(RoomDecisionCacheStore(db.toolDecisionCacheDao()).lookup("k",100))
        assertNull(db.toolDecisionCacheDao().getByKey("k"))
    }

    @Test
    fun pendingApprovalCanOnlyBeResolvedOnce() = runBlocking {
        val db = open()
        db.sessionDao().upsert(SessionEntity("s","title","IDLE",updatedAt=1))
        db.approvalRecordDao().insert(ApprovalRecordEntity("p","s","HIGH",true,"title","detail",createdAt=1))
        assertEquals(1, db.approvalRecordDao().resolve("p","ALLOW_ONCE",2))
        assertEquals(0, db.approvalRecordDao().resolve("p","DENY",3))
        assertEquals("ALLOW_ONCE", db.approvalRecordDao().getById("p")!!.decision)
    }

    @Test
    fun approvalRepositoryPersistsBeforeSessionWriteAndReconcilesInterruptedRequests() = runBlocking {
        val db = open()
        val store = RoomApprovalRecordStore(db) { 10L }
        val request = GateDecision.ConfirmRequired("p","s",RiskLevel.HIGH,true,"title","detail")
        store.save(request,1)
        assertNotNull(db.sessionDao().getById("s"))
        assertNull(db.approvalRecordDao().getById("p")!!.decision)
        db.auditSnapshotDao().insert(AuditSnapshotEntity("pending","s","tool","target","HIGH","{}",createdAt=1))
        val afterRestart = RoomApprovalRecordStore(db) { 20L }
        afterRestart.recoverInterrupted()
        assertEquals("TIMEOUT",db.approvalRecordDao().getById("p")!!.decision)
        assertEquals("UNKNOWN",db.auditSnapshotDao().getById("pending")!!.status)
        afterRestart.save(request.copy(approvalId="p2"),21)
        afterRestart.resolve("p2",ApprovalDecision.ALLOW_ONCE,22)
        assertEquals("ALLOW_ONCE",db.approvalRecordDao().getById("p2")!!.decision)
        assertEquals(22L,db.approvalRecordDao().getById("p2")!!.resolvedAt)
    }

    @Test
    fun versionTwoMigrationPreservesProfilesAndRepairsDuplicateActivation() = runBlocking {
        val path=context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path,null).use { old ->
            val sql=javaClass.getResource("/database-v2.sql")!!.readText().lineSequence().filterNot { it.startsWith("--") }.joinToString("\n")
            sql.split(';').filter { it.isNotBlank() }.forEach { old.execSQL(it) }
            old.execSQL("INSERT INTO model_profiles VALUES ('older','old','custom','https://old.example','m',12,1,1)")
            old.execSQL("INSERT INTO model_profiles VALUES ('newer','new','custom','https://new.example','m',12,1,2)")
            old.version=2
        }
        val db=open()
        assertEquals(2,db.modelProfileDao().getAll().size)
        assertEquals(listOf("newer"),db.modelProfileDao().getAll().filter { it.isActive }.map { it.id })
        db.appSettingsDao().put(AppSettingEntity("test","{}",1))
        assertEquals("{}",db.appSettingsDao().get("test")!!.valueJson)
        assertEquals(3,db.openHelper.writableDatabase.version)
    }

    @Test
    fun unsupportedDowngradeFailsWithoutDestroyingData() {
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use {
            it.execSQL("CREATE TABLE sentinel (value TEXT)")
            it.execSQL("INSERT INTO sentinel VALUES ('keep')")
            it.version = 4
        }
        assertThrows(IllegalStateException::class.java) { open().openHelper.writableDatabase }
        database?.close()
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use {
            it.rawQuery("SELECT value FROM sentinel", null).use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals("keep", rows.getString(0))
            }
        }
    }
}
