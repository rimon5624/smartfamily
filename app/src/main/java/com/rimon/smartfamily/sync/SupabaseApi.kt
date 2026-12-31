package com.rimon.smartfamily.sync

import com.rimon.smartfamily.security.KeystoreCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class SupabaseException(val code: Int, message: String, /** 3.2: the server's own short name of the problem, such as "email_not_confirmed". */ val reason: String = "") : IOException(message) {
    /**
     * The server refused this particular row for good (row-level security or bad data). Anything else —
     * missing table, missing permission, foreign key not there yet, auth — is a sync error: the rows stay
     * dirty and are sent again next time (2.0.1: before, those rows were wrongly marked as sent).
     */
    val isRejection: Boolean get() = code in 400..499 && code != 401 && message.orEmpty().let { m ->
        m.contains("row-level security", true) || m.contains("check constraint", true) || m.contains("invalid input syntax", true)
    } && !message.orEmpty().contains("permission denied", true)
}

@Serializable
data class AuthUser(val id: String, val email: String? = null)

/** 3.2: what a parent's one-time code gives a child's tablet. */
@Serializable
data class ChildLink(val session: Session, @SerialName("family_id") val familyId: String, @SerialName("member_id") val memberId: String, val name: String = "")

/** 3.2: where I stand in a family: PENDING, ACTIVE or GONE; [Access.live] is false after the parents disconnected this device. */
@Serializable
data class FamilyState(@SerialName("family_id") val familyId: String, @SerialName("member_id") val memberId: String = "", val role: String = "", val state: String = "", val family: String = "")
@Serializable
data class Access(val live: Boolean = true, val families: List<FamilyState> = emptyList())
@Serializable
data class ChildDevice(@SerialName("member_id") val memberId: String, val managed: Boolean = true, val devices: Int = 0, @SerialName("last_seen") val lastSeen: Long? = null)
@Serializable
data class DeviceCode(val code: String = "", @SerialName("expires_at") val expiresAt: Long = 0, val error: String = "")

@Serializable
data class Session(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Long = 3600,
    val user: AuthUser? = null,
    val expiresAt: Long = 0,
)

/**
 * Minimal Supabase client over plain HTTPS: Auth (GoTrue) and the REST API (PostgREST).
 * Only the project URL and the public anon key live on the phone; row-level security on the
 * server decides what each user may read or write.
 */
open class SupabaseApi(
    private val crypto: KeystoreCrypto,
    private val config: suspend () -> Pair<String, String>,
) {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    // ---- session storage (encrypted with the Keystore) ----

    fun session(): Session? = crypto.get(SESSION)?.let { runCatching { json.decodeFromString<Session>(it) }.getOrNull() }

    private fun saveSession(s: Session?) {
        val stamped = s?.copy(expiresAt = System.currentTimeMillis() + s.expiresIn * 1000)
        crypto.put(SESSION, stamped?.let { json.encodeToString(Session.serializer(), it) })
    }

    open val isSignedIn: Boolean get() = session() != null

    // ---- auth ----

    suspend fun signUp(email: String, password: String): Session? {
        val body = buildJsonObject { put("email", email); put("password", password) }
        val text = call("POST", "/auth/v1/signup", body.toString(), auth = false)
        // When email confirmation is on, Supabase returns the user without a session.
        val s = runCatching { json.decodeFromString<Session>(text) }.getOrNull()
        saveSession(s)
        return s
    }

    /** 3.2: the address already has an account (the server hides it: it answers with a user without identities). */
    suspend fun signUpState(email: String, password: String): Pair<Session?, Boolean> {
        val text = call("POST", "/auth/v1/signup", buildJsonObject { put("email", email); put("password", password) }.toString(), auth = false)
        val s = runCatching { json.decodeFromString<Session>(text) }.getOrNull()
        if (s != null) saveSession(s)
        val known = s == null && runCatching { ((json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject)["identities"] as? kotlinx.serialization.json.JsonArray)?.isEmpty() }.getOrNull() == true
        return s to known
    }

    suspend fun resendConfirmation(email: String) {
        call("POST", "/auth/v1/resend", buildJsonObject { put("type", "signup"); put("email", email) }.toString(), auth = false)
    }

    /** 3.2: connects this device to a child's profile with the parents' one-time code. */
    suspend fun linkChildDevice(code: String): ChildLink {
        val text = call("POST", "/functions/v1/child-link", buildJsonObject { put("code", code) }.toString(), auth = false)
        return json.decodeFromString<ChildLink>(text).also { saveSession(it.session) }
    }

    suspend fun myAccess(): Access = json.decodeFromString(rpc("my_access", buildJsonObject { }))
    suspend fun childDevices(family: String): List<ChildDevice> = json.decodeFromString(rpc("child_devices", buildJsonObject { put("p_family", family) }))
    suspend fun deviceCode(member: String): DeviceCode = json.decodeFromString(rpc("create_device_code", buildJsonObject { put("p_member", member) }))
    suspend fun disconnectChild(member: String): Boolean = rpc("disconnect_child", buildJsonObject { put("p_member", member) }).trim() == "true"
    suspend fun setMyLook(color: String, avatar: String): Boolean = rpc("set_my_look", buildJsonObject { put("p_color", color); put("p_avatar", avatar) }).trim() == "true"

    /** Forgets the session on this device only. */
    fun dropSession() = saveSession(null)

    suspend fun signIn(email: String, password: String): Session {
        val body = buildJsonObject { put("email", email); put("password", password) }
        val text = call("POST", "/auth/v1/token?grant_type=password", body.toString(), auth = false)
        val s = json.decodeFromString<Session>(text)
        saveSession(s)
        return s
    }

    suspend fun signOut() {
        runCatching { call("POST", "/auth/v1/logout", "{}") }
        saveSession(null)
    }

    /** For the realtime socket (2.2): project URL, anon key and a fresh access token. */
    suspend fun realtimeCredentials(): Triple<String, String, String> { val (u, k) = config(); return Triple(u, k, accessToken()) }
    val socketClient: OkHttpClient get() = http

    private val tokenLock = kotlinx.coroutines.sync.Mutex()
    private suspend fun accessToken(): String = tokenLock.withLock { validToken() }
    private suspend fun validToken(): String {
        val s = session() ?: throw SupabaseException(401, "Not signed in")
        if (System.currentTimeMillis() < s.expiresAt - 60_000) return s.accessToken
        val body = buildJsonObject { put("refresh_token", s.refreshToken) }
        val text = call("POST", "/auth/v1/token?grant_type=refresh_token", body.toString(), auth = false)
        val fresh = json.decodeFromString<Session>(text)
        saveSession(fresh)
        return fresh.accessToken
    }

    // ---- REST ----

    open suspend fun upsert(table: String, rowsJson: String, onConflict: String) {
        call(
            "POST", "/rest/v1/$table?on_conflict=$onConflict", rowsJson,
            extraHeaders = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"),
        )
    }

    /** 2.5: one write-only row (crash reports, parcel samples). */
    suspend fun insert(table: String, rowJson: String) {
        call("POST", "/rest/v1/$table", rowJson, extraHeaders = mapOf("Prefer" to "return=minimal"))
    }

    /** Rows changed on the server after [since] (server milliseconds), oldest first. */
    open suspend fun changedSince(table: String, since: Long, limit: Int = 500): String =
        call("GET", "/rest/v1/$table?select=*&updated_at=gt.$since&order=updated_at.asc&limit=$limit", null)

    /** 2.2: calls an Edge Function as the signed-in user. */
    suspend fun function(name: String, query: String = ""): String = call("POST", "/functions/v1/$name" + (if (query.isBlank()) "" else "?$query"), "{}")

    suspend fun rpc(function: String, args: JsonElement): String =
        call("POST", "/rest/v1/rpc/$function", args.toString())

    // ---- Storage (encrypted chat media) ----

    suspend fun uploadObject(bucket: String, path: String, bytes: ByteArray) = withContext(Dispatchers.IO) {
        testServer?.let { t -> val (code, text) = t("POST", "/storage/v1/object/$bucket/$path", null); if (code !in 200..299) throw SupabaseException(code, text); testFiles[path] = bytes; return@withContext }
        val (url, anonKey) = config()
        val req = Request.Builder()
            .url("$url/storage/v1/object/$bucket/$path")
            .header("apikey", anonKey)
            .header("Authorization", "Bearer ${accessToken()}")
            .post(bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw SupabaseException(r.code, errorMessage(r.body?.string().orEmpty(), r.code))
        }
    }

    suspend fun downloadObject(bucket: String, path: String): ByteArray = withContext(Dispatchers.IO) {
        testServer?.let { t -> t("GET", "/storage/v1/object/$bucket/$path", null); return@withContext testFiles[path] ?: throw SupabaseException(404, "HTTP 404") }
        val (url, anonKey) = config()
        val req = Request.Builder()
            .url("$url/storage/v1/object/authenticated/$bucket/$path")
            .header("apikey", anonKey)
            .header("Authorization", "Bearer ${accessToken()}")
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw SupabaseException(r.code, "HTTP ${r.code}")
            r.body!!.bytes()
        }
    }

    private suspend fun call(
        method: String,
        path: String,
        body: String?,
        auth: Boolean = true,
        extraHeaders: Map<String, String> = emptyMap(),
    ): String = withContext(Dispatchers.IO) {
        testServer?.let { t ->
            val (code, text) = t(method, path, body)
            if (code !in 200..299) throw SupabaseException(code, errorMessage(text, code), reasonOf(text))
            return@withContext text
        }
        val (url, anonKey) = config()
        if (url.isBlank() || anonKey.isBlank()) throw SupabaseException(0, "Supabase is not connected")
        if (!url.startsWith("https://")) throw SupabaseException(0, "The Supabase URL must start with https://")
        val builder = Request.Builder()
            .url(url + path)
            .header("apikey", anonKey)
            .header("Accept", "application/json")
        // New-style keys (sb_publishable_...) are not JWTs: send them only as apikey.
        if (auth) builder.header("Authorization", "Bearer ${accessToken()}")
        else if (!anonKey.startsWith("sb_")) builder.header("Authorization", "Bearer $anonKey")
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        val reqBody = body?.toRequestBody(jsonType)
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(reqBody ?: "{}".toRequestBody(jsonType))
            "PATCH" -> builder.patch(reqBody ?: "{}".toRequestBody(jsonType))
            else -> throw IllegalArgumentException(method)
        }
        http.newCall(builder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw SupabaseException(resp.code, errorMessage(text, resp.code), reasonOf(text))
            text
        }
    }

    /** Only the emulator tests set this: the server's answers (status, body) without a network. */
    @androidx.annotation.VisibleForTesting var testServer: ((method: String, path: String, body: String?) -> Pair<Int, String>)? = null

    @androidx.annotation.VisibleForTesting val testFiles = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    private fun reasonOf(text: String): String = runCatching {
        val o = json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
        listOf("error_code", "error").firstNotNullOfOrNull { k -> (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content }.orEmpty()
    }.getOrDefault("")

    private fun errorMessage(text: String, code: Int): String = runCatching {
        val obj = json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
        listOf("msg", "message", "error_description", "error")
            .firstNotNullOfOrNull { k -> obj[k]?.toString()?.trim('"') }
    }.getOrNull() ?: "HTTP $code"

    companion object {
        private const val SESSION = "supabase_session"
    }
}
