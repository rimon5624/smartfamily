package com.rimon.smartfamily

import com.rimon.smartfamily.parcels.LinkGuard
import com.rimon.smartfamily.parcels.ParcelParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** 2.3: parcel messages are recognised, details pulled out, unrelated messages dropped, scam links caught. */
class ParcelLogicTest {
    @Test fun israelPostPickupNotice() {
        val p = ParcelParser.parse("שלום דנה, דבר דואר RR123456789IL ממתין לך לאיסוף בסניף הדואר הרצל 12 קריית מלאכי עד 20/12. קוד איסוף: 4821")
        assertTrue(p.relevant); assertTrue(p.confident)
        assertEquals("RR123456789IL", p.details.tracking)
        assertEquals("4821", p.details.code)
        assertEquals("דנה", p.details.recipient)
        assertEquals("israel_post", p.details.carrier)
        assertEquals("20/12", p.details.deadline)
    }

    @Test fun lockerNoticeEnglish() {
        val p = ParcelParser.parse("Your AliExpress parcel is ready for pickup in the locker at Super-Pharm Ashdod. Pickup code: 739104")
        assertTrue(p.relevant); assertEquals("739104", p.details.code); assertEquals("AliExpress", p.details.store)
    }

    @Test fun unrelatedMessagesAreDropped() {
        listOf("נתראה מחר בשמונה?", "Your verification code is 123456", "קוד האימות שלך הוא 5521", "ההזמנה שלך יצאה לדרך ותגיע תוך 3 ימים",
            "Your order has shipped and is on its way").forEach { assertFalse(it, ParcelParser.parse(it).relevant) }
    }

    @Test fun sameParcelSameKey() {
        val a = ParcelParser.parse("דבר דואר RR123456789IL ממתין לאיסוף בסניף").details
        val b = ParcelParser.parse("Your item RR123456789IL is awaiting pickup").details
        assertEquals(ParcelParser.dedupKey("f", a), ParcelParser.dedupKey("f", b))
    }

    @Test fun officialSitesAreSafe() {
        assertEquals(LinkGuard.Verdict.SAFE, LinkGuard.quick("https://israelpost.co.il/itemtrace?itemcode=RR1", "").verdict)
        assertEquals(LinkGuard.Verdict.SAFE, LinkGuard.quick("https://www.ups.com/track?tracknum=1Z", "").verdict)
    }

    @Test fun lookalikesAndPaymentBaitAreDangerous() {
        assertEquals(LinkGuard.Verdict.DANGER, LinkGuard.quick("https://israelpost-delivery.xyz/pay", "").verdict)
        assertEquals(LinkGuard.Verdict.DANGER, LinkGuard.quick("https://il-post.top/x", "").verdict)
        assertEquals(LinkGuard.Verdict.DANGER, LinkGuard.quick("https://parcel-help.com/a", "יש לשלם דמי משלוח 3.90 ₪ לשחרור החבילה").verdict)
        assertEquals(LinkGuard.Verdict.DANGER, LinkGuard.quick("http://185.22.11.4/track", "").verdict)
    }

    @Test fun unknownSiteAsks() {
        assertEquals(LinkGuard.Verdict.UNKNOWN, LinkGuard.quick("https://example-shop.co.il/orders/1", "החבילה מחכה לאיסוף").verdict)
    }

    @Test fun trustedSiteIsSafe() {
        assertEquals(LinkGuard.Verdict.SAFE, LinkGuard.quick("https://shop.example.co.il/o", "", setOf("example.co.il")).verdict)
    }

    @Test fun safeBrowsingExpressions() {
        val e = LinkGuard.expressions("https://a.b.c.example.com/1/2.html?x=1")
        assertTrue("a.b.c.example.com/1/2.html?x=1" in e)
        assertTrue("example.com/" in e)
        assertTrue("b.c.example.com/1/" in e)
    }

    // ---- 2.4 ----
    private val il = ZoneId.of("Asia/Jerusalem")
    private val sunday = LocalDate.of(2026, 12, 6).atTime(10, 0).atZone(il).toInstant().toEpochMilli()
    private fun p(t: String, sender: String = "") = ParcelParser.parse(t, sender, sunday, il)

    /** A real message (Cheetah, Dec 2026), as received. */
    @Test fun cheetahRealMessage() {
        val r = p("שלום בתיה רימון, איזה כיף :), משלוח 104722584 מהודולה עיצוב אופנה ב ממתין ב החמניה,שד' רוטשילד 6 קרית מלאכי. לשעות פתיחה ,פרטים ואישור איסוף לחץ כאן https://u.cheetahint.com/9yz509j מומלץ לאסוף תוך 3 ימי עסקים. תודה - צ'יטה . *אין להשיב להודעה זו*")
        assertTrue(r.relevant); assertTrue(r.confident)
        val d = r.details
        assertEquals("104722584", d.tracking)
        assertEquals("cheetah", d.carrier)
        assertEquals("הודולה עיצוב אופנה", d.store)
        assertEquals("החמניה", d.place)
        assertEquals("שד' רוטשילד 6 קרית מלאכי", d.address)
        assertEquals("בתיה רימון", d.recipient)
        assertEquals("09/12", d.deadline)                     // Sun + 3 business days = Wed
        assertTrue(d.original.startsWith("שלום בתיה רימון"))
        // the link's site is not confirmed as Cheetah's → ask, never "official"
        assertEquals(LinkGuard.Verdict.UNKNOWN, LinkGuard.quick(d.link, "").verdict)
    }

    // The examples below were written by me in the usual structure of each company's messages (not received messages).
    @Test fun hfdStyle() {
        val d = p("היי משה, החבילה שלך מ-KSP הגיעה לנקודת האיסוף סופר יודה, הרצל 5 אשדוד. מספר משלוח 5512339870. קוד לאיסוף 2291. ניתן לאסוף עד 14.12", "HFD").details
        assertEquals("hfd", d.carrier); assertEquals("KSP", d.store); assertEquals("סופר יודה", d.place); assertEquals("הרצל 5 אשדוד", d.address)
        assertEquals("5512339870", d.tracking); assertEquals("2291", d.code); assertEquals("14/12", d.deadline)
    }

    @Test fun boxitLockerStyle() {
        val r = p("בוקסיט: חבילה מספר 88123456 ממתינה לך בלוקר בתחנת פז אשקלון. קוד פתיחה 554433. יש לאסוף תוך 5 ימים", "BOXIT")
        assertTrue(r.confident)
        assertEquals("boxit", r.details.carrier); assertEquals("88123456", r.details.tracking); assertEquals("554433", r.details.code)
        assertEquals("לוקר בתחנת פז אשקלון", r.details.place); assertEquals("11/12", r.details.deadline)
    }

    @Test fun postBranchPlaceAndAddressSplit() {
        val d = p("שלום דנה, דבר דואר RR123456789IL ממתין לך לאיסוף בסניף הדואר הרצל 12 קריית מלאכי עד 20/12. קוד איסוף: 4821").details
        assertEquals("סניף הדואר", d.place); assertEquals("הרצל 12 קריית מלאכי", d.address)
    }

    @Test fun carrierByNameSpellingsAndSender() {
        assertEquals("cheetah", ParcelParser.carrierOf("תודה - צ׳יטה"))
        assertEquals("cheetah", ParcelParser.carrierOf("תודה - צ’יטה"))
        assertEquals("zigzag", ParcelParser.carrierOf("החבילה ממתינה", "ZigZag"))
        assertEquals("doar_shlichim", ParcelParser.carrierOf("דואר שליחים: החבילה ממתינה"))
        assertEquals("", ParcelParser.carrierOf("the group meets on Sunday"))   // "ups" inside a word is not UPS
    }

    @Test fun phoneNumberIsNotTracking() {
        assertEquals("", p("לאיסוף החבילה התקשרו למספר 0501234567").details.tracking)
    }

    @Test fun businessDaysSkipFridayAndSaturday() {
        assertEquals(LocalDate.of(2026, 12, 14), ParcelParser.addBusinessDays(LocalDate.of(2026, 12, 10), 2))   // Thu + 2 → Mon
    }

    @Test fun verifiedCarrierSitesAreSafe() {
        assertEquals(LinkGuard.Verdict.SAFE, LinkGuard.quick("https://www.chitadelivery.co.il/branches/", "").verdict)
        assertEquals(LinkGuard.Verdict.SAFE, LinkGuard.quick("https://www.hfd.co.il/", "").verdict)
        assertEquals(LinkGuard.Verdict.DANGER, LinkGuard.quick("https://hfd-delivery.xyz/pay", "יש לשלם 2.90 ₪").verdict)
    }

    @Test fun nothingIsReadOutOfALink() {
        assertEquals("", p("החבילה ממתינה לאיסוף https://x.example.co.il/track/123456789").details.tracking)
    }
}
