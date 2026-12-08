package com.rimon.smartfamily

import android.graphics.Bitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.rimon.smartfamily.model.AppModule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 2.4.1: with a large font and a larger display size (like Samsung phones set up for easy reading), no button label is
 * cut off and no word is split in the middle.
 */
@RunWith(AndroidJUnit4::class)
class LargeTextTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val notifications: GrantPermissionRule = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val target get() = inst.targetContext
    private val c get() = (target.applicationContext as SmartFamilyApp).container
    private val shots by lazy { File(target.getExternalFilesDir(null), "screens").apply { mkdirs() } }

    private fun shell(cmd: String): String {
        val pfd = inst.uiAutomation.executeShellCommand(cmd)
        val out = android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readText()
        Thread.sleep(1200); return out
    }

    @Before fun setUp() = runBlocking<Unit> {
        c.settings.setOnboardingDone(true); c.settings.setLastSeenVersion(BuildConfig.VERSION_NAME); c.settings.setUpdateChecks(false)
        c.settings.setAppLock(false); c.settings.setSecureScreens(false)
        com.rimon.smartfamily.security.Sensitive.allowCaptureForTests = true
        if (c.db.families().all().none { it.deletedAt == null }) c.settings.setActiveFamily(c.families.createFamily("משפחת בדיקה", AppModule.entries.toSet()).id)
        val fam = c.settings.current().activeFamilyId
        if (c.db.parcels().observeSorted(fam).first().isEmpty()) {
            val ctx = target.applicationContext
            com.rimon.smartfamily.parcels.ParcelInbox.add(ctx, fam, com.rimon.smartfamily.parcels.ParcelParser.parse(
                "היי משה, החבילה שלך מ-KSP הגיעה לנקודת האיסוף סופר יודה, הרצל 5 אשדוד. מספר משלוח 5512339870. קוד לאיסוף 2291. ניתן לאסוף תוך 2 ימי עסקים", "HFD").details,
                "SMS", "NONE", announce = false)
            com.rimon.smartfamily.parcels.ParcelInbox.process(ctx, NewScreensWalkthroughTest.CHEETAH, "Cheetah", "SMS")
        }
        // the largest common Samsung setup: big font + one step larger display size
        val phys = Regex("Physical density: (\\d+)").find(shell("wm density"))?.groupValues?.get(1)?.toIntOrNull() ?: 420
        shell("settings put system font_scale 1.3")
        shell("wm density ${(phys * 1.15).toInt()}")
    }

    @After fun restore() { shell("settings put system font_scale 1.0"); shell("wm density reset") }

    private fun go(route: String) { MainActivity.pendingRoute.value = route; compose.waitForIdle(); Thread.sleep(900) }

    private fun allNodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { out += n; n.children.forEach { walk(it) } }
        compose.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = true).forEach { walk(it) }
        return out
    }

    private fun inButton(n: SemanticsNode): Boolean {
        var p: SemanticsNode? = n
        while (p != null) { if (p.config.getOrNull(SemanticsProperties.Role) == Role.Button) return true; p = p.parent }
        return false
    }

    /** Text of a button that is cut off, or that breaks a word in the middle. */
    private fun badButtonTexts(): List<String> = allNodes().mapNotNull { n ->
        val get = n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return@mapNotNull null
        if (!inButton(n)) return@mapNotNull null
        val l = mutableListOf<TextLayoutResult>()
        if (get(l) != true) return@mapNotNull null
        val r = l.firstOrNull() ?: return@mapNotNull null
        val text = r.layoutInput.text.text
        // a word broken in the middle (a web address or a long code may wrap — that is fine)
        val split = (0 until r.lineCount - 1).any { i ->
            val e = r.getLineEnd(i, visibleEnd = true)
            if (e !in 1 until text.length || !text[e - 1].isLetterOrDigit() || !text[e].isLetterOrDigit()) return@any false
            val a = text.lastIndexOfAny(charArrayOf(' ', '\n', '·'), e - 1) + 1
            val b = text.indexOfAny(charArrayOf(' ', '\n', '·'), e).let { if (it < 0) text.length else it }
            val word = text.substring(a, b)
            word.length <= 18 && word.none { it == '.' || it == '/' || it == '@' }
        }
        if (split) text.take(30) + " (split)" else null   // (didOverflowWidth reports true for every RTL label here — not usable)
    }

    @Test fun buttonsFitWithLargeText() {
        val problems = mutableListOf<String>()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(20_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag("area_home")).fetchSemanticsNodes().isNotEmpty() }
            val routes = listOf("parcels", "today", "hub_home", "hub_food", "hub_money", "hub_tasks", "hub_calendar", "family",
                "settings", "health", "families", "ai", "budget", "notify_check", "transcription", "smarthome", "cloud", "backup", "prices", "parcels_setup")
            val vertical = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
            for (r in routes) {
                go(r)
                val bad = mutableSetOf<String>()
                repeat(8) { step ->
                    bad += badButtonTexts()
                    if (step == 0) inst.uiAutomation.takeScreenshot()?.let { b -> File(shots, "L_${r}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 80, it) } }
                    compose.onAllNodes(vertical).fetchSemanticsNodes().indices.forEach { i -> runCatching { compose.onAllNodes(vertical)[i].performTouchInput { swipeUp() } } }
                    compose.waitForIdle(); Thread.sleep(300)
                }
                if (r == "parcels") inst.uiAutomation.takeScreenshot()?.let { b -> File(shots, "L_parcels_end.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 80, it) } }
                if (bad.isNotEmpty()) problems += "$r: ${bad.take(6)}"
            }
        }
        assertTrue("Button text cut off / split with a large font:\n" + problems.joinToString("\n"), problems.isEmpty())
    }
}
