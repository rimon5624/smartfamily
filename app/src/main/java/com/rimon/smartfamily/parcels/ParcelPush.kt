package com.rimon.smartfamily.parcels

import android.content.Context
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** 2.3: a family member's phone added / claimed / collected a parcel: sync it and tell this phone (details decrypted here). */
object ParcelPush {
    fun onPush(c: Context, data: Map<String, String>) {
        val k = (c.applicationContext as SmartFamilyApp).container
        runBlocking {
            withTimeoutOrNull(18_000) {
                k.sync.syncTables(setOf("parcels", "family_members", "chats", "chat_keys"))
                val p = k.db.parcels().get(data["parcel_id"].orEmpty()) ?: return@withTimeoutOrNull
                val d = ParcelInbox.details(c, p) ?: ParcelDetails()
                val what = ParcelInbox.describe(c, d)
                val actor = (if (p.status == "COLLECTED") p.collectedBy else if (p.status == "CLAIMED") p.claimedBy else p.createdBy)
                    .let { u -> k.db.members().find(p.familyId, u)?.displayName.orEmpty() }
                when (data["event"]) {
                    "new" -> ParcelInbox.notifyParcel(c, c.getString(R.string.pc_n_new_title), what)
                    "claimed" -> ParcelInbox.notifyParcel(c, c.getString(R.string.pc_n_claimed_title, actor), what)
                    "collected" -> ParcelInbox.notifyParcel(c, c.getString(R.string.pc_n_collected_title, actor), what)
                }
                ParcelNearby.refresh(c)
            }
        }
    }
}
