package probe

import com.kuinone.dsh.protocol.Codec
import com.kuinone.dsh.protocol.RpcChannel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Live probe: connects to the production relay with a paired throwaway device and dumps real RPC
 * results, so parsing bugs can be reproduced without a watch or emulator.
 */
private val json = Json { ignoreUnknownKeys = true; isLenient = true }

private fun field(obj: JsonObject, key: String): JsonObject? = obj[key]?.jsonObject
private fun text(obj: JsonObject, key: String): String? = obj[key]?.jsonPrimitive?.content

private fun refresh(http: OkHttpClient, base: String, deviceId: String, refreshToken: String): Pair<String, String> {
    val body = buildJsonObject {
        put("deviceId", deviceId)
        put("refreshToken", refreshToken)
    }.toString().toRequestBody("application/json".toMediaType())
    val response = http.newCall(Request.Builder().url("$base/api/v1/auth/refresh").post(body).build()).execute()
    val payload = json.parseToJsonElement(response.body!!.string()).jsonObject
    response.close()
    return text(payload, "accessToken")!! to (text(payload, "refreshToken") ?: refreshToken)
}

fun main(args: Array<String> = emptyArray()) {
    val credsFile = Path.of(System.getProperty("probe.creds") ?: "../.tmp/probe_device.json")
    val root = json.parseToJsonElement(credsFile.toFile().readText()).jsonObject
    val base = text(root, "serverUrl")!!
    val deviceId = text(root, "deviceId")!!
    val hostId = text(root, "hostDeviceId")!!
    val hostKey = Codec.b64uDecode(text(root, "hostPublicKey")!!, "host")
    val priv = Codec.b64uDecode(text(root, "privateKey")!!, "priv")
    val pub = Codec.b64uDecode(text(root, "publicKey")!!, "pub")
    val tokens = field(root, "credentials")!!.let { c -> field(c, "tokens") ?: c }
    val refreshToken = text(root, "refreshToken") ?: text(tokens, "refreshToken")!!

    val http = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    val (access, newRefresh) = refresh(http, base, deviceId, refreshToken)
    println("token refreshed (${access.take(12)}…)")

    val wsUrl = "wss://" + base.removePrefix("https://").removePrefix("http://") + "/ws/v1/connect"
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val relay = RelayTransport(http, scope, wsUrl, deviceId, access, hostId, priv, pub, hostKey)
    val rpc = RpcChannel(send = { relay.send(it) })
    scope.launch { relay.messages.collect { rpc.feed(it) } }
    relay.connectAsync()
    val ready = runBlocking { relay.awaitReady() }
    if (ready.isFailure) {
        println("connect failed: ${relay.failure.value ?: ready.exceptionOrNull()?.message}")
        return
    }
    println("connected (noise ready)")

    val calls = listOf(
        "session/list" to buildJsonObject { },
        "llm/listProviders" to buildJsonObject { },
        "llm/discoverModels" to buildJsonObject { },
        "permissionPresets/catalog" to buildJsonObject { },
        "fileReferences/list" to buildJsonObject { },
        "job/list" to buildJsonObject { },
    )
    runBlocking {
        for ((method, params) in calls) {
            val wrapped = buildJsonObject {
                put("endpoint", JsonPrimitive(method))
                put("payload", buildJsonObject { put("args", params) })
            }
            val result = runCatching { rpc.call("harness.remote.call", wrapped) }
            val body = result.getOrNull()?.toString() ?: "ERROR: ${result.exceptionOrNull()?.message}"
            println("== $method\n" + body.take(1500))
        }
    }
    // Descriptor discovery: send empty args and read which fields the gateway demands.
    val shapes = listOf(
        "workspace/pinSession" to """{"request":{"sessionId":"00000000-0000-7000-8000-000000000000"}}""",
        "workspace/pinSession" to """{"request":{"sessionId":"00000000-0000-7000-8000-000000000000","backend":"dsh"}}""",
        "session/rename" to """{"request":{"sessionId":"00000000-0000-7000-8000-000000000000","title":"t"}}""",
        "session/selectModel" to """{"request":{"sessionId":"00000000-0000-7000-8000-000000000000","backend":"wb2api","model":"x"}}""",
        "session/selectModel" to """{"request":{"sessionId":"00000000-0000-7000-8000-000000000000","provider":"wb2api","model":"x"}}""",
        "workspaceFiles/changes" to """{"workspaceFileScopeId":"00000000-0000-7000-8000-000000000000","path":"."}"""
    )
    runBlocking {
    for (m in shapes) {
        val wrapped = buildJsonObject {
            put("endpoint", JsonPrimitive(m.first))
            put("payload", buildJsonObject { put("args", json.parseToJsonElement(m.second)) })
        }
        val body = try {
            rpc.call("harness.remote.call", wrapped).toString()
        } catch (e: Exception) {
            "ERROR: ${e.message}"
        }
        println("== ${m.first} ${m.second}\n" + body.take(240))
    }
    }
    relay.close()
    if (newRefresh != refreshToken) println("refresh token rotated, update .tmp/probe_device.json")
}
