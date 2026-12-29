package tv.own.owntv.features.doorbell

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/*
 * The small part of Home Assistant's API the doorbell alert uses. No Android classes, so the unit tests
 * run it against a local server. Rule: never log the address, a password or a token.
 */

/** Where Home Assistant is and the token that opens it. Its text form never shows the token. */
class HaSession(val address: String, val token: String) {
    override fun equals(other: Any?) = other is HaSession && other.address == address && other.token == token
    override fun hashCode() = 31 * address.hashCode() + token.hashCode()
    override fun toString() = "HaSession"
}

/** One thing Home Assistant knows about: a doorbell event, a camera… */
data class HaEntity(val id: String, val name: String, val deviceClass: String)

sealed class HaFailure(message: String) : Exception(message) {
    /** No answer at that address, or something there that is not Home Assistant. */
    class Unreachable : HaFailure("unreachable")
    /** The user name and password, or the stored token, were not accepted. */
    class Refused : HaFailure("refused")
    /** The account asks for a second step, which this sign-in cannot give. */
    class NeedsSecondStep : HaFailure("second step")
    /** Home Assistant answered a request with an error. */
    class Command(val code: String) : HaFailure("command: $code")
}

/**
 * The addresses that what the user typed can mean, as `scheme://host:port`, in the order to try them. With the
 * port left out, Home Assistant may be on its own port 8123 or on the web's usual one: a full address, as copied
 * from a browser, is tried as it stands first; a bare name or number, on 8123 first. Empty if unusable.
 */
internal fun haAddresses(typed: String): List<String> {
    val text = typed.trim().trimEnd('/')
    if (text.isEmpty()) return emptyList()
    val hasScheme = text.contains("://")
    val url = (if (hasScheme) text else "http://$text").toHttpUrlOrNull() ?: return emptyList()
    val authority = text.substringAfter("://").substringBefore('/')
    val hasPort = authority.substringAfterLast(']').contains(':')
    val ports = when {
        hasPort -> listOf(url.port)
        hasScheme -> listOf(url.port, HA_PORT)
        else -> listOf(HA_PORT, url.port)
    }
    return ports.map { okhttp3.HttpUrl.Builder().scheme(url.scheme).host(url.host).port(it).build().toString().trimEnd('/') }
}

private const val HA_PORT = 8123

class HomeAssistantClient(
    /** Its own client: Home Assistant is on the home network, so the IPTV proxy, DNS and User-Agent never apply. */
    private val http: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        // Finds a connection that died quietly (Home Assistant restarted, the Wi-Fi dropped).
        .pingInterval(30, TimeUnit.SECONDS)
        .build(),
) {
    /** Opens a connection and signs in with the stored token. The caller closes it. */
    suspend fun connect(session: HaSession): HaSocket {
        val socket = HaSocket(session.token)
        socket.open(http, session.address)
        return socket
    }

    /**
     * Signs in with a Home Assistant user name and password and returns a long-lived token of its own,
     * listed in that user's profile as [clientName], where it can be removed. The password is used once
     * and not kept, and the short sign-in it opened is ended. Of [addresses], the first where Home Assistant
     * answers is used; the password goes to that one only.
     */
    suspend fun signIn(addresses: List<String>, user: String, password: String, clientName: String): HaSession {
        var failure: HaFailure = HaFailure.Unreachable()
        for (address in addresses) {
            val flowId = try {
                openSignIn(address)
            } catch (e: HaFailure) {
                // Home Assistant turning this device away says more than the other port not answering.
                if (failure !is HaFailure.Refused) failure = e
                continue
            }
            return finishSignIn(address, flowId, user, password, clientName)
        }
        throw failure
    }

    /** Home Assistant takes an app's own web address as its id; its own address always passes. */
    private fun clientIdFor(address: String) = "$address/"

    /** Asks for a sign-in at [address], which only Home Assistant answers, and returns its id. */
    private suspend fun openSignIn(address: String): String = postJson(
        "$address/auth/login_flow",
        JSONObject().put("client_id", clientIdFor(address)).put("redirect_uri", clientIdFor(address))
            .put("handler", JSONArray().put("homeassistant").put(JSONObject.NULL)),
    ).optString("flow_id").ifEmpty { throw HaFailure.Unreachable() }

    private suspend fun finishSignIn(address: String, flowId: String, user: String, password: String, clientName: String): HaSession {
        val clientId = clientIdFor(address)
        val step = postJson(
            "$address/auth/login_flow/$flowId",
            JSONObject().put("client_id", clientId).put("username", user).put("password", password),
        )
        if (step.optString("type") != "create_entry") {
            val wrong = (step.optJSONObject("errors")?.length() ?: 0) > 0
            throw if (wrong || step.optString("step_id") == "init") HaFailure.Refused() else HaFailure.NeedsSecondStep()
        }
        val tokens = post(
            "$address/auth/token",
            FormBody.Builder().add("grant_type", "authorization_code")
                .add("code", step.getString("result")).add("client_id", clientId).build(),
        )
        val short = tokens.optString("access_token").ifEmpty { throw HaFailure.Refused() }
        try {
            val socket = connect(HaSession(address, short))
            try {
                // Home Assistant refuses a second token with the same name, so each carries its time.
                val made = socket.call("auth/long_lived_access_token") {
                    put("client_name", "$clientName ${System.currentTimeMillis() / 1000}")
                    put("lifespan", TOKEN_DAYS)
                }
                return HaSession(address, made as? String ?: throw HaFailure.Command("no_token"))
            } finally {
                socket.close()
            }
        } finally {
            tokens.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { refresh ->
                withContext(kotlinx.coroutines.NonCancellable) {
                    runCatching { post("$address/auth/revoke", FormBody.Builder().add("token", refresh).build()) }
                }
            }
        }
    }

    /** Every doorbell and camera this user may see. */
    suspend fun entities(session: HaSession): List<HaEntity> {
        val socket = connect(session)
        try {
            val states = socket.call("get_states") as? JSONArray ?: return emptyList()
            return (0 until states.length()).mapNotNull { i ->
                val state = states.optJSONObject(i) ?: return@mapNotNull null
                val attributes = state.optJSONObject("attributes")
                val id = state.optString("entity_id").ifEmpty { return@mapNotNull null }
                HaEntity(id, attributes?.optString("friendly_name").orEmpty().ifEmpty { id }, attributes?.optString("device_class").orEmpty())
            }
        } finally {
            socket.close()
        }
    }

    private suspend fun postJson(url: String, body: JSONObject): JSONObject = post(url, body.toString().toRequestBody(JSON))

    private suspend fun post(url: String, body: RequestBody): JSONObject = withContext(Dispatchers.IO) {
        try {
            http.newCall(Request.Builder().url(url).post(body).build()).execute().use { response ->
                val text = response.body.string()
                when {
                    response.isSuccessful -> if (text.isBlank()) JSONObject() else JSONObject(text)
                    response.code == 401 || response.code == 403 -> throw HaFailure.Refused()
                    else -> throw HaFailure.Unreachable()
                }
            }
        } catch (e: IOException) {
            throw HaFailure.Unreachable()
        } catch (e: org.json.JSONException) {
            throw HaFailure.Unreachable()
        }
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        const val TOKEN_DAYS = 3650
    }
}

/** One signed-in connection to Home Assistant. Safe to use from any thread; events arrive on OkHttp's. */
class HaSocket internal constructor(private val token: String) : WebSocketListener() {
    private val ready = CompletableDeferred<Unit>()
    private val ended = CompletableDeferred<HaFailure>()
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<Any?>>()
    private val listeners = ConcurrentHashMap<Int, (JSONObject) -> Unit>()
    private var lastId = 0
    @Volatile private var socket: WebSocket? = null

    internal suspend fun open(http: OkHttpClient, address: String) {
        // The address was checked when it was typed (haAddresses); a damaged stored one is just unreachable.
        val url = "$address/api/websocket".toHttpUrlOrNull() ?: throw HaFailure.Unreachable()
        socket = http.newWebSocket(Request.Builder().url(url).build(), this)
        try {
            withTimeout(ANSWER_MS) { ready.await() }
        } catch (e: TimeoutCancellationException) {
            close()
            throw HaFailure.Unreachable()
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    /** Suspends until the connection is gone. */
    suspend fun awaitEnd(): HaFailure = ended.await()

    /** Sends one command and returns its `result`. */
    suspend fun call(type: String, fields: JSONObject.() -> Unit = {}): Any? = await(send(type, null, fields))

    /** Sends a command that keeps reporting to [onEvent] until [unsubscribe]. Returns its id. */
    suspend fun subscribe(type: String, fields: JSONObject.() -> Unit, onEvent: (JSONObject) -> Unit): Int {
        val id = send(type, onEvent, fields)
        try {
            await(id)
        } catch (e: Throwable) {
            unsubscribe(id)
            throw e
        }
        return id
    }

    fun unsubscribe(id: Int) {
        if (listeners.remove(id) != null) send("unsubscribe_events", null) { put("subscription", id) }.also { waiting.remove(it) }
    }

    fun close() {
        socket?.close(NORMAL_CLOSE, null)
        end(HaFailure.Unreachable())
    }

    /** Ids must reach Home Assistant in rising order, so numbering and sending are one step. */
    @Synchronized
    private fun send(type: String, onEvent: ((JSONObject) -> Unit)?, fields: JSONObject.() -> Unit): Int {
        val id = ++lastId
        val answer = CompletableDeferred<Any?>()
        waiting[id] = answer
        if (onEvent != null) listeners[id] = onEvent
        val sent = socket?.send(JSONObject().apply(fields).put("id", id).put("type", type).toString()) == true
        if (!sent || ended.isCompleted) answer.completeExceptionally(HaFailure.Unreachable())
        return id
    }

    private suspend fun await(id: Int): Any? {
        val answer = waiting[id] ?: throw HaFailure.Unreachable()
        try {
            return withTimeout(ANSWER_MS) { answer.await() }
        } catch (e: TimeoutCancellationException) {
            throw HaFailure.Unreachable()
        } finally {
            waiting.remove(id)
        }
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (message.optString("type")) {
            "auth_required" -> webSocket.send(JSONObject().put("type", "auth").put("access_token", token).toString())
            "auth_ok" -> ready.complete(Unit)
            "auth_invalid" -> end(HaFailure.Refused())
            "result" -> waiting[message.optInt("id")]?.let { answer ->
                if (message.optBoolean("success")) answer.complete(message.opt("result"))
                else answer.completeExceptionally(HaFailure.Command(message.optJSONObject("error")?.optString("code").orEmpty()))
            }
            "event" -> message.optJSONObject("event")?.let { listeners[message.optInt("id")]?.invoke(it) }
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(NORMAL_CLOSE, null)
        end(HaFailure.Unreachable())
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = end(HaFailure.Unreachable())

    private fun end(why: HaFailure) {
        ended.complete(why)
        ready.completeExceptionally(why)
        waiting.values.forEach { it.completeExceptionally(why) }
        listeners.clear()
    }

    private companion object {
        const val NORMAL_CLOSE = 1000
        const val ANSWER_MS = 15_000L
    }
}
