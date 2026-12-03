package com.darkvex.labu.ai.gf.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInMcpRegistryTest {

    @Test
    fun allFourteenBuiltInMcpServersHaveUniqueIdsAndDescriptions() {
        val servers = BuiltInMcpServer.entries
        assertEquals(14, servers.size)
        assertEquals(14, servers.map { it.id }.toSet().size)
        assertEquals(14, servers.map { it.displayName }.toSet().size)
        assertTrue(servers.any { it == BuiltInMcpServer.BROWSER_MCP })
        assertTrue(servers.any { it == BuiltInMcpServer.TERMINAL_MCP })
        assertTrue(servers.any { it == BuiltInMcpServer.PLUGIN_MCP })
        assertTrue(servers.any { it == BuiltInMcpServer.GIT_MCP })
        assertTrue(servers.all { it.description.isNotBlank() })
    }
}
