package io.github.jiangyulin1.dsonandr.channel

import io.github.jiangyulin1.dsonandr.core.model.UiNode
import io.github.jiangyulin1.dsonandr.core.model.UiNodeTree
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader

/** A partial or malformed tree is never a successful safety observation. */
object UiTreeParser {
    private val bounds = Regex("""\[(\d+),(\d+)]\[(\d+),(\d+)]""")
    private val sensitiveWords = listOf("密码", "验证码", "支付", "付款", "安全码", "安全验证",
        "cvv", "password", "passcode", "verification code", "one-time", "otp")

    fun parse(xml: String): UiNodeTree = try {
        require(xml.length <= 262_144 && !xml.contains("<!DOCTYPE", ignoreCase = true))
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        parser.setInput(StringReader(xml))
        val nodes = mutableListOf<UiNode>()
        var pkg: String? = null
        var sensitive = false
        var rootFound = false
        var nodeCount = 0
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                if (!rootFound) { require(parser.name == "hierarchy"); rootFound = true }
                if (parser.name == "node") {
                    require(++nodeCount <= 10_000)
                    fun attr(name: String) = parser.getAttributeValue(null, name).orEmpty()
                    if (pkg == null) pkg = attr("package").takeIf { it.isNotBlank() }
                    val text = attr("text")
                    val description = attr("content-desc")
                    val resource = attr("resource-id")
                    val editable = attr("class").contains("EditText", ignoreCase = true)
                    val clickable = attr("clickable") == "true"
                    val password = attr("password") == "true"
                    val metadata = "$text $description $resource".lowercase()
                    val keyword = sensitiveWords.any { it in metadata }
                    sensitive = sensitive || password || keyword
                    val label = text.ifBlank { description }
                    if (clickable || editable || label.isNotBlank()) {
                        val values = requireNotNull(bounds.matchEntire(attr("bounds"))).groupValues.drop(1).map { it.toInt() }
                        val (left, top, right, bottom) = values
                        require(right > left && bottom > top)
                        nodes += UiNode(id = nodes.size + 1,
                            role = if (editable) "输入框" else if (clickable) "按钮" else "文本",
                            text = if (password || keyword && editable) "••••" else label.take(128),
                            resourceId = resource.takeIf { it.isNotBlank() }, clickable = clickable, editable = editable,
                            isPassword = password || keyword && editable, centerX = left + (right - left) / 2,
                            centerY = top + (bottom - top) / 2, left = left, top = top, right = right, bottom = bottom)
                    }
                }
            }
            parser.next()
        }
        require(rootFound && !pkg.isNullOrBlank() && nodes.isNotEmpty())
        // A nearby label may identify an otherwise unlabelled verification field.
        val masked = if (sensitive) nodes.map { if (it.editable) it.copy(text = "••••", isPassword = true) else it } else nodes
        UiNodeTree(ok = true, packageName = pkg, isSensitiveScreen = sensitive, nodes = masked)
    } catch (_: Exception) {
        UiNodeTree(ok = false, errorCode = "ERR_UI_DUMP_INVALID")
    }
}
