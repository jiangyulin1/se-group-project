package io.github.jiangyulin1.dsonandr.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.jiangyulin1.dsonandr.DsOnAndrApp
import io.github.jiangyulin1.dsonandr.service.AgentHostService

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startHostService()
        val container = (application as DsOnAndrApp).container
        routeApprovalIntent(intent)
        setContent {
            DsOnAndrTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MainConsoleScreen(container = container)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeApprovalIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        (application as DsOnAndrApp).container.consoleState.setAppForeground(true)
    }

    override fun onPause() {
        (application as DsOnAndrApp).container.consoleState.setAppForeground(false)
        super.onPause()
    }

    private fun routeApprovalIntent(intent: Intent?) {
        val sessionId = intent?.getStringExtra(AgentHostService.EXTRA_SESSION_ID) ?: return
        (application as DsOnAndrApp).container.consoleState.selectSession(sessionId)
        intent.removeExtra(AgentHostService.EXTRA_SESSION_ID)
    }

    private fun startHostService() {
        val intent = Intent(this, AgentHostService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
    }
}

@Composable
fun DsOnAndrTheme(content: @Composable () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme.copy(
        primary = Color(0xFF4D6BFE),
        background = Color(0xFFFFFFFF),
        surface = Color(0xFFF6F8FA),
    )
    MaterialTheme(colorScheme = colorScheme, content = content)
}
