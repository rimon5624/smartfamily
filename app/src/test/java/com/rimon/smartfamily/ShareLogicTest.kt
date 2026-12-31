package com.rimon.smartfamily

import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.share.ShareInbox
import com.rimon.smartfamily.share.Shared
import com.rimon.smartfamily.share.SharedFile
import com.rimon.smartfamily.ui.screens.ShareTo
import com.rimon.smartfamily.ui.screens.shareTargets
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** 3.2.2: what can go where. */
class ShareLogicTest {
    private val all = AppModule.entries.toSet()
    private fun f(name: String, mime: String, bad: Int? = null) = SharedFile(name, name, mime, 10, if (bad == null) File(name) else null, bad)
    private fun s(vararg f: SharedFile, text: String = "") = Shared("1", text, f.toList(), false)

    @Test fun eachKindGetsOnlyWhatFits() {
        fun t(x: Shared) = shareTargets(x, all, isChild = false, kidView = false)
        val img = f("a.jpg", "image/jpeg"); val pdf = f("a.pdf", "application/pdf")
        assertEquals(listOf(ShareTo.CHAT, ShareTo.DOCS, ShareTo.RECEIPT), t(s(img)))
        assertEquals(listOf(ShareTo.CHAT, ShareTo.DOCS, ShareTo.APPLIANCE), t(s(pdf)))
        assertEquals(listOf(ShareTo.CHAT, ShareTo.DOCS), t(s(pdf, img)))
        assertEquals(listOf(ShareTo.CHAT, ShareTo.CALENDAR), t(s(f("x.ics", "application/octet-stream"))))
        assertEquals(listOf(ShareTo.CHAT), t(s(f("a.zip", "application/zip"))))
        assertEquals(listOf(ShareTo.CHAT, ShareTo.SHOPPING, ShareTo.PARCELS), t(s(text = "milk")))
        assertEquals(listOf(ShareTo.CHAT, ShareTo.PARCELS), t(s(text = "https://example.com/a")))
        assertEquals("a bad file does not hide the good one", listOf(ShareTo.CHAT, ShareTo.DOCS, ShareTo.RECEIPT), t(s(img, f("b", "video/mp4", 1))))
        assertEquals(emptyList<ShareTo>(), t(s(f("b", "video/mp4", 1), text = "words")))
    }

    @Test fun aChildSeesOnlyWhatIsOpen() {
        val img = f("a.jpg", "image/jpeg"); val pdf = f("a.pdf", "application/pdf")
        assertEquals(listOf(ShareTo.CHAT), shareTargets(s(img), all, true, true))
        assertEquals(emptyList<ShareTo>(), shareTargets(s(pdf), all, true, true))
        assertEquals("the regular screens attach files", listOf(ShareTo.CHAT), shareTargets(s(pdf), all, true, false))
        assertEquals(listOf(ShareTo.SHOPPING), shareTargets(s(text = "milk"), setOf(AppModule.SHOPPING), true, true))
    }

    @Test fun namesCannotLeaveTheFolder() {
        assertEquals("passwd", ShareInbox.cleanName("../../etc/passwd")); assertEquals("file", ShareInbox.cleanName(" / ")); assertEquals("קבלה 1.pdf", ShareInbox.cleanName("קבלה 1.pdf"))
    }
}
