package io.github.jiangyulin1.dsonandr.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.jiangyulin1.dsonandr.core.agent.SkillLoader
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.*
import io.github.jiangyulin1.dsonandr.core.tools.BuiltinToolCatalog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PolicySkillsAndAuditTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val db=Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).addCallback(AppDatabase.callbacks).allowMainThreadQueries().build()
    @After fun close() { db.close() }

    @Test fun roomPolicyMigrationAndReloadActuallyChangeTheSafetyGate() = runBlocking {
        val legacy=context.getSharedPreferences("legacy-policy-test",Context.MODE_PRIVATE)
        legacy.edit().putBoolean("full_auto_authorize",true).commit()
        val store=RoomSafetyConfigurationStore(db,legacy)
        assertTrue(store.load().fullAutoAuthorize)
        assertFalse(legacy.contains("full_auto_authorize"))
        store.save(SafetyConfiguration(autoAllowReadOnly=false,allowSessionWaivers=false,extraProtectedPackages=setOf("com.private")))
        val reopened=RoomSafetyConfigurationStore(db)
        assertEquals(store.load(),reopened.load())
        val gate=DefaultSafetyGate(configurationProvider={reopened.load()})
        val registry=BuiltinToolCatalog.createDefaultRegistry()
        val readArgs=buildJsonObject { put("path","/sdcard/Download") }
        assertTrue(gate.evaluate(registry.get("file_list")!!,ToolInvocation("read","file_list",readArgs),GateEvaluationContext("s",true)) is GateDecision.ConfirmRequired)
        for (pkg in listOf("com.private","com.android.systemui")) {
            val args=buildJsonObject { put("package_name",pkg) }
            assertTrue(gate.evaluate(registry.get("ui_launch_app")!!,ToolInvocation("launch","ui_launch_app",args),GateEvaluationContext("s",true)) is GateDecision.HardBlock)
        }
        val args=buildJsonObject { put("package_name","com.demo"); put("op","READ_CLIPBOARD");put("mode","ignore") }
        assertTrue(gate.evaluate(registry.get("app_op_set")!!,ToolInvocation("write","app_op_set",args),
            GateEvaluationContext("s",true,sessionDomainWaivers=setOf("app_op_set:com.demo"))) is GateDecision.ConfirmRequired)
    }

    @Test fun skillEnablementAndImportedBodiesSurviveAStoreReload() = runBlocking {
        val builtin=SkillSpec("base","/base","base","scan","builtin body",setOf("file_list"))
        fun loader()=SkillLoader(listOf(builtin))
        val first=RoomSkillStore(db,loader(),setOf("file_list"))
        first.initialize(); first.setEnabled("base",false)
        first.importMarkdown("""
            ---
            id: custom-one
            slash: /custom
            title: Custom scan
            trigger: scan
            tools: file_list
            ---
            Read the selected directory.
        """.trimIndent())
        val secondLoader=loader(); val second=RoomSkillStore(db,secondLoader,setOf("file_list"))
        second.initialize()
        assertNull(secondLoader.getById("base"))
        assertEquals("Read the selected directory.",secondLoader.getById("custom-one")!!.markdownBody)
        assertFalse(second.state.value.single { it.id=="custom-one" }.isBuiltin)
        try {
            second.importMarkdown("---\nid: base\nslash: /base\n---\nattempted override")
            fail("builtin must be preserved")
        } catch (_: IllegalArgumentException) { }
        assertEquals("builtin body",db.skillDao().getById("base")!!.markdownBody)
        assertFalse(db.skillDao().getById("base")!!.enabled)
    }

    @Test fun auditPaginationIncludesOlderRecordsAndHandlesEqualTimestampsWithoutDuplicates() = runBlocking {
        repeat(75) { index ->
            db.auditSnapshotDao().insert(AuditSnapshotEntity(index.toString().padStart(3,'0'),
                if (index%2==0) "even" else "odd","file_patch_apply","/sdcard/demo", "HIGH","{}",createdAt=100))
        }
        val seen=mutableListOf<AuditSnapshotEntity>(); var cursor: AuditSnapshotEntity?=null
        while (true) {
            val page=db.auditSnapshotDao().getPage(null,cursor?.createdAt ?: Long.MAX_VALUE,cursor?.id ?: "\uffff",30)
            if (page.isEmpty()) break
            seen+=page;cursor=page.last()
        }
        assertEquals(75,seen.size)
        assertEquals(75,seen.map { it.id }.toSet().size)
        assertEquals("074",seen.first().id)
        assertEquals("000",seen.last().id)
        assertTrue(db.auditSnapshotDao().getPage("even",limit=100).all { it.sessionId=="even" })
        assertEquals(38,db.auditSnapshotDao().getPage("even",limit=100).size)
    }

    @Test fun databaseTriggersEnforceAtMostOneActiveModelEvenForDirectDaoWrites() = runBlocking {
        fun model(id: String)=ModelProfileEntity(id,id,"custom","https://example.com","test",isActive=true,updatedAt=1)
        db.modelProfileDao().upsert(model("one")); db.modelProfileDao().upsert(model("two"))
        assertEquals(listOf("two"),db.modelProfileDao().getAll().filter { it.isActive }.map { it.id })
        db.modelProfileDao().upsert(model("one"))
        assertEquals(listOf("one"),db.modelProfileDao().getAll().filter { it.isActive }.map { it.id })
    }
}
