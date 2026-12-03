package com.darkvex.labu.ai.gf.ui.components

import android.widget.FrameLayout
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.darkvex.labu.ai.gf.brain.AgentMessageRecord
import com.darkvex.labu.ai.gf.brain.JarvisTaskRecord
import com.darkvex.labu.ai.gf.browser.WebViewBrowserSnapshot
import com.darkvex.labu.ai.gf.mcp.McpServerOverview
import com.darkvex.labu.ai.gf.mcp.ToolVerificationItem
import com.darkvex.labu.ai.gf.ui.LabuUiState
import kotlinx.coroutines.flow.StateFlow

interface LabuOsUiController {
    val webViewSnapshotFlow: StateFlow<WebViewBrowserSnapshot>
    val jarvisQueueFlow: StateFlow<List<JarvisTaskRecord>>
    val agentMessagesFlow: StateFlow<List<AgentMessageRecord>>
    val hotReloadEpochFlow: StateFlow<Long>
    val mcpServers: StateFlow<List<McpServerOverview>>
    val promptDocContent: StateFlow<String>
    val promptBackups: StateFlow<List<String>>

    fun loadSuperAdminPrompts(format: String)
    fun saveSuperAdminPrompt(newPrompt: String, format: String)
    fun writeRawPromptFile(format: String, rawContent: String)
    fun backupSuperAdminPrompt(format: String)
    fun restorePromptBackup(filename: String, format: String)
    fun updateRuntimePermissions(allowDevice: Boolean, allowNet: Boolean, allowTg: Boolean, superAdminOn: Boolean)
    fun updateHybridBridge(enabled: Boolean, baseUrl: String)
    fun updateWakeWordAndTts(wakeWordEnabled: Boolean, wakePhrase: String, ttsFallback: Boolean)
    fun installPlugin(name: String, category: String, description: String)
    fun togglePlugin(id: String, enabled: Boolean)
    fun removePlugin(id: String)
    fun hotReloadPlugins()
    fun addMcpServerExtended(name: String, url: String, transport: String, bearer: String, command: String)
    fun removeMcpServer(id: String)
    fun restartMcpServer(id: String)
    fun attachBrowserHost(containerView: FrameLayout)
    fun detachBrowserHost()
    fun openNewBrowserTab(url: String)
    fun switchBrowserTab(tabId: String)
    fun closeBrowserTab(tabId: String)
    fun navigateWebView(urlOrQuery: String)
    fun browserGoBack()
    fun browserReload()
    fun browserScreenshot()
    fun browserEvalJs(script: String)
}

@Composable
fun SolidTabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(
        targetValue = if (selected) LabuColors.PrimaryBlue else Color.White,
        label = "tab_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) Color.White else LabuColors.InkDark,
        label = "tab_fg"
    )
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, if (selected) LabuColors.PrimaryBlue else Color(0xFFD6DDF3), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

@Composable
fun FullWebViewBrowserPopup(
    snapshot: WebViewBrowserSnapshot,
    diagnosticNote: String,
    onAttachHost: (FrameLayout) -> Unit,
    onDetachHost: () -> Unit,
    onNewTab: (String) -> Unit,
    onSwitchTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onNavigate: (String) -> Unit,
    onGoBack: () -> Unit,
    onReload: () -> Unit,
    onScreenshot: () -> Unit,
    onEvalJs: (String) -> Unit,
    onDownloadUrl: (String) -> Unit
) {
    val activeTab = snapshot.tabs.firstOrNull { it.id == snapshot.activeTabId }
    var addressInput by rememberSaveable(snapshot.activeTabId) {
        mutableStateOf(activeTab?.url ?: "https://duckduckgo.com")
    }
    var subMode by rememberSaveable { mutableStateOf("VIEW") } // VIEW | JS | CONSOLE | NET
    var jsCode by rememberSaveable { mutableStateOf("document.title + ' | links=' + document.links.length") }

    LaunchedEffect(activeTab?.url) {
        val urlNow = activeTab?.url
        if (!urlNow.isNullOrBlank()) {
            addressInput = urlNow
        }
    }

    DisposableEffect(Unit) {
        onDispose { onDetachHost() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Multi-Tab strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            snapshot.tabs.forEach { tab ->
                val isSelected = tab.id == snapshot.activeTabId
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSelected) LabuColors.PrimaryBlue else Color.White)
                        .border(1.dp, if (isSelected) LabuColors.PrimaryBlue else Color(0xFFD6DDF3), RoundedCornerShape(14.dp))
                        .clickable { onSwitchTab(tab.id) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tab.title.ifBlank { "Tab" }.take(14),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSelected) Color.White else LabuColors.InkDark,
                        maxLines = 1
                    )
                    if (snapshot.tabs.size > 1) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "×",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSelected) Color.White else LabuColors.CoralRed,
                            modifier = Modifier.clickable { onCloseTab(tab.id) }
                        )
                    }
                }
            }
            SolidTabChip("+ Tab", false) { onNewTab("https://duckduckgo.com") }
        }

        // URL & Actions row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = addressInput,
                onValueChange = { addressInput = it },
                label = { Text("URL / Search", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { onNavigate(addressInput) },
                colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
            ) { Text("Go") }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilledTonalButton(onClick = onGoBack) { Text("Back", fontSize = 11.sp) }
            FilledTonalButton(onClick = onReload) { Text("Reload", fontSize = 11.sp) }
            FilledTonalButton(onClick = onScreenshot) { Text("Shot", fontSize = 11.sp) }
            FilledTonalButton(onClick = { onDownloadUrl(addressInput) }) { Text("Save", fontSize = 11.sp) }
            SolidTabChip("WebView", subMode == "VIEW") { subMode = "VIEW" }
            SolidTabChip("JS", subMode == "JS") { subMode = "JS" }
            SolidTabChip("Console (${snapshot.consoleLogs.size})", subMode == "CONSOLE") { subMode = "CONSOLE" }
            SolidTabChip("Net (${snapshot.networkLogs.size})", subMode == "NET") { subMode = "NET" }
        }

        if (diagnosticNote.isNotBlank()) {
            Text(diagnosticNote, fontSize = 11.sp, color = LabuColors.GreenOnline, maxLines = 2)
        }

        when (subMode) {
            "VIEW" -> {
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).also { frame -> onAttachHost(frame) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(330.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                        .border(1.dp, Color(0xFFD6DDF3), RoundedCornerShape(14.dp))
                )
            }
            "JS" -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = jsCode,
                        onValueChange = { jsCode = it },
                        label = { Text("Execute JavaScript on Active Tab") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onEvalJs(jsCode) },
                        colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
                    ) { Text("Run JS") }
                }
            }
            "CONSOLE" -> {
                LazyColumn(modifier = Modifier.height(300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(snapshot.consoleLogs.asReversed()) { rec ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White)
                                .padding(8.dp)
                        ) {
                            Text("[${rec.level}] L${rec.lineNumber}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = LabuColors.PrimaryBlue)
                            Text(rec.message, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = LabuColors.InkDark)
                        }
                    }
                }
            }
            else -> {
                LazyColumn(modifier = Modifier.height(300.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(snapshot.networkLogs.asReversed()) { rec ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White)
                                .padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(rec.method, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = LabuColors.PurpleGlow)
                            Text(rec.url, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = LabuColors.InkDark, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SuperAdminAndPromptsPopup(
    state: LabuUiState,
    promptDocContent: String,
    promptBackups: List<String>,
    onLoadPromptDoc: (String) -> Unit,
    onSaveSystemPrompt: (String, String) -> Unit,
    onWriteRawPromptFile: (String, String) -> Unit,
    onBackupPrompt: (String) -> Unit,
    onRestoreBackup: (String, String) -> Unit,
    onUpdatePermissions: (Boolean, Boolean, Boolean, Boolean) -> Unit
) {
    var format by rememberSaveable { mutableStateOf(state.config.superAdmin.promptFormat) }
    var rawText by rememberSaveable(format) { mutableStateOf(promptDocContent) }
    var quickPrompt by rememberSaveable { mutableStateOf(state.config.superAdmin.activeSystemPromptOverride) }

    var allowDev by remember(state.config.allowDeviceControl) { mutableStateOf(state.config.allowDeviceControl) }
    var allowNet by remember(state.config.allowExternalConnectors) { mutableStateOf(state.config.allowExternalConnectors) }
    var allowTg by remember(state.config.allowTelegramDispatch) { mutableStateOf(state.config.allowTelegramDispatch) }
    var superOn by remember(state.config.superAdmin.superAdminEnabled) { mutableStateOf(state.config.superAdmin.superAdminEnabled) }

    LaunchedEffect(format) {
        onLoadPromptDoc(format)
    }
    LaunchedEffect(promptDocContent) {
        if (promptDocContent.isNotBlank()) rawText = promptDocContent
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("AI Core Super Admin Permissions (v${state.config.superAdmin.promptVersion})", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = LabuColors.InkDark)
                PermissionRow("Super Admin Self-Config", superOn) { superOn = it }
                PermissionRow("Android Device Control", allowDev) { allowDev = it }
                PermissionRow("External HTTP/SSE/Bridge", allowNet) { allowNet = it }
                PermissionRow("Telegram Dispatch", allowTg) { allowTg = it }
                Button(
                    onClick = { onUpdatePermissions(allowDev, allowNet, allowTg, superOn) },
                    colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
                ) { Text("Save Permissions") }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Core System Prompt & File Editor", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = LabuColors.InkDark)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SolidTabChip("JSON", format == "JSON") { format = "JSON" }
                    SolidTabChip("YAML", format == "YAML") { format = "YAML" }
                    FilledTonalButton(onClick = { onBackupPrompt(format) }) { Text("Backup", fontSize = 11.sp) }
                }
                OutlinedTextField(
                    value = quickPrompt,
                    onValueChange = { quickPrompt = it },
                    label = { Text("Runtime System Prompt Override (blank = default)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onSaveSystemPrompt(quickPrompt, format) },
                    colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PurpleGlow)
                ) { Text("Apply Prompt + Auto Backup") }

                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    label = { Text("core_system_prompt.${format.lowercase()}") },
                    modifier = Modifier.fillMaxWidth().height(150.dp)
                )
                FilledTonalButton(onClick = { onWriteRawPromptFile(format, rawText) }) {
                    Text("Write Raw $format Prompt File")
                }
            }
        }

        if (promptBackups.isNotEmpty()) {
            item {
                Text("Backups (${promptBackups.size}) - Tap to Restore", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            }
            items(promptBackups, key = { it }) { name ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(name, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = LabuColors.InkDark)
                    TextButton(onClick = { onRestoreBackup(name, format) }) {
                        Text("Restore", color = LabuColors.PrimaryBlue)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, color = LabuColors.InkDark)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun McpServersAndToolsPopup(
    state: LabuUiState,
    servers: List<McpServerOverview>,
    toolAudit: List<ToolVerificationItem>,
    onVerifyTools: () -> Unit,
    onAddMcpServer: (String, String, String, String, String) -> Unit,
    onRemoveMcpServer: (String) -> Unit,
    onRestartMcpServer: (String) -> Unit,
    onUpdateHybridBridge: (Boolean, String) -> Unit
) {
    var tab by rememberSaveable { mutableStateOf("SERVERS") } // SERVERS | TOOLS | ADD_BRIDGE
    var srvName by rememberSaveable { mutableStateOf("") }
    var srvUrl by rememberSaveable { mutableStateOf("") }
    var srvTransport by rememberSaveable { mutableStateOf("HTTP") }
    var srvToken by rememberSaveable { mutableStateOf("") }
    var srvCmd by rememberSaveable { mutableStateOf("") }
    var bridgeEnabled by remember(state.config.hybridBridge.enabled) { mutableStateOf(state.config.hybridBridge.enabled) }
    var bridgeUrl by remember(state.config.hybridBridge.bridgeBaseUrl) { mutableStateOf(state.config.hybridBridge.bridgeBaseUrl) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SolidTabChip("14 MCP Servers (${servers.size})", tab == "SERVERS") { tab = "SERVERS" }
            SolidTabChip("Tools (${toolAudit.size})", tab == "TOOLS") { tab = "TOOLS" }
            SolidTabChip("Add / Bridge", tab == "ADD_BRIDGE") { tab = "ADD_BRIDGE" }
            FilledTonalButton(onClick = onVerifyTools) { Text("Verify", fontSize = 11.sp) }
        }

        if (state.lastDiagnosticMessage.isNotBlank()) {
            Text(state.lastDiagnosticMessage, fontSize = 11.sp, color = LabuColors.PrimaryBlue)
        }

        when (tab) {
            "SERVERS" -> {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(servers, key = { it.id }) { srv ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(srv.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = LabuColors.InkDark)
                                Text(
                                    "${srv.transport} • ${srv.toolCount} tools",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (srv.enabled) LabuColors.GreenOnline else LabuColors.InkMuted
                                )
                            }
                            Text(srv.description, fontSize = 11.sp, color = LabuColors.InkMuted)
                            if (!srv.builtIn) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { onRestartMcpServer(srv.id) }) { Text("Restart", fontSize = 11.sp) }
                                    TextButton(onClick = { onRemoveMcpServer(srv.id) }) {
                                        Text("Remove", fontSize = 11.sp, color = LabuColors.CoralRed)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            "TOOLS" -> {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(toolAudit, key = { it.toolName }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.toolName, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = LabuColors.InkDark)
                                Text(item.serverName, fontSize = 10.sp, color = LabuColors.InkMuted)
                            }
                            Text(
                                item.status,
                                fontSize = 10.sp,
                                color = if (item.permissionGranted) LabuColors.GreenOnline else LabuColors.CoralRed,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
            else -> {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Hybrid Termux / Server Bridge", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            PermissionRow("Enable Hybrid Bridge", bridgeEnabled) { bridgeEnabled = it }
                            OutlinedTextField(bridgeUrl, { bridgeUrl = it }, label = { Text("Bridge URL (Python/Node/PHP/Git/STDIO)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Button(
                                onClick = { onUpdateHybridBridge(bridgeEnabled, bridgeUrl) },
                                colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
                            ) { Text("Save & Ping Bridge") }
                        }
                    }
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Add External MCP Server", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SolidTabChip("HTTP", srvTransport == "HTTP") { srvTransport = "HTTP" }
                                SolidTabChip("SSE", srvTransport == "SSE") { srvTransport = "SSE" }
                                SolidTabChip("STDIO_BRIDGE", srvTransport == "STDIO_BRIDGE") { srvTransport = "STDIO_BRIDGE" }
                            }
                            OutlinedTextField(srvName, { srvName = it }, label = { Text("Server Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            if (srvTransport == "STDIO_BRIDGE") {
                                OutlinedTextField(srvCmd, { srvCmd = it }, label = { Text("Command (e.g. npx -y ...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            } else {
                                OutlinedTextField(srvUrl, { srvUrl = it }, label = { Text("Endpoint URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            }
                            OutlinedTextField(srvToken, { srvToken = it }, label = { Text("Bearer Token (optional)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                            Button(
                                onClick = {
                                    onAddMcpServer(srvName, srvUrl, srvTransport, srvToken, srvCmd)
                                    srvName = ""; srvUrl = ""; srvToken = ""; srvCmd = ""
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PurpleGlow)
                            ) { Text("Add & Sync MCP Server") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PluginsStorePopup(
    state: LabuUiState,
    hotReloadEpoch: Long,
    onInstallPlugin: (String, String, String) -> Unit,
    onTogglePlugin: (String, Boolean) -> Unit,
    onRemovePlugin: (String) -> Unit,
    onHotReload: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("SKILL") }
    var desc by rememberSaveable { mutableStateOf("") }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Hot Reload #$hotReloadEpoch • ${state.config.plugins.size} plugins", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Button(
                    onClick = onHotReload,
                    colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PurpleGlow)
                ) { Text("Hot Reload") }
            }
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Install Plugin", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("TOOL", "MCP", "AGENT", "THEME", "AUTOMATION", "SKILL").forEach { cat ->
                        SolidTabChip(cat, category == cat) { category = cat }
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Plugin Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(desc, { desc = it }, label = { Text("Capability Description") }, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        onInstallPlugin(name, category, desc)
                        name = ""; desc = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LabuColors.PrimaryBlue)
                ) { Text("Install & Hot Reload") }
            }
        }
        items(state.config.plugins, key = { it.id }) { plugin ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("[${plugin.category}] ${plugin.name}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = LabuColors.InkDark)
                    Text(plugin.description, fontSize = 11.sp, color = LabuColors.InkMuted)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onRemovePlugin(plugin.id) }) {
                        Text("Del", fontSize = 11.sp, color = LabuColors.CoralRed)
                    }
                    Switch(checked = plugin.enabled, onCheckedChange = { onTogglePlugin(plugin.id, it) })
                }
            }
        }
    }
}

@Composable
fun JarvisQueueListSection(
    queue: List<JarvisTaskRecord>,
    messages: List<AgentMessageRecord>
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Jarvis Manager Queue (${queue.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = LabuColors.InkDark)
        if (queue.isEmpty()) {
            Text("No delegated multi-agent tasks yet.", fontSize = 11.sp, color = LabuColors.InkMuted)
        } else {
            queue.take(10).forEach { task ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(8.dp)
                ) {
                    Text(
                        "[${task.status}] ${task.priority} • ${task.assignedAgents.joinToString(", ")}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (task.status == "FAILED") LabuColors.CoralRed else LabuColors.PrimaryBlue
                    )
                    Text(task.intent, fontSize = 11.sp, color = LabuColors.InkDark)
                    if (task.resultSummary.isNotBlank()) {
                        Text(task.resultSummary, fontSize = 10.sp, color = LabuColors.InkMuted, maxLines = 2)
                    }
                }
            }
        }
        if (messages.isNotEmpty()) {
            Text("Inter-Agent Comms", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = LabuColors.InkDark)
            messages.takeLast(8).asReversed().forEach { msg ->
                Text(
                    "${msg.fromAgent} -> ${msg.toAgent}: ${msg.message}",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = LabuColors.InkMuted
                )
            }
        }
    }
}
