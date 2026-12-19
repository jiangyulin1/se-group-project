package io.github.jiangyulin1.dsonandr.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 应用主入口占位边界（Day 2 由前端 UI 工程师 mengchuya111 扩展为 DeepSeek 极简风格主画布、抽屉与双配置窗）。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            DsOnAndrTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PlaceholderConsole()
                }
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

@Composable
private fun PlaceholderConsole() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = "ds-on-andr", style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "核心多智能体模块已接入 · 等待 UI 与 Shizuku 模块合流",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
