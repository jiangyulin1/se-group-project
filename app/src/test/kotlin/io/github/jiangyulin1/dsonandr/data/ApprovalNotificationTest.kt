package io.github.jiangyulin1.dsonandr.data

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.jiangyulin1.dsonandr.service.AgentHostService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[34])
class ApprovalNotificationTest {
    @Test fun pendingIntentIdentityDoesNotCollideEvenWhenRequestIdsHaveTheSameHash() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Aa".hashCode(),"BB".hashCode())
        val first=AgentHostService.approvalIntent(context,"first-session","Aa")
        val second=AgentHostService.approvalIntent(context,"second-session","BB")
        assertFalse(first.filterEquals(second))
        assertEquals("first-session",first.getStringExtra(AgentHostService.EXTRA_SESSION_ID))
        assertEquals("second-session",second.getStringExtra(AgentHostService.EXTRA_SESSION_ID))
        assertTrue(first.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertTrue(first.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
