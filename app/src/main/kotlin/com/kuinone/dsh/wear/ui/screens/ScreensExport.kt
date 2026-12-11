package com.kuinone.dsh.wear.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.navigation.NavHostController
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.R
import com.kuinone.dsh.wear.data.IdentityStore
import com.kuinone.dsh.wear.ui.ActionRow
import com.kuinone.dsh.wear.ui.DshScreen
import com.kuinone.dsh.wear.ui.PageHeader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Dumps the paired session to the clipboard.
 *
 * This exists so a person can hand their own credentials to a test setup without retyping a token;
 * it is deliberately loud about what it contains and never writes the dump to disk.
 */
private fun buildExportJson(app: DshWearApp): String {
    val state = app.identityStore.current()
    val root = buildJsonObject {
        put("serverUrl", state.serverUrl ?: IdentityStore.DEFAULT_SERVER)
        state.host?.let { host ->
            put(
                "host",
                buildJsonObject {
                    put("deviceId", host.hostDeviceId)
                    put("name", host.hostName)
                    put("publicKey", host.hostPublicKey)
                    host.platform?.let { put("platform", it) }
                    put("pairedAt", host.pairedAt)
                },
            )
        }
        state.identity?.let { device ->
            put(
                "device",
                buildJsonObject {
                    put("deviceId", device.deviceId)
                    put("name", device.deviceName)
                    put("publicKey", device.publicKey)
                },
            )
        }
        state.credentials?.let { creds ->
            put(
                "tokens",
                buildJsonObject {
                    put("deviceId", creds.deviceId)
                    put("accessToken", creds.accessToken)
                    put("accessTokenExpiresAt", creds.accessTokenExpiresAt)
                    put("refreshToken", creds.refreshToken)
                    put("refreshTokenExpiresAt", creds.refreshTokenExpiresAt)
                },
            )
        }
    }
    return Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), root)
}

@Composable
fun ExportScreen(app: DshWearApp, nav: NavHostController) {
    val json = remember { buildExportJson(app) }
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(json) {
        runCatching {
            clipboard.setText(AnnotatedString(json))
            copied = true
        }
    }

    DshScreen {
        item { PageHeader("登录凭据") }
        item {
            Text(
                text = if (copied) "已复制到剪贴板，粘贴即可。" else "点下方按钮复制。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        item {
            Text(
                text = "含访问令牌与主机标识，只给自己或你指定的人用。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_content_copy,
                label = "再次复制",
                secondary = (json.length / 1024 + 1).toString() + " KB JSON",
            ) {
                runCatching {
                    clipboard.setText(AnnotatedString(json))
                    copied = true
                }
            }
        }
        item {
            Text(
                text = json,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
