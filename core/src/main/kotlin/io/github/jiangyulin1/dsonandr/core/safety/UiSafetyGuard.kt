package io.github.jiangyulin1.dsonandr.core.safety

import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

data class UiSafetyAssessment(val sensitive: Boolean, val confirmation: Boolean, val preview: String)

object UiSafetyGuard {
    private val dangerous = listOf("删除", "卸载", "付款", "支付", "清空", "恢复出厂", "转账", "购买", "delete", "uninstall", "pay", "purchase", "erase")
    fun assess(tree: UiNodeTree, toolName: String, args: JsonObject, policy: BlacklistPolicy): UiSafetyAssessment {
        check(tree.ok) { "无法确认当前屏幕安全" }
        val sensitive = tree.isSensitiveScreen || tree.nodes.any { it.isPassword } ||
            tree.packageName?.let { policy.isTargetForbidden(it, true) } == true
        if (toolName != "ui_tap") return UiSafetyAssessment(sensitive, false, "")
        val x = requireNotNull(args["x"]?.jsonPrimitive?.intOrNull)
        val y = requireNotNull(args["y"]?.jsonPrimitive?.intOrNull)
        require(x >= 0 && y >= 0)
        val hits = tree.nodes.filter { node ->
            if (node.left != null && node.top != null && node.right != null && node.bottom != null)
                x >= node.left && x < node.right && y >= node.top && y < node.bottom
            else x == node.centerX && y == node.centerY
        }
        val labels = hits.map { it.text }.filter { it.isNotBlank() }
        val dangerousHit = labels.any { label -> dangerous.any { it in label.lowercase() } }
        return UiSafetyAssessment(sensitive, dangerousHit || hits.none { it.clickable },
            "实际点击：($x, $y)\n前台应用：${tree.packageName ?: "未知"}\n控件：${labels.joinToString(" / ").ifBlank { "无法匹配，需人工核对坐标" }}")
    }

    fun fingerprint(tree: UiNodeTree): String = Json.encodeToString(tree.copy(screenshotBase64 = null))
}
