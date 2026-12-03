package com.darkvex.labu.ai.gf.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darkvex.labu.ai.gf.data.config.AgentConfigProfile
import com.darkvex.labu.ai.gf.data.config.ConnectorAnimationConfig
import com.darkvex.labu.ai.gf.live.LiveSessionState
import com.darkvex.labu.ai.gf.workflow.AgentRole
import com.darkvex.labu.ai.gf.workflow.AgentStatusSnapshot
import com.darkvex.labu.ai.gf.workflow.WorkflowNodeState
import kotlin.math.roundToInt

private data class DiamondNodePos(
    val role: AgentRole,
    val nx: Float,
    val ny: Float
)

private val subAgentLayout = listOf(
    DiamondNodePos(AgentRole.TASK_ANALYZER, 0.00f, -0.84f),     // 01
    DiamondNodePos(AgentRole.CODING_AGENT, -0.46f, -0.56f),     // 02
    DiamondNodePos(AgentRole.RESEARCH_AGENT, 0.46f, -0.56f),    // 03
    DiamondNodePos(AgentRole.FILE_AGENT, -0.80f, -0.22f),       // 04
    DiamondNodePos(AgentRole.BROWSER_AGENT, 0.80f, -0.22f),     // 05
    DiamondNodePos(AgentRole.AUTOMATION_AGENT, -0.80f, 0.22f),  // 06
    DiamondNodePos(AgentRole.TESTING_AGENT, 0.80f, 0.22f),      // 07
    DiamondNodePos(AgentRole.DATA_AGENT, -0.46f, 0.56f),        // 08
    DiamondNodePos(AgentRole.MEMORY_AGENT, 0.46f, 0.56f),       // 09
    DiamondNodePos(AgentRole.SECURITY_MCP_AGENT, 0.00f, 0.84f)  // 10
)

private fun parseHexColorOr(hex: String, fallback: Color): Color {
    if (hex.isBlank()) return fallback
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
}

/**
 * Lag-free 11-Agent Constellation (Agent 00 Core + solid numbered circular nodes 01..10).
 * - Zero glass/blur/offscreen shadow layers for locked 60-90 FPS rendering.
 * - Driven by `ConnectorAnimationConfig` & per-agent JSON profiles in `labu_config.json`.
 * - Idle connectors remain thin and static; active connectors animate ONLY while working.
 */
@Composable
fun RadialAgentHub(
    agents: Map<AgentRole, AgentStatusSnapshot>,
    agentProfiles: List<AgentConfigProfile>,
    animationConfig: ConnectorAnimationConfig,
    sessionState: LiveSessionState,
    onCoreAgentClick: () -> Unit,
    onSubAgentClick: (AgentRole) -> Unit,
    modifier: Modifier = Modifier
) {
    val profileMap = remember(agentProfiles) { agentProfiles.associateBy { it.roleName } }

    val anyActiveConnector = remember(agents, animationConfig) {
        animationConfig.enabled && (
            !animationConfig.onlyWhenActive ||
                agents.values.any { it.state == WorkflowNodeState.ACTIVE }
            )
    }

    val particlePhase = if (anyActiveConnector) {
        val transition = rememberInfiniteTransition(label = "hub_connector")
        val p by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = animationConfig.speedMs.coerceIn(400, 4000), easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "particle_phase"
        )
        p
    } else {
        0f
    }

    val coreColor = remember(animationConfig.coreColorHex) {
        parseHexColorOr(animationConfig.coreColorHex, LabuColors.PurpleGlow)
    }
    val defaultActiveColor = remember(animationConfig.activeColorHex) {
        parseHexColorOr(animationConfig.activeColorHex, LabuColors.CyanGlow)
    }
    val idleLineColor = remember(animationConfig.idleColorHex) {
        parseHexColorOr(animationConfig.idleColorHex, Color(0xFFBCC5E2))
    }

    val reusablePath = remember { Path() }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val cx = wPx * 0.5f
        val cy = hPx * 0.5f
        val spanX = (wPx * 0.43f).coerceAtMost(with(density) { 156.dp.toPx() })
        val spanY = (hPx * 0.44f).coerceAtMost(with(density) { 164.dp.toPx() })

        val subSize = 44.dp
        val subHalfPx = with(density) { (subSize / 2).toPx() }
        val coreSize = 108.dp
        val coreRadiusPx = with(density) { (coreSize / 2).toPx() }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val particleCount = animationConfig.particleCount.coerceIn(1, 4)

            for (pos in subAgentLayout) {
                val profile = profileMap[pos.role.name]
                val endX = cx + pos.nx * spanX
                val endY = cy + pos.ny * spanY
                val dx = endX - cx
                val dy = endY - cy
                val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
                val ux = dx / len
                val uy = dy / len

                val start = Offset(cx + ux * (coreRadiusPx + 4.dp.toPx()), cy + uy * (coreRadiusPx + 4.dp.toPx()))
                val end = Offset(endX, endY)
                val ctrl = Offset(
                    (start.x + end.x) * 0.5f + (-uy * 10.dp.toPx()),
                    (start.y + end.y) * 0.5f + (ux * 10.dp.toPx())
                )

                val status = agents[pos.role]?.state ?: WorkflowNodeState.IDLE
                val agentAnimOn = profile?.connectorAnimationEnabled ?: true
                val shouldAnimate = animationConfig.enabled && agentAnimOn &&
                    (status == WorkflowNodeState.ACTIVE || !animationConfig.onlyWhenActive)

                reusablePath.reset()
                reusablePath.moveTo(start.x, start.y)
                reusablePath.quadraticTo(ctrl.x, ctrl.y, end.x, end.y)

                if (shouldAnimate) {
                    val activeColor = parseHexColorOr(profile?.connectorColorHex.orEmpty(), defaultActiveColor)
                    drawPath(
                        path = reusablePath,
                        color = activeColor.copy(alpha = 0.24f),
                        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawPath(
                        path = reusablePath,
                        color = activeColor,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                    val step = 1f / particleCount.toFloat()
                    for (idx in 0 until particleCount) {
                        val t = (particlePhase + idx * step) % 1f
                        val omt = 1f - t
                        val px = omt * omt * start.x + 2f * omt * t * ctrl.x + t * t * end.x
                        val py = omt * omt * start.y + 2f * omt * t * ctrl.y + t * t * end.y
                        drawCircle(color = Color.White, radius = 3.dp.toPx(), center = Offset(px, py))
                        drawCircle(color = activeColor, radius = 2.dp.toPx(), center = Offset(px, py))
                    }
                } else {
                    val staticColor = if (status == WorkflowNodeState.ERROR) {
                        LabuColors.CoralRed.copy(alpha = 0.6f)
                    } else {
                        idleLineColor
                    }
                    drawPath(
                        path = reusablePath,
                        color = staticColor,
                        style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            // Solid lightweight Core Agent 00 outer ring
            val coreActive = animationConfig.orbPulseEnabled &&
                (sessionState != LiveSessionState.DISCONNECTED || anyActiveConnector)
            drawCircle(
                color = if (coreActive) coreColor else idleLineColor,
                radius = coreRadiusPx + 3.dp.toPx(),
                center = Offset(cx, cy),
                style = Stroke(width = if (coreActive) 2.5.dp.toPx() else 1.4.dp.toPx())
            )
        }

        // 10 Solid Circular Sub-Agent Nodes (01..10 only, no text labels, animated on press/active)
        for (pos in subAgentLayout) {
            val nodeX = cx + pos.nx * spanX - subHalfPx
            val nodeY = cy + pos.ny * spanY - subHalfPx
            val status = agents[pos.role]?.state ?: WorkflowNodeState.IDLE
            val profile = profileMap[pos.role.name]
            val enabled = pos.role.isPermanent || (profile?.enabled ?: true)

            val interaction = remember(pos.role) { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.90f else 1f,
                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                label = "sub_scale"
            )

            val activeTint = parseHexColorOr(profile?.connectorColorHex.orEmpty(), defaultActiveColor)
            val nodeBg by animateColorAsState(
                targetValue = when {
                    !enabled -> Color(0xFFE7EAF4)
                    status == WorkflowNodeState.ACTIVE -> activeTint
                    else -> LabuColors.SolidCard
                },
                label = "sub_bg"
            )
            val nodeTextColor = when {
                !enabled -> Color(0xFF9AA2BC)
                status == WorkflowNodeState.ACTIVE -> Color.White
                else -> LabuColors.InkDark
            }
            val borderCol = when {
                status == WorkflowNodeState.ERROR -> LabuColors.CoralRed
                status == WorkflowNodeState.ACTIVE -> activeTint
                else -> LabuColors.SolidBorder
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset(nodeX.roundToInt(), nodeY.roundToInt()) }
                    .size(subSize)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(CircleShape)
                    .background(nodeBg)
                    .border(1.3.dp, borderCol, CircleShape)
                    .clickable(interactionSource = interaction, indication = null) {
                        onSubAgentClick(pos.role)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = pos.role.code,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = nodeTextColor
                )
            }
        }

        // Center Core Agent (Agent 00) — Largest Solid Node
        val centerStatusText = when (sessionState) {
            LiveSessionState.DISCONNECTED -> "Online"
            LiveSessionState.CONNECTING -> "Connecting"
            LiveSessionState.LISTENING -> "Listening"
            LiveSessionState.PROCESSING -> "Processing"
            LiveSessionState.SPEAKING -> "Speaking"
            LiveSessionState.INTERRUPTED -> "Barge-in"
            LiveSessionState.ERROR -> "Error"
        }
        val centerDotColor = when (sessionState) {
            LiveSessionState.ERROR -> LabuColors.CoralRed
            LiveSessionState.SPEAKING, LiveSessionState.PROCESSING -> LabuColors.CyanGlow
            LiveSessionState.CONNECTING -> Color(0xFFFFB74D)
            else -> LabuColors.GreenOnline
        }

        val coreInteraction = remember { MutableInteractionSource() }
        val corePressed by coreInteraction.collectIsPressedAsState()
        val coreScale by animateFloatAsState(
            targetValue = if (corePressed) 0.94f else 1f,
            animationSpec = spring(stiffness = Spring.StiffnessMedium),
            label = "core_scale"
        )

        Box(
            modifier = Modifier
                .size(coreSize)
                .graphicsLayer {
                    scaleX = coreScale
                    scaleY = coreScale
                }
                .clip(CircleShape)
                .background(LabuColors.DeepOrbStart)
                .border(2.dp, coreColor, CircleShape)
                .clickable(interactionSource = coreInteraction, indication = null, onClick = onCoreAgentClick),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                AiChipIcon(tint = Color.White, modifier = Modifier.size(24.dp))
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Agent 00",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(centerDotColor)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = centerStatusText,
                        color = Color(0xFFD8E4FF),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
