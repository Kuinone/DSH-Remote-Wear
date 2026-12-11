package com.kuinone.dsh.wear.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.kuinone.dsh.wear.DshWearApp
import com.kuinone.dsh.wear.PendingPairing
import com.kuinone.dsh.wear.ScanActivity
import com.kuinone.dsh.wear.R
import com.kuinone.dsh.protocol.Codec
import com.kuinone.dsh.wear.data.IdentityStore
import com.kuinone.dsh.wear.data.PairingQr
import com.kuinone.dsh.wear.data.PairedHost
import com.kuinone.dsh.wear.ui.ActionRow
import com.kuinone.dsh.wear.ui.DshScreen
import com.kuinone.dsh.wear.ui.EmptyHint
import com.kuinone.dsh.wear.ui.ErrorBanner
import com.kuinone.dsh.wear.ui.Loading
import com.kuinone.dsh.wear.ui.PageHeader
import com.kuinone.dsh.wear.ui.Panel
import com.kuinone.dsh.wear.ui.tightStyle
import com.kuinone.dsh.wear.ui.PrimaryAction
import androidx.wear.compose.foundation.lazy.items
import com.kuinone.dsh.wear.ui.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

@Composable
private fun FieldCard(
    value: String,
    placeholder: String,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    Panel(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(16.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            singleLine = true,
            textStyle = tightStyle().copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = tightStyle(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                inner()
            },
        )
    }
}

@Composable
fun WelcomeScreen(app: DshWearApp, nav: NavHostController) {
    val stored by app.identityStore.state.collectAsStateWithLifecycle()
    val hasCamera = remember(app) {
        app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)
    }
    DshScreen {
        item { PageHeader("连接你的电脑") }
        item {
            EmptyHint(
                "在电脑上打开 DSH →「添加设备」，屏幕会显示二维码；把二维码下方的链接填进这块手表即可。",
            )
        }
        item {
            PrimaryAction(icon = R.drawable.ic_m3_keyboard, label = "输入配对链接") {
                nav.navigate(Routes.MANUAL)
            }
        }
        if (hasCamera) {
            item {
                ActionRow(
                    icon = R.drawable.ic_m3_qr_code_scanner,
                    label = "用手表摄像头扫",
                    secondary = "仅带摄像头的表款",
                    onClick = { nav.navigate(Routes.SCAN) },
                )
            }
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_login,
                label = "邮箱密码登录",
                secondary = "没有配对链接时使用",
                onClick = { nav.navigate(Routes.LOGIN) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_settings_ethernet,
                label = "服务器地址",
                secondary = stored.serverUrl ?: IdentityStore.DEFAULT_SERVER,
                onClick = { nav.navigate(Routes.SERVER) },
            )
        }
        item {
            ActionRow(
                icon = R.drawable.ic_m3_tune,
                label = "设置",
                onClick = { nav.navigate(Routes.SETTINGS) },
            )
        }
    }
}

@Composable
fun ServerScreen(app: DshWearApp, nav: NavHostController) {
    val stored by app.identityStore.state.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf(stored.serverUrl ?: IdentityStore.DEFAULT_SERVER) }
    var error by remember { mutableStateOf<String?>(null) }

    DshScreen {
        item { PageHeader("服务器地址") }
        item { EmptyHint("自建中继时填你自己的域名；留空恢复默认。") }
        item { FieldCard(text, "https://dsh.r2049.cn", onChange = { text = it }) }
        if (error != null) item { ErrorBanner(error!!) }
        item {
            PrimaryAction(icon = R.drawable.ic_m3_check, label = "保存") {
                val normalized = runCatching { IdentityStore.normalizeServerUrl(text) }.getOrElse {
                    error = it.message ?: "地址无效"
                    return@PrimaryAction
                }
                app.identityStore.setServerUrl(normalized)
                nav.popBackStack()
            }
        }
        item {
            ActionRow(icon = R.drawable.ic_m3_refresh, label = "恢复默认地址") {
                text = IdentityStore.DEFAULT_SERVER
                app.identityStore.setServerUrl(IdentityStore.DEFAULT_SERVER)
            }
        }
    }
}

@Composable
fun ScanScreen(app: DshWearApp, nav: NavHostController) {
    var error by remember { mutableStateOf<String?>(null) }
    val hasCamera = remember(app) {
        app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)
    }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val text = result.data?.getStringExtra(ScanActivity.EXTRA_RESULT)
        if (result.resultCode != android.app.Activity.RESULT_OK || text.isNullOrBlank()) return@rememberLauncherForActivityResult
        error = acceptPairingText(app, nav, text)
    }

    DshScreen {
        item { PageHeader("扫码配对") }
        item {
            EmptyHint(
                if (hasCamera) {
                    "在手机 DSH Remote 或网页端打开「我的设备 → 添加设备」，把二维码对准手表摄像头。"
                } else {
                    "这台手表没有摄像头。请用「输入配对码」粘贴手机上的配对链接。"
                },
            )
        }
        if (error != null) item { ErrorBanner(error!!) }
        if (hasCamera) {
            item {
                PrimaryAction(icon = R.drawable.ic_m3_camera_alt, label = "打开摄像头") {
                    val intent = android.content.Intent(app, ScanActivity::class.java)
                    runCatching { launcher.launch(intent) }
                        .onFailure { error = "无法启动摄像头：${it.message}" }
                }
            }
        }
        item {
            ActionRow(icon = R.drawable.ic_m3_keyboard, label = "输入配对码") {
                nav.navigate(Routes.MANUAL)
            }
        }
        item {
            ActionRow(icon = R.drawable.ic_m3_login, label = "改用邮箱登录") {
                nav.navigate(Routes.LOGIN)
            }
        }
    }
}

/**
 * Parses a scanned QR payload or a pasted link into a pending pairing, without navigating.
 * Returns an error message, or null on success.
 */
internal fun DshWearApp.acceptPairingRaw(raw: String): String? {
    val app = this
    val trimmed = raw.trim()
    // A bare ticket is what people can read off the pairing screen and retype; accept it too.
    if (IdentityStore.isTicket(trimmed)) {
        val base = app.identityStore.state.value.serverUrl ?: IdentityStore.DEFAULT_SERVER
        app.pendingPairing = PendingPairing.Ticket(base, trimmed.removePrefix("v1."))
        app.identityStore.setServerUrl(base)
        return null
    }
    val parsed = IdentityStore.parseQr(trimmed) ?: return "这不是配对二维码或配对链接"
    val base = when (parsed) {
        is PairingQr.Ticket -> {
            app.pendingPairing = PendingPairing.Ticket(parsed.base, parsed.ticket)
            parsed.base
        }
        is PairingQr.Legacy -> {
            app.pendingPairing = PendingPairing.Session(
                parsed.base,
                com.kuinone.dsh.wear.data.PairingSession(
                    sessionId = parsed.sessionId,
                    expiresAt = parsed.expiresAt,
                    serverPublicKey = parsed.serverPublicKey,
                    scanSecret = parsed.scanSecret,
                    hostDeviceId = parsed.hostDeviceId,
                    hostName = parsed.hostName,
                    hostIdentityKey = parsed.hostIdentityKey,
                ),
            )
            parsed.base
        }
    }
    app.identityStore.setServerUrl(base)
    return null
}

/** Parse + navigate: the interaction behind the scanner and the paste screen. */
internal fun acceptPairingText(app: DshWearApp, nav: NavHostController, raw: String): String? {
    val error = app.acceptPairingRaw(raw)
    if (error == null) nav.navigate(Routes.PAIRING)
    return error
}

/** Paste fallback for watches without a camera (most Wear OS 2 hardware). */
@Composable
fun ManualPairScreen(app: DshWearApp, nav: NavHostController) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val listState = androidx.wear.compose.foundation.lazy.rememberScalingLazyListState()

    DshScreen(state = listState) {
        item { PageHeader("输入配对链接") }
        item {
            com.kuinone.dsh.wear.ui.Panel(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(16.dp),
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    textStyle = tightStyle(
                        androidx.compose.ui.text.TextStyle(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                    ).copy(color = MaterialTheme.colorScheme.onSurface),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                    ),
                    decorationBox = { inner ->
                        if (text.isEmpty()) {
                            Text(
                                text = "https://…/pair#v1.…",
                                style = tightStyle(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    },
                )
            }
        }
        if (error != null) item { ErrorBanner(error!!) }
        item {
            PrimaryAction(icon = R.drawable.ic_m3_login, label = "继续", enabled = text.isNotBlank()) {
                error = acceptPairingText(app, nav, text)
            }
        }
    }
}

@Composable
fun LoginScreen(app: DshWearApp, nav: NavHostController) {
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun finish(accountToken: String) {
        val base = app.client.baseUrl()
        val device = app.identityStore.ensureIdentity()
        val creds = app.api.registerDevice(
            base = base,
            accountToken = accountToken,
            deviceId = device.deviceId,
            deviceName = device.deviceName,
            identityKey = device.publicKey,
            clientVersion = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "1.0.0",
        )
        app.identityStore.setCredentials(creds)
        nav.navigate(Routes.DEVICES) {
            popUpTo(Routes.WELCOME) { inclusive = true }
        }
    }

    DshScreen {
        item { PageHeader(if (challenge == null) "登录" else "两步验证") }
        if (error != null) item { ErrorBanner(error!!) }
        if (challenge == null) {
            item { FieldCard(email, "邮箱", keyboardType = KeyboardType.Email, onChange = { email = it }) }
            item { FieldCard(password, "密码", password = true, keyboardType = KeyboardType.Password, onChange = { password = it }) }
            item {
                PrimaryAction(
                    icon = R.drawable.ic_m3_login,
                    label = if (busy) "登录中…" else "登录",
                    enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                ) {
                    busy = true
                    error = null
                    scope.launch {
                        runCatching { app.api.login(app.client.baseUrl(), email.trim(), password) }
                            .onSuccess { result ->
                                if (result.twoFactor != null) {
                                    challenge = result.twoFactor.challenge
                                } else {
                                    runCatching { finish(result.accountToken) }
                                        .onFailure { error = app.friendlyError(it) }
                                }
                            }
                            .onFailure { error = app.friendlyError(it) }
                        busy = false
                    }
                }
            }
        } else {
            item { EmptyHint("输入验证器 App 里的 6 位动态码。") }
            item { FieldCard(code, "123456", keyboardType = KeyboardType.NumberPassword, onChange = { code = it }) }
            item {
                PrimaryAction(
                    icon = R.drawable.ic_m3_lock,
                    label = "验证",
                    enabled = !busy && code.length >= 6,
                ) {
                    busy = true
                    error = null
                    scope.launch {
                        runCatching { app.api.verifyTwoFactor(app.client.baseUrl(), challenge!!, code.trim()) }
                            .onSuccess { result ->
                                runCatching { finish(result.accountToken) }
                                    .onFailure { error = app.friendlyError(it) }
                            }
                            .onFailure { error = app.friendlyError(it) }
                        busy = false
                    }
                }
            }
        }
        item {
            ActionRow(icon = R.drawable.ic_m3_qr_code_scanner, label = "改用扫码配对") {
                nav.navigate(Routes.SCAN)
            }
        }
    }
}

@Composable
fun DevicePickerScreen(app: DshWearApp, nav: NavHostController) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<com.kuinone.dsh.wear.data.RemoteDevice>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { app.client.loadDevices() }
            .onSuccess { devices = it }
            .onFailure { error = app.friendlyError(it) }
        loading = false
    }

    DshScreen {
        item { PageHeader("选择要连接的电脑") }
        if (error != null) item { ErrorBanner(error!!) }
        if (loading) item { Loading("读取设备列表") }
        if (!loading && devices.isEmpty()) item { EmptyHint("这台电脑上还没有配对的主机。先在电脑端登录同一账号并开启远程。") }
        items(devices, key = { it.deviceId }) { device ->
            ActionRow(
                icon = if ((device.platform ?: "").contains("win")) R.drawable.ic_m3_computer else R.drawable.ic_m3_smartphone,
                label = device.name,
                secondary = when {
                    !device.online -> "离线 · 先在电脑上开启远程连接"
                    else -> device.fingerprint ?: device.platform
                },
                trailing = if (device.online) "在线" else "离线",
                onClick = {
                    scope.launch {
                        runCatching {
                            app.client.pinHost(device)
                            app.client.connect()
                        }.onFailure { error = app.friendlyError(it) }
                        nav.navigate(Routes.HOME) { popUpTo(Routes.WELCOME) { inclusive = true } }
                    }
                },
            )
        }
        item {
            ActionRow(icon = R.drawable.ic_m3_refresh, label = "刷新") {
                loading = true
                scope.launch {
                    runCatching { app.client.loadDevices() }
                        .onSuccess { devices = it }
                        .onFailure { error = app.friendlyError(it) }
                    loading = false
                }
            }
        }
    }
}

@Composable
fun PairingScreen(app: DshWearApp, nav: NavHostController) {
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf("准备中") }
    var code by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var hostName by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val pending = app.pendingPairing
        if (pending == null) {
            error = "没有待处理的配对请求"
            return@LaunchedEffect
        }
        runCatching {
            val base = when (pending) {
                is PendingPairing.Ticket -> pending.base
                is PendingPairing.Session -> pending.base
            }
            val session = when (pending) {
                is PendingPairing.Ticket -> {
                    stage = "解析二维码"
                    app.api.resolvePairing(base, pending.ticket)
                }
                is PendingPairing.Session -> pending.session
            }
            stage = "认领配对"
            val device = app.identityStore.ensureIdentity()
            val proofKey = app.api.deriveProofKey(
                sessionId = session.sessionId,
                localPrivateKey = Codec.b64uDecode(device.privateKey, "privateKey"),
                serverPublicKey = session.serverPublicKey,
            )
            val claim = app.api.claimPairing(
                base = base,
                session = session,
                proofKey = proofKey,
                deviceId = device.deviceId,
                deviceName = device.deviceName,
                identityKey = device.publicKey,
            )
            code = claim.verificationCode
            android.util.Log.i("DshPairing", "session=${session.sessionId} code=${claim.verificationCode}")
            hostName = session.hostName
            stage = "等待电脑确认"
            val deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(5)
            while (System.currentTimeMillis() < deadline) {
                val status = app.api.pairingStatus(base, session, proofKey)
                if (status.state == "completed") {
                    val creds = status.credentials ?: error("服务器没有返回凭据")
                    app.identityStore.setCredentials(creds)
                    app.identityStore.setHost(
                        PairedHost(
                            serverUrl = base,
                            hostDeviceId = status.hostDeviceId ?: session.hostDeviceId,
                            hostName = status.hostName ?: session.hostName,
                            hostPublicKey = session.hostIdentityKey,
                            platform = "windows",
                            fingerprint = runCatching { app.api.fingerprint(session.hostIdentityKey) }.getOrNull(),
                            pairedAt = System.currentTimeMillis(),
                        ),
                    )
                    stage = "配对完成"
                    app.client.connect()
                    nav.navigate(Routes.SESSIONS) {
                        popUpTo(Routes.WELCOME) { inclusive = true }
                    }
                    return@runCatching
                }
                if (status.state == "failed" || status.state == "cancelled" || status.state == "expired") {
                    error = status.failureReason ?: "配对已结束：${status.state}"
                    return@runCatching
                }
                delay(2500)
            }
            error = "等待超时，请重新扫码"
        }.onFailure { error = app.friendlyError(it) }
    }

    DshScreen {
        item { PageHeader("配对 $hostName") }
        if (error != null) item { ErrorBanner(error!!) }
        item { Text(stage, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
        if (code != null) {
            item {
                Panel(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("核对码", style = MaterialTheme.typography.labelSmall)
                        Text(
                            text = code!!,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            item { EmptyHint("电脑端显示同一个数字就点允许。") }
        } else {
            item { Loading(stage) }
        }
        item {
            ActionRow(icon = R.drawable.ic_m3_close, label = "取消") {
                app.pendingPairing = null
                nav.popBackStack()
            }
        }
    }
}
