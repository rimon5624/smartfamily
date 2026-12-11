package com.rimon.smartfamily.parcels

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.rimon.smartfamily.AppContainer
import com.rimon.smartfamily.MainActivity
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.ParcelEntity
import com.rimon.smartfamily.sync.SyncScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID

/** A parcel message we were not sure about: kept on this phone only (encrypted) until the user decides. */
@Serializable
data class ReviewItem(
    val id: String, val at: Long, val source: String, val sender: String, val text: String,
    val details: ParcelDetails, val verdict: String, val reasons: List<String>, val host: String = "",
    val bySafeBrowsing: Boolean = false, val familyId: String = "",
    val rejectedAt: Long? = null,   // 2.6: in "Rejected" since …
)

/**
 * 2.3 the parcel pipeline. Every captured message goes through: parcel? (on the phone) → link check → then
 *  - clearly a pick-up notice from a trusted / link-less source → added to the family's list and announced;
 *  - not sure, or the link looks dangerous → put in "To check" on this phone, with a notification that asks;
 *  - not about a parcel → dropped at once (never stored, never shown).
 */
object ParcelInbox {
    private const val CHANNEL = "parcels"
    private const val REVIEW_KEY = "parcel_review"
    private const val SB_KEY = "safe_browsing_key"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private val _review = MutableStateFlow<List<ReviewItem>>(emptyList())
    val review = _review.asStateFlow()

    private fun prefs(c: Context) = c.getSharedPreferences("sf_parcels", Context.MODE_PRIVATE)
    private fun container(c: Context): AppContainer = (c.applicationContext as SmartFamilyApp).container

    // ---- settings ----
    fun smsOn(c: Context) = prefs(c).getBoolean("sms", false)
    fun setSmsOn(c: Context, on: Boolean) = prefs(c).edit().putBoolean("sms", on).apply()
    fun appsOn(c: Context): Set<String> = prefs(c).getStringSet("apps", DEFAULT_APPS) ?: DEFAULT_APPS
    fun setAppsOn(c: Context, s: Set<String>) = prefs(c).edit().putStringSet("apps", s).apply()
    fun nearbyOn(c: Context) = prefs(c).getBoolean("nearby", false)
    fun setNearbyOn(c: Context, on: Boolean) = prefs(c).edit().putBoolean("nearby", on).apply()
    fun trusted(c: Context): Set<String> = prefs(c).getStringSet("trusted", emptySet()) ?: emptySet()
    fun trust(c: Context, host: String) = prefs(c).edit().putStringSet("trusted", trusted(c) + host.lowercase()).apply()
    fun untrust(c: Context, host: String) = prefs(c).edit().putStringSet("trusted", trusted(c) - host).apply()
    /** 2.4.1 list order on this phone: NEW (newest first), OLD (oldest first), DEADLINE (closest last pick-up day first). */
    fun sortMode(c: Context): String = prefs(c).getString("sort", "NEW") ?: "NEW"
    fun setSortMode(c: Context, m: String) = prefs(c).edit().putString("sort", m).apply()
    fun safeBrowsingKey(c: Context): String? = container(c).crypto.get(SB_KEY)
    fun setSafeBrowsingKey(c: Context, k: String?) = container(c).crypto.put(SB_KEY, k?.trim()?.ifBlank { null })

    val DEFAULT_APPS = setOf("com.whatsapp", "com.whatsapp.w4b", "com.google.android.gm", "com.microsoft.office.outlook", "com.samsung.android.email.provider")
    val APP_NAMES = linkedMapOf(
        "com.whatsapp" to "WhatsApp", "com.whatsapp.w4b" to "WhatsApp Business", "com.google.android.gm" to "Gmail",
        "com.microsoft.office.outlook" to "Outlook", "com.samsung.android.email.provider" to "Samsung Email",
    )

    // ---- review queue (encrypted at rest with the phone's keystore) ----
    fun loadReview(c: Context): List<ReviewItem> {
        val l = runCatching { container(c).crypto.get(REVIEW_KEY)?.let { json.decodeFromString<List<ReviewItem>>(it) } }.getOrNull().orEmpty()
            .filter { System.currentTimeMillis() - it.at < 30L * 86_400_000L }
        _review.value = l
        return l
    }
    private fun saveReview(c: Context, l: List<ReviewItem>) { container(c).crypto.put(REVIEW_KEY, json.encodeToString(l.takeLast(40))); _review.value = l.takeLast(40) }
    private fun removeReview(c: Context, id: String) = saveReview(c, loadReview(c).filter { it.id != id })

    // ---- 2.6: rejected messages are kept 60 days (encrypted) and can be put back to "To check" ----
    private const val REJECTED_KEY = "parcel_rejected"
    private val _rejected = kotlinx.coroutines.flow.MutableStateFlow<List<ReviewItem>>(emptyList())
    val rejected: kotlinx.coroutines.flow.StateFlow<List<ReviewItem>> = _rejected
    fun loadRejected(c: Context): List<ReviewItem> {
        val l = runCatching { container(c).crypto.get(REJECTED_KEY)?.let { json.decodeFromString<List<ReviewItem>>(it) } }.getOrNull().orEmpty()
            .filter { System.currentTimeMillis() - (it.rejectedAt ?: it.at) < 60L * 86_400_000L }
        _rejected.value = l
        return l
    }
    private fun saveRejected(c: Context, l: List<ReviewItem>) { val k = l.sortedByDescending { it.rejectedAt ?: it.at }.take(100); container(c).crypto.put(REJECTED_KEY, json.encodeToString(k)); _rejected.value = k }
    /** "Not a parcel" / "Delete" → moved to "Rejected" (60 days), never lost by one wrong tap. */
    fun dismiss(c: Context, id: String) {
        val item = loadReview(c).firstOrNull { it.id == id } ?: return
        removeReview(c, id)
        saveRejected(c, loadRejected(c) + item.copy(rejectedAt = System.currentTimeMillis()))
    }
    fun restore(c: Context, id: String) {
        val item = loadRejected(c).firstOrNull { it.id == id } ?: return
        saveRejected(c, loadRejected(c).filter { it.id != id })
        saveReview(c, loadReview(c) + item.copy(rejectedAt = null, at = maxOf(item.at, System.currentTimeMillis() - 29L * 86_400_000L)))
    }
    fun forgetRejected(c: Context, id: String) = saveRejected(c, loadRejected(c).filter { it.id != id })
    fun clearRejected(c: Context) = saveRejected(c, emptyList())

    /** The user confirmed a message: add it (a dangerous link is never kept). */
    suspend fun approve(c: Context, item: ReviewItem) {
        val keepLink = item.verdict != LinkGuard.Verdict.DANGER.name
        add(c, item.familyId.ifBlank { container(c).settings.current().activeFamilyId }, item.details.copy(link = if (keepLink) item.details.link else ""),
            item.source, if (keepLink) item.verdict else LinkGuard.Verdict.NONE.name, announce = false)
        removeReview(c, item.id)
    }

    /**
     * 2.4: once after the update, read again what is already here with the new parser —
     *  - "To check" items get their details worked out again from the stored message;
     *  - parcels on the list are filled in (place, address, number, original message …) from the matching SMS of the last
     *    30 days, when SMS reading is allowed. Nothing new is added and dismissed messages do not come back.
     */
    suspend fun reparseOnce(c: Context) = lock.withLock {
        val p = prefs(c)
        if (p.getInt("parsed_v", 0) >= PARSER_VERSION) return@withLock
        val items = loadReview(c)
        if (items.isNotEmpty()) saveReview(c, items.map { it.copy(details = reparsed(it.text, it.sender, it.at, it.details)) })
        if (ParcelSmsScan.canRead(c)) runCatching {
            val k = container(c)
            val since = System.currentTimeMillis() - 30 * 86_400_000L
            ParcelSmsScan.inbox(c, since).forEach { (from, body, at) ->
                val parsed = ParcelParser.parse(body, from, at)
                if (!parsed.relevant) return@forEach
                k.db.parcels().waiting().forEach { e ->
                    val key = ParcelParser.dedupKey(e.familyId, parsed.details)
                    if (key.isNotBlank() && key == e.dedupKey) {
                        val old = details(c, e) ?: return@forEach
                        val merged = old.copy(
                            store = old.store.ifBlank { parsed.details.store }, carrier = old.carrier.ifBlank { parsed.details.carrier },
                            place = old.place.ifBlank { parsed.details.place }, address = old.address.ifBlank { parsed.details.address },
                            recipient = old.recipient.ifBlank { parsed.details.recipient }, deadline = old.deadline.ifBlank { parsed.details.deadline },
                            deadlineAt = old.deadlineAt ?: parsed.details.deadlineAt, original = old.original.ifBlank { parsed.details.original },
                        )
                        if (merged != old) save(c, e, merged)
                    }
                }
            }
        }
        p.edit().putInt("parsed_v", PARSER_VERSION).apply()
    }
    private const val PARSER_VERSION = 24

    /** New parse of a stored message, keeping what the user or the old parse already had when the new one has nothing. */
    fun reparsed(text: String, sender: String, at: Long, old: ParcelDetails): ParcelDetails {
        val n = ParcelParser.parse(text, sender, at).details
        return n.copy(
            store = n.store.ifBlank { old.store }, carrier = n.carrier.ifBlank { old.carrier }, place = n.place.ifBlank { old.place },
            address = n.address.ifBlank { old.address }, code = n.code.ifBlank { old.code }, recipient = n.recipient.ifBlank { old.recipient },
            tracking = n.tracking.ifBlank { old.tracking }, deadline = n.deadline.ifBlank { old.deadline }, link = n.link.ifBlank { old.link },
            original = n.original.ifBlank { text },
        )
    }

    // ---- the pipeline ----
    data class Outcome(val kind: String, val parsed: Parsed, val link: LinkGuard.Result?)   // kind: ignored | added | review | duplicate

    /** Checks a text without storing anything (used by "paste a message" and the tests in the wizard). */
    suspend fun evaluate(c: Context, text: String, sender: String = "", at: Long = System.currentTimeMillis()): Outcome {
        val p = ParcelParser.parse(text, sender, at)
        if (!p.relevant) return Outcome("ignored", p, null)
        val link = p.links.firstOrNull()?.let { LinkGuard.check(it, text, trusted(c), safeBrowsingKey(c)) }
        val sure = p.confident && (link == null || link.verdict == LinkGuard.Verdict.SAFE)
        return Outcome(if (sure) "added" else "review", p, link)
    }

    /** Entry point for SMS, notifications and shared text. */
    suspend fun process(c: Context, text: String, sender: String, source: String, at: Long = System.currentTimeMillis()): String = lock.withLock {
        if (text.isBlank() || text.length > 4000) return "ignored"
        val h = hash("$source|$sender|${text.trim()}")
        val seen = prefs(c).getStringSet("seen", emptySet()) ?: emptySet()
        if (h in seen) return "duplicate"
        prefs(c).edit().putStringSet("seen", (seen + h).toList().takeLast(600).toSet()).apply()
        val out = evaluate(c, text, sender, at)
        when (out.kind) {
            "ignored" -> return "ignored"   // not about a parcel: dropped, nothing stored
            "added" -> {
                val fam = container(c).settings.current().activeFamilyId
                if (fam.isBlank()) return "ignored"
                val ok = add(c, fam, out.parsed.details.copy(link = out.link?.finalUrl ?: ""), source, out.link?.verdict?.name ?: LinkGuard.Verdict.NONE.name, announce = true, at = at)
                return if (ok) "added" else "duplicate"
            }
            else -> {
                val item = ReviewItem(UUID.randomUUID().toString(), at, source, sender.take(60), text.take(700), out.parsed.details,
                    out.link?.verdict?.name ?: LinkGuard.Verdict.NONE.name, out.link?.reasons.orEmpty(), out.link?.host.orEmpty(),
                    out.link?.bySafeBrowsing == true, container(c).settings.current().activeFamilyId)
                saveReview(c, loadReview(c) + item)
                notifyReview(c, item)
                return "review"
            }
        }
    }

    /** Adds (or merges into) the family's parcel list; the details are encrypted with the family key. */
    suspend fun add(c: Context, familyId: String, d: ParcelDetails, source: String, verdict: String, announce: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        val k = container(c)
        val me = k.settings.current().userId
        val key = ParcelParser.dedupKey(familyId, d)
        val existing = if (key.isNotBlank()) k.db.parcels().byDedup(familyId, key) else null
        if (existing != null) {
            // the same parcel from another channel: fill in what was missing
            val old = details(c, existing) ?: ParcelDetails()
            val merged = old.copy(
                store = old.store.ifBlank { d.store }, carrier = old.carrier.ifBlank { d.carrier }, place = old.place.ifBlank { d.place }, address = old.address.ifBlank { d.address },
                code = old.code.ifBlank { d.code }, recipient = old.recipient.ifBlank { d.recipient }, tracking = old.tracking.ifBlank { d.tracking },
                deadline = old.deadline.ifBlank { d.deadline }, link = old.link.ifBlank { if (verdict == "SAFE") d.link else "" },
                deadlineAt = old.deadlineAt ?: d.deadlineAt, original = old.original.ifBlank { d.original },
            )
            if (merged == old) return false
            save(c, existing, merged)
            return false
        }
        val geo = if (d.lat == null && (d.address.isNotBlank() || d.place.isNotBlank())) geocode(c, d) else null
        val full = if (geo != null) d.copy(lat = geo.first, lng = geo.second) else d
        val payload = k.chat.encryptForFamily(familyId, json.encodeToString(full))
            ?: run { k.chat.ensureFamilyChat(familyId, me, listOf(me), c.getString(R.string.chat_family)); k.chat.encryptForFamily(familyId, json.encodeToString(full)) }
            ?: return false
        val e = ParcelEntity(
            id = UUID.randomUUID().toString(), familyId = familyId, carrier = d.carrier, storeName = d.store, payload = payload, dedupKey = key,
            source = source, linkVerdict = verdict, arrivedAt = at, createdBy = me, updatedAt = System.currentTimeMillis(), dirty = true,
        )
        k.db.parcels().upsert(e)
        SyncScheduler.requestSoon(c)
        if (announce) notifyParcel(c, c.getString(R.string.pc_n_new_title), describe(c, full))
        ParcelNearby.refresh(c)
        if (full.deadlineAt != null) ParcelReminders.schedule(c)
        com.rimon.smartfamily.widget.Widgets.refresh(c)
        return true
    }

    suspend fun save(c: Context, e: ParcelEntity, d: ParcelDetails) {
        val k = container(c)
        val payload = k.chat.encryptForFamily(e.familyId, json.encodeToString(d)) ?: return
        k.db.parcels().upsert(e.copy(payload = payload, storeName = d.store, carrier = d.carrier.ifBlank { e.carrier },
            dedupKey = ParcelParser.dedupKey(e.familyId, d).ifBlank { e.dedupKey }, updatedAt = System.currentTimeMillis(), dirty = true))
        SyncScheduler.requestSoon(c)
    }

    suspend fun details(c: Context, e: ParcelEntity): ParcelDetails? =
        container(c).chat.decryptNote(e.payload)?.let { runCatching { json.decodeFromString<ParcelDetails>(it) }.getOrNull() }

    fun describe(c: Context, d: ParcelDetails): String = listOf(
        d.store, d.place.ifBlank { d.address }, d.code.takeIf { it.isNotBlank() }?.let { c.getString(R.string.pc_code_short, it) },
    ).filter { !it.isNullOrBlank() }.joinToString(" · ").ifBlank { c.getString(R.string.pc_title) }

    private fun geocode(c: Context, d: ParcelDetails): Pair<Double, Double>? = runCatching {
        if (!android.location.Geocoder.isPresent()) return null
        val q = listOf(d.place, d.address).filter { it.isNotBlank() }.joinToString(", ")
        @Suppress("DEPRECATION")
        android.location.Geocoder(c, java.util.Locale("he", "IL")).getFromLocationName("$q, ישראל", 1)?.firstOrNull()?.let { it.latitude to it.longitude }
    }.getOrNull()

    private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    // ---- notifications ----
    private fun canNotify(c: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun channel(c: Context) {
        c.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.pc_title), NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openParcels(c: Context, req: Int): PendingIntent = PendingIntent.getActivity(
        c, req, Intent(c, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "parcels").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun notifyParcel(c: Context, title: String, text: String, id: Int = (System.currentTimeMillis() % 100_000).toInt(),
                     actions: List<Pair<String, PendingIntent>> = emptyList()) {
        if (!canNotify(c)) return
        channel(c)
        val b = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(openParcels(c, 7100)).setAutoCancel(true)
        actions.forEach { (label, pi) -> b.addAction(0, label, pi) }
        runCatching { NotificationManagerCompat.from(c).notify(notificationId(id), b.build()) }
    }
    fun notificationId(id: Int) = 7000 + Math.floorMod(id, 900)

    /**
     * 2.5: a message with personal details taken out, so it can be sent as a sample to improve recognition:
     * the recipient's name, long numbers (tracking, codes, phones — replaced by other digits of the same length),
     * e-mail addresses and the private part of links. Shown to the user before anything is sent.
     */
    fun anonymize(text: String, sender: String = ""): String {
        var t = text
        val rnd = java.util.Random(text.hashCode().toLong())
        ParcelParser.parse(text, sender).details.recipient.takeIf { it.isNotBlank() }?.let { r ->
            r.split(' ').filter { it.length >= 2 }.forEach { w -> t = t.replace(w, "X".repeat(w.length.coerceAtMost(5))) }
        }
        t = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+").replace(t, "x@x.x")
        t = ParcelParser.urlRegex.replace(t) { m ->
            val host = LinkGuard.hostOf(m.value)
            if (host.isBlank()) "link" else "https://$host/…"
        }
        t = Regex("\\d{4,}").replace(t) { m -> m.value.map { ('0' + rnd.nextInt(10)) }.joinToString("") }
        return t
    }

    suspend fun sendSample(c: Context, text: String, sender: String): Boolean = runCatching {
        val k = container(c)
        if (!k.api.isSignedIn) return false
        val sample = anonymize(text, sender)
        val parsed = ParcelParser.parse(sample, sender).details.copy(original = "")
        val row = kotlinx.serialization.json.buildJsonObject {
            put("app_version", kotlinx.serialization.json.JsonPrimitive(com.rimon.smartfamily.BuildConfig.VERSION_NAME))
            put("sender", kotlinx.serialization.json.JsonPrimitive(Regex("\\d").replace(sender, "0").take(60)))
            put("sample", kotlinx.serialization.json.JsonPrimitive(sample.take(1500)))
            put("parsed", kotlinx.serialization.json.JsonPrimitive(json.encodeToString(ParcelDetails.serializer(), parsed).take(2000)))
        }
        k.api.insert("parcel_samples", row.toString())
        true
    }.getOrDefault(false)

    /** 2.5: marks a parcel collected from outside the app (widget, "Collected?" notification). */
    suspend fun markCollected(c: Context, id: String) {
        val k = container(c)
        val e = k.db.parcels().get(id) ?: return
        if (e.status == "COLLECTED" || e.deletedAt != null) return
        val now = System.currentTimeMillis()
        k.db.parcels().upsert(e.copy(status = "COLLECTED", collectedBy = k.settings.current().userId, collectedAt = now, updatedAt = now, dirty = true))
        SyncScheduler.requestSoon(c); ParcelNearby.refresh(c); com.rimon.smartfamily.widget.Widgets.refresh(c)
    }
    suspend fun markOnMyWay(c: Context, id: String) {
        val k = container(c)
        val e = k.db.parcels().get(id) ?: return
        if (e.status != "WAITING" || e.deletedAt != null) return
        k.db.parcels().upsert(e.copy(status = "CLAIMED", claimedBy = k.settings.current().userId, updatedAt = System.currentTimeMillis(), dirty = true))
        SyncScheduler.requestSoon(c); com.rimon.smartfamily.widget.Widgets.refresh(c)
    }

    private fun notifyReview(c: Context, item: ReviewItem) {
        val danger = item.verdict == LinkGuard.Verdict.DANGER.name
        notifyParcel(c,
            c.getString(if (danger) R.string.pc_n_danger_title else R.string.pc_n_review_title),
            c.getString(if (danger) R.string.pc_n_danger_body else R.string.pc_n_review_body, describe(c, item.details)))
    }
}
