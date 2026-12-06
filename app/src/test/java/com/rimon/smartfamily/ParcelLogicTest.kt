package com.rimon.smartfamily

import com.rimon.smartfamily.parcels.LinkGuard
import com.rimon.smartfamily.parcels.ParcelParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
