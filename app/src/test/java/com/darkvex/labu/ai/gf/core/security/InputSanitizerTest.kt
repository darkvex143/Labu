package com.darkvex.labu.ai.gf.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class InputSanitizerTest {

    @Test
    fun validateUrlAllowsHttpsAndBlocksMetadataHost() {
        assertEquals("https://api.example.com/mcp", InputSanitizer.validateUrl("https://api.example.com/mcp"))
        assertNull(InputSanitizer.validateUrl("http://169.254.169.254/latest/meta-data"))
        assertNull(InputSanitizer.validateUrl("file:///etc/passwd"))
    }

    @Test
    fun resolveInsideJailBlocksPathTraversal() {
        val base = System.getProperty("java.io.tmpdir") ?: "."
        val root = File(base, "labu_jail_test")
        assertNull(InputSanitizer.resolveInsideJail(root, "../core/labu_config.json"))
        assertNotNull(InputSanitizer.resolveInsideJail(root, "reports/daily.txt"))
    }

    @Test
    fun sanitizeTextStripsControlCharacters() {
        val cleaned = InputSanitizer.sanitizeText("hello\u0000\u0007\nworld")
        assertEquals("hello\nworld", cleaned)
    }
}
