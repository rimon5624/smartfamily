package com.rimon.smartfamily.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.data.db.ParcelEntity
import com.rimon.smartfamily.parcels.LinkGuard
import com.rimon.smartfamily.parcels.ParcelDetails
import com.rimon.smartfamily.parcels.ParcelInbox
import com.rimon.smartfamily.parcels.ParcelNearby
import com.rimon.smartfamily.parcels.ParcelSmsScan
import com.rimon.smartfamily.parcels.ReviewItem
import com.rimon.smartfamily.sync.SyncScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A parcel with its decrypted details, ready to show. */
data class ShownParcel(val e: ParcelEntity, val d: ParcelDetails?)

class ParcelsViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SmartFamilyApp).container
    private val ctx get() = getApplication<Application>()

    val review = ParcelInbox.review
    init {
        ParcelInbox.loadReview(app)
        viewModelScope.launch { runCatching { ParcelInbox.reparseOnce(ctx) } }   // 2.4: read again with the new parser, once
    }

    fun parcels(familyId: String): Flow<List<ShownParcel>> = c.db.parcels().observeSorted(familyId).map { l -> l.map { ShownParcel(it, ParcelInbox.details(ctx, it)) } }
    fun members(familyId: String) = c.db.members().observeForFamily(familyId)
    fun waitingCount(familyId: String) = c.db.parcels().waitingCount(familyId)

    private suspend fun me() = c.settings.current().userId
    private suspend fun put(e: ParcelEntity) { c.db.parcels().upsert(e.copy(updatedAt = System.currentTimeMillis(), dirty = true)); SyncScheduler.requestSoon(ctx); ParcelNearby.refresh(ctx); com.rimon.smartfamily.widget.Widgets.refresh(ctx) }

    fun claim(e: ParcelEntity) = viewModelScope.launch { put(e.copy(status = "CLAIMED", claimedBy = me())) }
    fun unclaim(e: ParcelEntity) = viewModelScope.launch { put(e.copy(status = "WAITING", claimedBy = "")) }
    /** 2.5: sends an anonymised sample (the user saw exactly what is sent); reports back in a short message. */
    val sampleResult = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)
    fun sendSample(text: String, sender: String) = viewModelScope.launch { sampleResult.value = ParcelInbox.sendSample(ctx, text, sender) }

    fun collected(e: ParcelEntity, by: String? = null) = viewModelScope.launch {
        put(e.copy(status = "COLLECTED", collectedBy = by ?: me(), collectedAt = System.currentTimeMillis()))
        com.rimon.smartfamily.ui.Undo.offer(com.rimon.smartfamily.R.string.undo_collected) { put(e) }
    }
    fun reopen(e: ParcelEntity) = viewModelScope.launch { put(e.copy(status = "WAITING", collectedBy = "", collectedAt = null, claimedBy = "")) }
    fun delete(e: ParcelEntity) = viewModelScope.launch { put(e.copy(deletedAt = System.currentTimeMillis())); com.rimon.smartfamily.ui.Undo.offer(com.rimon.smartfamily.R.string.undo_deleted) { put(e.copy(deletedAt = null)) } }

    fun saveManual(familyId: String, existing: ParcelEntity?, d: ParcelDetails) = viewModelScope.launch {
        val link = d.link.trim()
        val verdict = if (link.isBlank()) "NONE" else LinkGuard.check(link, "", ParcelInbox.trusted(ctx), ParcelInbox.safeBrowsingKey(ctx)).verdict.name
        val clean = d.copy(link = if (verdict == "DANGER") "" else link)
        if (existing != null) ParcelInbox.save(ctx, existing.copy(linkVerdict = verdict), clean)
        else ParcelInbox.add(ctx, familyId, clean, "MANUAL", verdict, announce = false)
    }

    fun approve(item: ReviewItem) = viewModelScope.launch { ParcelInbox.approve(ctx, item) }
    fun dismiss(item: ReviewItem) {
        ParcelInbox.dismiss(ctx, item.id)
        com.rimon.smartfamily.ui.Undo.offer(com.rimon.smartfamily.R.string.undo_rejected) { ParcelInbox.restore(ctx, item.id) }
    }
    val rejected = ParcelInbox.rejected
    fun loadRejected() = ParcelInbox.loadRejected(ctx)
    fun restore(item: ReviewItem) = ParcelInbox.restore(ctx, item.id)
    fun forget(item: ReviewItem) = ParcelInbox.forgetRejected(ctx, item.id)
    fun clearRejected() = ParcelInbox.clearRejected(ctx)
    fun trust(host: String) = ParcelInbox.trust(ctx, host)

    /** "Paste a message": checks it like an incoming one and shows the result before anything is saved. */
    private val _pasteResult = MutableStateFlow<ParcelInbox.Outcome?>(null)
    val pasteResult = _pasteResult.asStateFlow()
    fun evaluate(text: String) = viewModelScope.launch { _pasteResult.value = ParcelInbox.evaluate(ctx, text) }
    fun clearPaste() { _pasteResult.value = null }

    /** Opening a link: always checked again first (Safe Browsing data must be fresh). */
    private val _gate = MutableStateFlow<Pair<String, LinkGuard.Result?>?>(null)
    val gate = _gate.asStateFlow()
    fun openGate(url: String, text: String = "") = viewModelScope.launch {
        _gate.value = url to null
        _gate.value = url to LinkGuard.check(url, text, ParcelInbox.trusted(ctx), ParcelInbox.safeBrowsingKey(ctx))
    }
    fun closeGate() { _gate.value = null }

    private val _scan = MutableStateFlow<Pair<Int, Int>?>(null)
    val scan = _scan.asStateFlow()
    fun scanSms() = viewModelScope.launch { _scan.value = -1 to -1; _scan.value = ParcelSmsScan.scan(ctx) }

    private val _sbTest = MutableStateFlow<String?>(null)
    val sbTest = _sbTest.asStateFlow()
    fun testSafeBrowsing(key: String) = viewModelScope.launch {
        _sbTest.value = "…"
        // Google's official test page is on the phishing list; a working key must report it.
        _sbTest.value = when (LinkGuard.safeBrowsing("http://testsafebrowsing.appspot.com/s/phishing.html", key.trim())) {
            true -> "ok"; false -> "nomatch"; null -> "error:" + (LinkGuard.lastError ?: "")
        }
    }
}
