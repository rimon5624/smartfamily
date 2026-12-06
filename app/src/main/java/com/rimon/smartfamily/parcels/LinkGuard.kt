package com.rimon.smartfamily.parcels

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 2.3 link safety for parcel messages. A link is never opened to check it:
 *  1. official carrier / shop sites (exact domain) are trusted; look-alikes ("israelpost-delivery.xyz") are dangerous;
 *  2. short links (bit.ly …) are expanded by asking only the shortening service where they lead;
 *  3. tell-tale signs: payment / card / customs requests with a non-official link, punycode, raw IP, risky endings;
 *  4. optional Google Safe Browsing (free, non-commercial) with only 4-byte hash prefixes sent (privacy).
 */
object LinkGuard {
    enum class Verdict { NONE, SAFE, UNKNOWN, DANGER }
    data class Result(
        val verdict: Verdict, val host: String = "", val finalUrl: String = "", val reasons: List<String> = emptyList(),
        val officialCarrier: String = "", val bySafeBrowsing: Boolean = false,
    )

    /** carrier key → official domains (the link's host must be one of these or a sub-domain). */
    val official = mapOf(
        "israel_post" to listOf("israelpost.co.il"),
        "ups" to listOf("ups.com"), "dhl" to listOf("dhl.com"), "fedex" to listOf("fedex.com"),
        "amazon" to listOf("amazon.com"), "aliexpress" to listOf("aliexpress.com", "cainiao.com"),
        "ebay" to listOf("ebay.com"), "temu" to listOf("temu.com"), "shein" to listOf("shein.com"), "track" to listOf("17track.net"),
    )
    /** Home pages to open instead of a message's link ("open the official site"). */
    val homePages = mapOf(
        "israel_post" to "https://israelpost.co.il", "ups" to "https://www.ups.com", "dhl" to "https://www.dhl.com",
        "fedex" to "https://www.fedex.com", "amazon" to "https://www.amazon.com/gp/css/order-history", "aliexpress" to "https://www.aliexpress.com",
    )
    private val brandWords = listOf("israelpost", "israel-post", "ilpost", "postil", "doar", "dhl", "ups", "fedex", "amazon", "aliexpress", "cainiao", "post")
    private val shorteners = setOf("bit.ly", "tinyurl.com", "t.co", "goo.gl", "ow.ly", "is.gd", "cutt.ly", "rb.gy", "shorturl.at", "s.id", "tiny.cc", "t.ly", "rebrand.ly", "bl.ink")
    private val riskyTld = setOf("top", "xyz", "icu", "click", "live", "shop", "online", "buzz", "sbs", "cfd", "cyou", "rest", "monster", "link", "site", "info", "vip", "win", "loan", "work")
    private val paymentWords = listOf("לשלם", "תשלום", "שלם", "דמי", "עמלה", "מכס", "אשראי", "כרטיס", "₪", "ש\"ח", "שח ", "pay ", "payment", "fee", "customs", "card", "billing", "unpaid")

    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    fun normalize(u: String): String = if (u.startsWith("http", true)) u else "https://$u"
    fun hostOf(u: String): String = normalize(u).toHttpUrlOrNull()?.host?.lowercase()?.removePrefix("www.") ?: ""
    fun officialCarrierOf(host: String, trusted: Set<String> = emptySet()): String? {
        official.forEach { (k, ds) -> if (ds.any { host == it || host.endsWith(".$it") }) return k }
        if (trusted.any { host == it || host.endsWith(".$it") }) return "trusted"
        return null
    }

    /** Checks without network (used for tests and as the first pass). */
    fun quick(url: String, text: String, trusted: Set<String> = emptySet()): Result {
        val host = hostOf(url)
        if (host.isBlank()) return Result(Verdict.UNKNOWN, url, url, listOf("bad_address"))
        officialCarrierOf(host, trusted)?.let { return Result(Verdict.SAFE, host, normalize(url), officialCarrier = it) }
        val reasons = mutableListOf<String>()
        val label = host.substringBeforeLast('.')
        if (host.startsWith("xn--") || host.contains(".xn--")) reasons += "punycode"
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)) reasons += "ip"
        if (brandWords.any { label.replace(".", "").contains(it) }) reasons += "lookalike"
        if (host.substringAfterLast('.') in riskyTld) reasons += "risky_ending"
        if (normalize(url).startsWith("http://", true)) reasons += "not_secure"
        val low = text.lowercase()
        if (paymentWords.any { low.contains(it) }) reasons += "asks_payment"
        val danger = "lookalike" in reasons || "punycode" in reasons || "ip" in reasons || "asks_payment" in reasons
        return Result(if (danger) Verdict.DANGER else Verdict.UNKNOWN, host, normalize(url), reasons.ifEmpty { listOf("unknown_site") })
    }

    /** Full check: expand short links (asking only the shortening service), then quick checks, then Safe Browsing. */
    suspend fun check(url: String, text: String, trusted: Set<String>, safeBrowsingKey: String?): Result = withContext(Dispatchers.IO) {
        var u = normalize(url)
        repeat(3) {
            if (hostOf(u) !in shorteners) return@repeat
            val next = runCatching {
                http.newCall(Request.Builder().url(u).head().header("User-Agent", "SmartFamily-LinkCheck").build()).execute().use { it.header("Location") }
            }.getOrNull() ?: return@repeat
            u = u.toHttpUrlOrNull()?.resolve(next)?.toString() ?: next
        }
        var r = quick(u, text, trusted)
        if (!safeBrowsingKey.isNullOrBlank()) {
            when (safeBrowsing(u, safeBrowsingKey)) {
                true -> r = r.copy(verdict = Verdict.DANGER, reasons = listOf("safe_browsing") + r.reasons, bySafeBrowsing = true)
                false -> if (r.verdict == Verdict.UNKNOWN && r.reasons == listOf("unknown_site")) r = r.copy(reasons = listOf("unknown_site", "sb_clean"))
                null -> {}
            }
        }
        if (u != normalize(url)) r = r.copy(reasons = r.reasons + "short_link")
        r
    }

    // ---------- Google Safe Browsing v5, hash-prefix search ----------
    /** URL expressions per the Safe Browsing spec (simplified): host suffixes × path prefixes. */
    fun expressions(url: String): List<String> {
        val h = normalize(url).toHttpUrlOrNull() ?: return emptyList()
        val host = h.host.lowercase().trimEnd('.')
        val hosts = buildList {
            add(host)
            if (!Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(host)) {
                val parts = host.split('.')
                for (i in (parts.size - 5).coerceAtLeast(1) until parts.size - 1) add(parts.drop(i).joinToString("."))
            }
        }.distinct()
        val path = h.encodedPath.ifBlank { "/" }
        val paths = buildList {
            h.encodedQuery?.let { add("$path?$it") }
            add(path)
            val segs = path.trim('/').split('/').filter { it.isNotBlank() }
            add("/")
            var acc = ""
            segs.take(3).forEach { s -> acc += "/$s"; add("$acc/") }
        }.distinct().take(6)
        return hosts.flatMap { hh -> paths.map { "$hh$it" } }
    }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())

    /** true = on Google's lists, false = not, null = could not check. Only 4-byte prefixes leave the phone. */
    suspend fun safeBrowsing(url: String, key: String): Boolean? = withContext(Dispatchers.IO) {
        val full = expressions(url).map { sha(it) }
        if (full.isEmpty()) return@withContext null
        val q = full.joinToString("&") { "hashPrefixes=" + java.net.URLEncoder.encode(Base64.encodeToString(it.copyOf(4), Base64.NO_WRAP), "UTF-8") }
        runCatching {
            http.newCall(Request.Builder().url("https://safebrowsing.googleapis.com/v5/hashes:search?key=${java.net.URLEncoder.encode(key, "UTF-8")}&$q").build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                val o = json.parseToJsonElement(r.body?.string().orEmpty().ifBlank { "{}" }).jsonObject
                val got = o["fullHashes"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject["fullHash"]?.jsonPrimitive?.contentOrNull }
                    .map { Base64.decode(it, Base64.DEFAULT).toList() }.toSet()
                full.any { it.toList() in got }
            }
        }.getOrNull()
    }
}
