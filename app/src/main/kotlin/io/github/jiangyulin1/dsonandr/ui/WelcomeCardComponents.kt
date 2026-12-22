package io.github.jiangyulin1.dsonandr.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jiangyulin1.dsonandr.core.model.MentionEntity

/**
 * 面向开发者可配置的欢迎页引导卡片规格模型。
 * 开发者可直接调整 [WelcomeCardDefaults.cards] 中的文案、默认发送提示词、
 * 关联内置 Skill（[linkedSlashCmd]）或前置设备实体（[linkedMentions]），
 * 而无需改动主界面布局代码。
 */
data class WelcomeCardSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val prompt: String,
    val linkedSlashCmd: String? = null,
    val linkedMentions: List<MentionEntity> = emptyList(),
)

/** 欢迎页默认 2 张引导卡片配置（供开发者统一维护） */
object WelcomeCardDefaults {
    val cards: List<WelcomeCardSpec> = listOf(
        WelcomeCardSpec(
            id = "storage_overview",
            title = "帮我看看手机里哪些文件最占空间",
            subtitle = "只做安全扫描，列出建议后再由你决定",
            prompt = "帮我看看手机里哪些文件最占空间，别直接删，先用通俗的语言列出来给我看看。",
            linkedSlashCmd = "/存储清理",
        ),
        WelcomeCardSpec(
            id = "daily_writing",
            title = "帮我润色一段简洁的本周工作总结",
            subtitle = "日常写作、翻译、总结、问答随时可用",
            prompt = "你好，请先问我本周完成了哪些事情，然后帮我润色成一段简洁清晰的周报总结。",
        ),
    )
}

/**
 * 展示 [spec] 的标题和副标题，两行各自超长时显示省略号。
 * 点击时将完整配置交给 [onClick]，由调用方发送提示词及关联的技能和设备引用。
 */
@Composable
fun WelcomePromptCard(
    spec: WelcomeCardSpec,
    onClick: (WelcomeCardSpec) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = Color(0xFFF7F8FA),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Color(0xFFECEFF4)),
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick(spec) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = spec.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF111827),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = spec.subtitle,
                    fontSize = 12.sp,
                    color = Color(0xFF6B7280),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "›",
                fontSize = 18.sp,
                color = Color(0xFFD1D5DB),
            )
        }
    }
}
