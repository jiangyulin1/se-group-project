package io.github.jiangyulin1.dsonandr.data

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.jiangyulin1.dsonandr.core.agent.*
import io.github.jiangyulin1.dsonandr.core.channel.MockShizukuChannel
import io.github.jiangyulin1.dsonandr.core.model.*
import io.github.jiangyulin1.dsonandr.core.safety.*
import io.github.jiangyulin1.dsonandr.core.tools.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SessionPersistenceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "session-recovery-test.db"
    private var database: AppDatabase? = null
    private val scopes = mutableListOf<CoroutineScope>()
    private fun open() = Room.databaseBuilder(context,AppDatabase::class.java,name)
        .addMigrations(DatabaseMigrations.FROM_1_TO_2,DatabaseMigrations.FROM_2_TO_3).addCallback(AppDatabase.callbacks).allowMainThreadQueries().build().also { database=it }
    private val profile = ModelProfile("p","test","custom","https://example.com","test")
    private val prerequisite = DevicePrerequisite("test",34,ChannelStatus(ChannelState.READY))

    private class RecordingLlm : LlmClient {
        val requests = mutableListOf<List<LlmMessage>>()
        override fun streamChat(profile: ModelProfile, apiKey: String, messages: List<LlmMessage>, tools: List<ToolSchema>): Flow<LlmStreamEvent> {
            requests += messages.toList()
            return flowOf(LlmStreamEvent.Completed(LlmMessage("assistant","已记录这次上下文")))
        }
        override suspend fun probeConnection(profile: ModelProfile, apiKey: String): ProbeConnectionResult = error("unused")
    }

    private fun runtime(store: SessionPersistence, client: LlmClient): AgentRuntimeCoordinator {
        val channel = MockShizukuChannel()
        val skills = SkillLoader(listOf(SkillSpec("perm-audit","/权限审计","权限审计","权限","检查权限")))
        val registry = BuiltinToolCatalog.createDefaultRegistry()
        val assembler = ContextAssembler(skills)
        val gateway = ToolExecutionGateway(registry,channel,DefaultSafetyGate(),DeviceResourceArbitrator(),assembler)
        val scope = CoroutineScope(SupervisorJob()+Dispatchers.Default).also { scopes += it }
        return AgentRuntimeCoordinator(CoordinatorAgent(client,assembler,registry,skills,gateway),channel,scope,store)
    }

    @After fun close() { scopes.forEach { it.cancel() }; database?.close(); context.deleteDatabase(name) }

    @Test fun reopenedDatabaseRestoresMentionsSkillsAndConversationIntoTheNextModelRequest() = runBlocking {
        var db = open()
        val first = runtime(RoomSessionStore(db),RecordingLlm())
        first.awaitRestored()
        val id = first.createSession("历史会话")
        first.submitPrompt(id,"检查这个应用的权限",profile,"",prerequisite,
            mentions=listOf(MentionEntity.AppMention("演示应用","com.demo.app")),explicitSlashCmd="/权限审计").join()
        assertEquals(SessionState.COMPLETED,first.sessionSummaries.value.single { it.sessionId==id }.state)
        db.close()
        db = open()
        val client = RecordingLlm()
        val second = runtime(RoomSessionStore(db),client)
        second.awaitRestored()
        val history = second.history(id)
        assertEquals(2,history.size)
        assertEquals("com.demo.app",(history.first().mentions.single() as MentionEntity.AppMention).packageName)
        assertTrue("perm-audit" in history.last().loadedSkills)
        second.submitPrompt(id,"继续刚才的话题",profile,"",prerequisite).join()
        val sent = client.requests.single()
        assertTrue(sent.any { it.role=="user" && "com.demo.app" in it.content.orEmpty() })
        assertTrue(sent.any { it.role=="assistant" && "已记录这次上下文" in it.content.orEmpty() })
    }

    @Test fun interruptedSessionRestoresTraceMetadataAsInterruptedWithoutResumingExecution() = runBlocking {
        val db = open(); val store=RoomSessionStore(db)
        val summary=SessionSummary("s","interrupted",SessionState.WAITING_APPROVAL,1,"old",1)
        val trace=SubAgentTrace("task",SubAgentRole.PERMISSION_AUDITOR,"检查",SubAgentStatus.RUNNING)
        store.save(summary,ChatMessage("m","s",ChatRole.ASSISTANT,"",subAgentTraces=listOf(trace),createdAt=1))
        val client=RecordingLlm(); val runtime=runtime(store,client)
        runtime.awaitRestored()
        val restored=runtime.sessionSummaries.value.single()
        assertEquals(SessionState.CANCELLED,restored.state)
        assertNull(restored.pendingApprovalId)
        assertEquals(0,restored.activeSubAgentCount)
        assertEquals(SubAgentStatus.FAILED,runtime.history("s").single().subAgentTraces.single().status)
        assertTrue(client.requests.isEmpty())
        assertEquals("CANCELLED",db.sessionDao().getById("s")!!.state)
    }

    @Test fun deletePreventsLateWritesFromResurrectingTheSession() = runBlocking {
        val db=open(); val store=RoomSessionStore(db)
        val summary=SessionSummary("s","title",SessionState.COMPLETED,updatedAt=1)
        val message=ChatMessage("m","s",ChatRole.USER,"hello",createdAt=1)
        store.save(summary,message)
        store.delete("s")
        try { store.save(summary.copy(updatedAt=2),message.copy(id="late")); fail("late save must fail") }
        catch (_: IllegalStateException) { }
        assertNull(db.sessionDao().getById("s"))
        assertTrue(db.chatMessageDao().getForSession("s").isEmpty())
    }
}
