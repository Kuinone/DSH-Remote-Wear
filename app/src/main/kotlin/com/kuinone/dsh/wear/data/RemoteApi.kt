package com.kuinone.dsh.wear.data

import com.kuinone.dsh.protocol.Codec
import com.kuinone.dsh.protocol.X25519
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class ApiException(
    val status: Int,
    val code: String,
    override val message: String,
    val retryable: Boolean = false,
) : Exception(message)

data class TwoFactorChallenge(val challenge: String)

data class LoginResult(
    val accountToken: String,
    val expiresAt: Long?,
    val account: String?,
    val twoFactor: TwoFactorChallenge?,
)

data class DeviceCredentials(
    val deviceId: String,
    val accessToken: String,
    val accessTokenExpiresAt: Long,
    val refreshToken: String,
    val refreshTokenExpiresAt: Long,
)

data class RemoteDevice(
    val deviceId: String,
    val name: String,
    val role: String,
    val platform: String?,
    val identityKey: String?,
    val online: Boolean,
    val fingerprint: String?,
)

data class PairingSession(
    val sessionId: String,
    val expiresAt: Long,
    val serverPublicKey: String,
    val scanSecret: String,
    val hostDeviceId: String,
    val hostName: String,
    val hostIdentityKey: String,
)

data class PairingClaim(val state: String, val verificationCode: String, val expiresAt: Long)

data class PairingStatus(
    val state: String,
    val failureReason: String?,
    val credentials: DeviceCredentials?,
    val hostDeviceId: String?,
    val hostName: String?,
)

/**
 * REST side of the DSH Remote protocol (`docs/api-rest.md`): account login, device registration,
 * refresh, device directory and the device-pairing v1 QR flow.
 */
class RemoteApi(private val http: OkHttpClient) {

    companion object {
        private val JSON = "application/json".toMediaType()
        val DefaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        const val CAP_PAIRING = "dsh-pairing-v1"
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ---------------------------------------------------------------- auth

    suspend fun login(base: String, email: String, password: String): LoginResult {
        val body = buildJsonObject {
            put("email", email)
            put("password", password)
        }.toString()
        val obj = post("$base/api/v1/auth/login", body)
        val challenge = obj.str("challenge")
        if (obj.bool("twoFactorRequired") == true) {
            return LoginResult("", null, null, challenge?.let { TwoFactorChallenge(it) })
        }
        val token = obj.str("token") ?: throw ApiException(500, "INVALID_RESPONSE", "登录响应缺少 token")
        return LoginResult(token, obj.long("expiresAt"), obj.obj("account")?.str("email"), null)
    }

    suspend fun verifyTwoFactor(base: String, challenge: String, code: String): LoginResult {
        val body = buildJsonObject {
            put("challenge", challenge)
            put("code", code)
        }.toString()
        val obj = post("$base/api/v1/auth/2fa/verify", body)
        val token = obj.str("token") ?: throw ApiException(401, "AUTH_INVALID", "验证码无效")
        return LoginResult(token, obj.long("expiresAt"), obj.obj("account")?.str("email"), null)
    }

    /** Registers this device against an account token and returns the device token pair. */
    suspend fun registerDevice(
        base: String,
        accountToken: String,
        deviceId: String,
        deviceName: String,
        identityKey: String,
        clientVersion: String,
    ): DeviceCredentials {
        val body = buildJsonObject {
            put("v", 1)
            put(
                "device",
                buildJsonObject {
                    put("deviceId", deviceId)
                    put("name", deviceName)
                    put("role", "client")
                    put("platform", "android")
                    put("identityKey", identityKey)
                    put("clientVersion", clientVersion)
                },
            )
        }.toString()
        val obj = post("$base/api/v1/devices/register", body, bearer = accountToken)
        return credentials(deviceId, obj)
    }

    suspend fun refresh(base: String, deviceId: String, refreshToken: String): DeviceCredentials {
        val body = buildJsonObject {
            put("deviceId", deviceId)
            put("refreshToken", refreshToken)
        }.toString()
        val obj = post("$base/api/v1/auth/refresh", body)
        return credentials(deviceId, obj)
    }

    suspend fun pairingSupported(base: String): Boolean = runCatching {
        val obj = get("$base/api/v1/auth/oauth/providers")
        obj.obj("capabilities")?.str("devicePairing") == CAP_PAIRING
    }.getOrDefault(false)

    suspend fun me(base: String, token: String): JsonObject = get("$base/api/v1/me", bearer = token)

    suspend fun logoutDevice(base: String, token: String) {
        runCatching { delete("$base/api/v1/devices/self", bearer = token) }
    }

    // ------------------------------------------------------------- devices

    suspend fun devices(base: String, token: String, cursor: String? = null): Pair<List<RemoteDevice>, String?> {
        val suffix = if (cursor.isNullOrBlank()) "" else "&cursor=$cursor"
        val obj = get("$base/api/v1/devices?limit=50$suffix", bearer = token)
        val items = (obj["items"] as? JsonArray)?.mapNotNull { element ->
            (element as? JsonObject)?.let { device(it) }
        }.orEmpty()
        return items to obj.str("nextCursor")
    }

    suspend fun device(base: String, token: String, deviceId: String): RemoteDevice =
        device(get("$base/api/v1/devices/$deviceId", bearer = token))

    suspend fun presence(base: String, token: String, deviceId: String): Boolean? = runCatching {
        val obj = get("$base/api/v1/devices/$deviceId/presence", bearer = token)
        obj.bool("online") ?: obj.str("presence")?.let { it == "online" }
    }.getOrNull()

    // ------------------------------------------------------------- pairing

    /** `fragment-ticket-v1`: resolve the 43-char ticket from a QR code into the full session. */
    suspend fun resolvePairing(base: String, ticket: String): PairingSession {
        val body = buildJsonObject { put("ticket", ticket) }.toString()
        val obj = post("$base/api/v1/device-pairing/resolve", body)
        return pairingSession(obj)
    }

    suspend fun claimPairing(
        base: String,
        session: PairingSession,
        proofKey: ByteArray,
        deviceId: String,
        deviceName: String,
        identityKey: String,
    ): PairingClaim {
        val body = buildJsonObject {
            put("scanSecret", session.scanSecret)
            put(
                "device",
                buildJsonObject {
                    put("deviceId", deviceId)
                    put("name", deviceName)
                    put("role", "client")
                    put("platform", "android")
                    put("identityKey", identityKey)
                },
            )
        }.toString()
        val path = "/api/v1/device-pairing/sessions/${session.sessionId}/claim"
        val obj = post("$base$path", body, bearer = null, proof = proof(proofKey, path, body))
        return PairingClaim(
            state = obj.str("state") ?: "claimed",
            verificationCode = obj.str("verificationCode").orEmpty(),
            expiresAt = obj.long("expiresAt") ?: session.expiresAt,
        )
    }

    suspend fun pairingStatus(base: String, session: PairingSession, proofKey: ByteArray): PairingStatus {
        val path = "/api/v1/device-pairing/sessions/${session.sessionId}/mobile/status"
        val body = "{}"
        val obj = post("$base$path", body, bearer = null, proof = proof(proofKey, path, body))
        val creds = obj.obj("credentials")
        return PairingStatus(
            state = obj.str("state") ?: "unknown",
            failureReason = obj.str("failureReason"),
            credentials = creds?.let {
                val tokens = it.obj("tokens") ?: it
                val deviceId = it.obj("device")?.str("deviceId") ?: ""
                DeviceCredentials(
                    deviceId = deviceId,
                    accessToken = tokens.str("accessToken").orEmpty(),
                    accessTokenExpiresAt = tokens.long("accessTokenExpiresAt") ?: 0,
                    refreshToken = tokens.str("refreshToken").orEmpty(),
                    refreshTokenExpiresAt = tokens.long("refreshTokenExpiresAt") ?: 0,
                ).takeIf { c -> c.accessToken.isNotEmpty() }
            },
            hostDeviceId = obj.obj("host")?.str("deviceId"),
            hostName = obj.obj("host")?.str("name"),
        )
    }

    /**
     * Pairing proof for the phone side (`dsh-pairing-v1/mobile`):
     * `HMAC(HKDF(X25519(localPriv, serverPub), salt=sessionId, info="dsh-pairing-v1/mobile"), "POST\n<path>\n<sha256hex(body)>")`.
     */
    fun deriveProofKey(sessionId: String, localPrivateKey: ByteArray, serverPublicKey: String): ByteArray {
        val shared = X25519.scalarMultiply(localPrivateKey, Codec.b64uDecode(serverPublicKey, "serverPublicKey"))
        return Codec.hkdfSha256(
            ikm = shared,
            salt = sessionId.toByteArray(Charsets.UTF_8),
            info = "dsh-pairing-v1/mobile".toByteArray(Charsets.UTF_8),
            length = 32,
        )
    }

    fun proof(proofKey: ByteArray, path: String, body: String): String {
        val bodyHash = Codec.hex(Codec.sha256(body.toByteArray(Charsets.UTF_8)))
        val message = "POST\n$path\n$bodyHash".toByteArray(Charsets.UTF_8)
        return Codec.b64u(Codec.hmacSha256(proofKey, message))
    }

    fun fingerprint(identityKey: String): String =
        Codec.hex(Codec.sha256(Codec.b64uDecode(identityKey, "identityKey"))).lowercase()

    // ------------------------------------------------------------- plumbing

    private fun credentials(deviceId: String, obj: JsonObject): DeviceCredentials = DeviceCredentials(
        deviceId = obj.str("deviceId") ?: deviceId,
        accessToken = obj.str("accessToken") ?: throw ApiException(500, "INVALID_RESPONSE", "缺少 accessToken"),
        accessTokenExpiresAt = obj.long("accessTokenExpiresAt") ?: 0,
        refreshToken = obj.str("refreshToken").orEmpty(),
        refreshTokenExpiresAt = obj.long("refreshTokenExpiresAt") ?: 0,
    )

    private fun device(obj: JsonObject): RemoteDevice = RemoteDevice(
        deviceId = obj.str("deviceId").orEmpty(),
        name = obj.str("name") ?: obj.str("deviceId").orEmpty(),
        role = obj.str("role") ?: "host",
        platform = obj.str("platform"),
        identityKey = obj.str("identityKey"),
        online = obj.bool("online") ?: false,
        fingerprint = obj.str("fingerprint"),
    )

    private fun pairingSession(obj: JsonObject): PairingSession {
        val host = obj.obj("host") ?: JsonObject(emptyMap())
        return PairingSession(
            sessionId = obj.str("sessionId") ?: throw ApiException(400, "PAIRING_NOT_FOUND", "二维码无效"),
            expiresAt = obj.long("expiresAt") ?: 0,
            serverPublicKey = obj.str("serverPublicKey")
                ?: throw ApiException(400, "PAIRING_NOT_FOUND", "二维码缺少服务端公钥"),
            scanSecret = obj.str("scanSecret")
                ?: throw ApiException(400, "PAIRING_NOT_FOUND", "二维码缺少配对密钥"),
            hostDeviceId = host.str("deviceId").orEmpty(),
            hostName = host.str("name") ?: host.str("deviceId").orEmpty(),
            hostIdentityKey = host.str("identityKey").orEmpty(),
        )
    }

    private suspend fun get(url: String, bearer: String? = null): JsonObject =
        execute(Request.Builder().url(url).get(), bearer, null)

    private suspend fun delete(url: String, bearer: String? = null): JsonObject =
        execute(
            Request.Builder().url(url).delete("".toRequestBody(JSON)),
            bearer,
            null,
        )

    private suspend fun post(
        url: String,
        body: String,
        bearer: String? = null,
        proof: String? = null,
    ): JsonObject = execute(
        Request.Builder().url(url).post(body.toByteArray(Charsets.UTF_8).toRequestBody(JSON)),
        bearer,
        proof,
    )

    private suspend fun execute(builder: Request.Builder, bearer: String?, proof: String?): JsonObject =
        withContext(Dispatchers.IO) {
            builder.header("Accept", "application/json")
            if (bearer != null) builder.header("Authorization", "Bearer $bearer")
            if (proof != null) builder.header("X-DSH-Pairing-Proof", proof)
            val response = try {
                http.newCall(builder.build()).execute()
            } catch (error: Exception) {
                throw ApiException(0, "CONNECTION_FAILED", error.message ?: "无法连接服务器")
            }
            response.use { res ->
                val text = res.body?.string().orEmpty()
                if (res.isSuccessful) {
                    if (text.isBlank()) JsonObject(emptyMap())
                    else runCatching { json.parseToJsonElement(text) as JsonObject }
                        .getOrElse { throw ApiException(res.code, "INVALID_RESPONSE", "响应不是 JSON") }
                } else {
                    val error = runCatching { (json.parseToJsonElement(text) as JsonObject).obj("error") }
                        .getOrNull()
                    throw ApiException(
                        status = res.code,
                        code = error?.str("code") ?: httpCode(res.code),
                        message = error?.str("message") ?: text.take(200).ifBlank { "请求失败 (${res.code})" },
                        retryable = error?.bool("retryable") ?: (res.code == 429 || res.code >= 500),
                    )
                }
            }
        }

    private fun httpCode(status: Int): String = when {
        status == 401 -> "AUTH_INVALID"
        status == 403 -> "AUTH_REQUIRED"
        status == 404 -> "NOT_FOUND"
        status == 429 -> "RATE_LIMITED"
        status >= 500 -> "CONNECTION_FAILED"
        else -> "HTTP_$status"
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    @Suppress("unused")
    private fun JsonElement.string(): String? = (this as? JsonPrimitive)?.content
}
