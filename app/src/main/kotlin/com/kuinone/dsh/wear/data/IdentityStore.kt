package com.kuinone.dsh.wear.data

import android.content.Context
import com.kuinone.dsh.protocol.Codec
import com.kuinone.dsh.protocol.UuidV7
import com.kuinone.dsh.protocol.X25519
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.security.SecureRandom

@Serializable
data class PairedHost(
    @SerialName("serverUrl") val serverUrl: String,
    @SerialName("hostDeviceId") val hostDeviceId: String,
    @SerialName("hostName") val hostName: String,
    @SerialName("hostPublicKey") val hostPublicKey: String,
    @SerialName("platform") val platform: String? = null,
    @SerialName("fingerprint") val fingerprint: String? = null,
    @SerialName("pairedAt") val pairedAt: Long = 0,
)

@Serializable
data class DeviceIdentity(
    @SerialName("deviceId") val deviceId: String,
    @SerialName("deviceName") val deviceName: String,
    @SerialName("privateKey") val privateKey: String,
    @SerialName("publicKey") val publicKey: String,
)

@Serializable
data class StoredCredentials(
    @SerialName("deviceId") val deviceId: String,
    @SerialName("accessToken") val accessToken: String,
    @SerialName("accessTokenExpiresAt") val accessTokenExpiresAt: Long,
    @SerialName("refreshToken") val refreshToken: String,
    @SerialName("refreshTokenExpiresAt") val refreshTokenExpiresAt: Long,
)

@Serializable
data class StoredState(
    @SerialName("serverUrl") val serverUrl: String? = null,
    @SerialName("identity") val identity: DeviceIdentity? = null,
    @SerialName("credentials") val credentials: StoredCredentials? = null,
    @SerialName("host") val host: PairedHost? = null,
)

/** Parsed content of a pairing QR code. */
sealed interface PairingQr {
    /** `https://<server>/pair#v1.<43-char ticket>` */
    data class Ticket(val base: String, val ticket: String) : PairingQr

    /** Legacy `{"type":"dsh.remote.pairing",...}` JSON. */
    data class Legacy(
        val base: String,
        val sessionId: String,
        val expiresAt: Long,
        val serverPublicKey: String,
        val scanSecret: String,
        val hostDeviceId: String,
        val hostName: String,
        val hostIdentityKey: String,
    ) : PairingQr
}

/**
 * Everything that must survive a reinstall-free relaunch: server origin, this device's X25519
 * identity, the device token pair, and the pinned Host identity.
 */
class IdentityStore(context: Context) {

    companion object {
        const val DEFAULT_SERVER = "https://dsh.r2049.cn"
        private const val PREFS = "dsh_wear_identity"
        private const val KEY = "state_v1"
        private val TICKET = Regex("^[A-Za-z0-9_-]{43}$")

        fun normalizeServerUrl(raw: String): String {
            var text = raw.trim()
            if (text.isEmpty()) return DEFAULT_SERVER
            if (!text.contains("://")) text = "https://$text"
            text = text.trimEnd('/')
            return text
        }

        /** Parses either QR form; returns null when the payload is not a pairing code. */
        /** True when [text] is a bare pairing ticket, with or without the `v1.` prefix. */
        fun isTicket(text: String): Boolean = TICKET.matches(text.trim().removePrefix("v1."))

        fun parseQr(text: String): PairingQr? {
            val trimmed = text.trim()
            if (trimmed.length > 2048) return null
            if (trimmed.startsWith("{")) {
                return runCatching {
                    val obj = Json.parseToJsonElement(trimmed) as JsonObject
                    if ((obj["type"] as? JsonPrimitive)?.content != "dsh.remote.pairing") return null
                    val host = obj["host"] as? JsonObject
                    val server = (obj["serverUrl"] as? JsonPrimitive)?.content ?: return null
                    PairingQr.Legacy(
                        base = normalizeServerUrl(server),
                        sessionId = (obj["sessionId"] as? JsonPrimitive)?.content ?: return null,
                        expiresAt = (obj["expiresAt"] as? JsonPrimitive)?.longOrNull ?: 0,
                        serverPublicKey = (obj["serverPublicKey"] as? JsonPrimitive)?.content ?: return null,
                        scanSecret = (obj["scanSecret"] as? JsonPrimitive)?.content ?: return null,
                        hostDeviceId = (host?.get("deviceId") as? JsonPrimitive)?.content.orEmpty(),
                        hostName = (host?.get("name") as? JsonPrimitive)?.content.orEmpty(),
                        hostIdentityKey = (host?.get("identityKey") as? JsonPrimitive)?.content.orEmpty(),
                    )
                }.getOrNull()
            }
            val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
            if (uri.scheme != "https" && uri.scheme != "http") return null
            if (uri.userInfo != null || uri.rawQuery != null) return null
            if (uri.path != "/pair") return null
            val fragment = uri.fragment ?: return null
            if (!fragment.startsWith("v1.")) return null
            val ticket = fragment.removePrefix("v1.")
            if (!TICKET.matches(ticket)) return null
            val base = "https://${uri.host}${if (uri.port > 0) ":${uri.port}" else ""}"
            return PairingQr.Ticket(base, ticket)
        }
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _state = MutableStateFlow(
        // A corrupt or unreadable store must not take the whole app down before the first frame.
        runCatching { load() }
            .onFailure { android.util.Log.e("IdentityStore", "load failed", it) }
            .getOrDefault(StoredState()),
    )
    val state: StateFlow<StoredState> = _state.asStateFlow()

    private fun load(): StoredState {
        val stored = prefs.getString(KEY, null) ?: return StoredState()
        val raw = SecretBox.open(stored) ?: return StoredState()
        val decoded = runCatching { codec.decodeFromString(StoredState.serializer(), raw) }
            .getOrDefault(StoredState())
        // Identifiers created before 1.0.1 were "wear-<uuid4>", which the Server refuses during claim
        // ("must be a UUIDv7 or ULID identifier"). No credentials exist yet for such an install, so the
        // identifier can be replaced while the X25519 keypair stays put.
        val migrated = decoded.identity
            ?.takeIf { !UuidV7.isServerDeviceId(it.deviceId) }
            ?.let { decoded.copy(identity = it.copy(deviceId = UuidV7.newDeviceId())) }
        if (migrated != null) {
            save(migrated)
            return migrated
        }
        // Rewrite legacy plain text (or a value the keystore could not open) in sealed form.
        if (!stored.startsWith(SecretBox.ENC_PREFIX)) save(decoded)
        return decoded
    }

    private fun save(next: StoredState) {
        val sealed = SecretBox.seal(codec.encodeToString(StoredState.serializer(), next))
        prefs.edit().putString(KEY, sealed).apply()
        _state.value = next
    }

    fun current(): StoredState = _state.value

    /** Creates the X25519 keypair on first launch; the private key never leaves the device. */
    fun ensureIdentity(deviceName: String = defaultDeviceName()): DeviceIdentity {
        val existing = _state.value.identity
        if (existing != null) return existing
        val privateKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val publicKey = X25519.publicFromPrivate(privateKey)
        val identity = DeviceIdentity(
            deviceId = UuidV7.newDeviceId(),
            deviceName = deviceName,
            privateKey = Codec.b64u(privateKey),
            publicKey = Codec.b64u(publicKey),
        )
        save(_state.value.copy(identity = identity))
        return identity
    }

    fun renameDevice(name: String) {
        val identity = _state.value.identity ?: return
        save(_state.value.copy(identity = identity.copy(deviceName = name.trim().ifEmpty { "Wear OS" })))
    }

    fun setServerUrl(url: String) {
        save(_state.value.copy(serverUrl = normalizeServerUrl(url)))
    }

    fun setCredentials(credentials: DeviceCredentials) {
        save(
            _state.value.copy(
                credentials = StoredCredentials(
                    deviceId = credentials.deviceId,
                    accessToken = credentials.accessToken,
                    accessTokenExpiresAt = credentials.accessTokenExpiresAt,
                    refreshToken = credentials.refreshToken,
                    refreshTokenExpiresAt = credentials.refreshTokenExpiresAt,
                ),
            ),
        )
    }

    fun setHost(host: PairedHost?) {
        save(_state.value.copy(host = host))
    }

    fun clearCredentials() {
        save(_state.value.copy(credentials = null))
    }

    /** Full sign-out: keeps the Noise identity so the Host's pin stays valid until revoked. */
    fun signOut() {
        save(_state.value.copy(credentials = null, host = null))
    }

    fun factoryReset() {
        prefs.edit().remove(KEY).apply()
        _state.value = StoredState()
    }

    fun defaultDeviceName(): String = "Wear OS"
}
