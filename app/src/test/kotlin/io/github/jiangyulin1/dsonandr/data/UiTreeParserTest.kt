package io.github.jiangyulin1.dsonandr.data

import android.app.Application
import io.github.jiangyulin1.dsonandr.channel.UiTreeParser
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UiTreeParserTest {
    private fun tree(node: String) = """<?xml version="1.0"?><hierarchy>$node</hierarchy>"""
    private val ordinary = """<node package="com.demo" class="android.widget.Button" text="继续" clickable="true" bounds="[10,20][110,80]"/>"""

    @Test fun normalTreePreservesBoundsAndTargetLabel() {
        val result = UiTreeParser.parse(tree(ordinary))
        assertTrue(result.ok)
        assertEquals(10, result.nodes.single().left)
        assertEquals(80, result.nodes.single().bottom)
        assertEquals("继续", result.nodes.single().text)
    }

    @Test fun malformedAndPartialTreesAreNeverReportedAsSafe() {
        for (xml in listOf("not xml", "<hierarchy>", "<hierarchy/>", tree(ordinary).dropLast(3),
            "<!DOCTYPE hierarchy [<!ENTITY x 'bad'>]><hierarchy/>")) {
            val result = UiTreeParser.parse(xml)
            assertFalse(xml, result.ok)
            assertTrue(result.nodes.isEmpty())
        }
    }

    @Test fun verificationFieldWithoutPasswordAttributeIsRedacted() {
        val field = """<node package="com.demo" class="android.widget.EditText" text="fake-code-123456" content-desc="验证码" bounds="[0,80][300,160]"/>"""
        val result = UiTreeParser.parse(tree(ordinary + field))
        assertTrue(result.ok)
        assertTrue(result.isSensitiveScreen)
        assertEquals("••••", result.nodes.last().text)
        assertTrue(result.nodes.last().isPassword)
        assertFalse(result.nodes.any { "123456" in it.text })
    }
}
