package com.darkvex.labu.ai.gf.core.security

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

enum class ToolCapability {
    READ_ONLY,
    FILE_WRITE,
    DEVICE_CONTROL,
    NETWORK_CONNECTOR,
    TELEGRAM_DISPATCH
}

data class ToolPolicyDecision(
    val allowed: Boolean,
    val reason: String = ""
)

/**
 * Central Android runtime permission & AI tool access control guard.
 */
class PermissionGuard(
    private val context: Context
) {
    fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun hasNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun requiredRuntimePermissions(): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun authorizeTool(
        toolName: String,
        capability: ToolCapability,
        allowDeviceControl: Boolean,
        allowExternalConnectors: Boolean,
        allowTelegramDispatch: Boolean
    ): ToolPolicyDecision {
        val normalized = InputSanitizer.sanitizeText(toolName, 128).trim()
        if (normalized.isBlank()) {
            return ToolPolicyDecision(false, "Empty tool name")
        }

        return when (capability) {
            ToolCapability.READ_ONLY -> ToolPolicyDecision(true)
            ToolCapability.FILE_WRITE -> ToolPolicyDecision(true)
            ToolCapability.DEVICE_CONTROL -> {
                if (allowDeviceControl) ToolPolicyDecision(true)
                else ToolPolicyDecision(false, "Device control disabled in Labu configuration")
            }
            ToolCapability.NETWORK_CONNECTOR -> {
                if (allowExternalConnectors) ToolPolicyDecision(true)
                else ToolPolicyDecision(false, "External MCP/HTTP connectors disabled in Labu configuration")
            }
            ToolCapability.TELEGRAM_DISPATCH -> {
                if (allowTelegramDispatch) ToolPolicyDecision(true)
                else ToolPolicyDecision(false, "Telegram dispatch disabled in Labu configuration")
            }
        }
    }
}
