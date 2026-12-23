package com.rimon.smartfamily

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.rimon.smartfamily.model.AppModule
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 2.3: with the phone's 3-button navigation (as on many Samsung phones), every screen can be scrolled so that its
 * last line is fully visible — nothing stays hidden under the navigation buttons or the app's bottom bar.
 */
@RunWith(AndroidJUnit4::class)
class BottomReachTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val notifications: GrantPermissionRule = GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS)
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val target get() = inst.targetContext
    private val c get() = (target.applicationContext as SmartFamilyApp).container
    private val shots by lazy { File(target.getExternalFilesDir(null), "screens").apply { mkdirs() } }

    private fun shell(cmd: String) { inst.uiAutomation.executeShellCommand(cmd).close(); Thread.sleep(1500) }

    @Before fun setUp() = runBlocking<Unit> {
        shell("cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.threebutton")
        c.settings.setOnboardingDone(true); c.settings.setLastSeenVersion(BuildConfig.VERSION_NAME); c.settings.setUpdateChecks(false)
        c.settings.setAppLock(false); c.settings.setSecureScreens(false)
        com.rimon.smartfamily.security.Sensitive.allowCaptureForTests = true
        if (c.db.families().all().none { it.deletedAt == null }) c.settings.setActiveFamily(c.families.createFamily("משפחת בדיקה", AppModule.entries.toSet()).id)
    }
    @After fun back() { shell("cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural") }

    private fun go(route: String) { MainActivity.pendingRoute.value = route; compose.waitForIdle(); Thread.sleep(900) }

    private fun allNodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { out += n; n.children.forEach { walk(it) } }
        compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes(atLeastOneRootRequired = true).forEach { walk(it) }
        return out
    }

    @Test fun everyScreenReachesItsLastLine() = check("b_")

    /** 2.8: the same with a big font and a larger display size (the usual Samsung setup of whoever wants bigger text). */
    @Test fun everyScreenFitsWithLargeText() {
        val phys = Regex("(\\d+)").find(inst.uiAutomation.executeShellCommand("wm density").let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText() })?.value?.toIntOrNull() ?: 420
        shell("settings put system font_scale 1.3"); shell("wm density ${(phys * 1.15).toInt()}")
        try { check("big_") } finally { shell("settings put system font_scale 1.0"); shell("wm density reset") }
    }

    private fun check(prefix: String) {
        val problems = mutableListOf<String>()
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            var navInset = 0; var winH = 0; var top = 0; var ime = -1
            // the emulator may still be switching its navigation bar
            val until = System.currentTimeMillis() + 15_000
            do {
                Thread.sleep(500)
                sc.onActivity { a ->
                    val ins = ViewCompat.getRootWindowInsets(a.window.decorView)
                    navInset = ins?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
                    winH = a.window.decorView.height
                    ime = ins?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: -1
                    top = ins?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
                }
            } while ((navInset == 0 || top == 0) && System.currentTimeMillis() < until)
            assertTrue("3-button navigation should be on (bottom inset $navInset)", navInset > 0)
            val routes = listOf("today", "hub_home", "hub_food", "hub_money", "hub_tasks", "hub_calendar", "family",
                "settings", "families", "ai", "notify_check", "transcription", "smarthome", "cloud", "backup", "prices", "parcels", "appliance/dryer-test",
                "budget", "finance/analysis", "finance/planned", "finance/mortgage", "finance/income", "finance/cards", "money/0", "health", "parcels_setup")
            for (r in routes) {
                go(r)
                // scroll every scrollable area to its end
                // only vertical scrollers: a swipe on the (horizontal) section tabs would tap a tab
                val vertical = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
                repeat(12) { compose.onAllNodes(vertical).fetchSemanticsNodes().indices.forEach { i ->
                    runCatching { compose.onAllNodes(vertical)[i].performTouchInput { swipeUp() } } } }
                compose.waitForIdle(); Thread.sleep(500)
                val nodes = allNodes()
                val barTop = nodes.filter { (it.config.getOrNull(SemanticsProperties.TestTag) ?: "").startsWith("nav_") }.minOfOrNull { it.boundsInWindow.top }
                val limit = minOf(barTop ?: Float.MAX_VALUE, (winH - navInset).toFloat())
                val cut = nodes.filter { n ->
                    val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
                    val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: ""
                    text.isNotBlank() && !tag.startsWith("nav_") && n.boundsInWindow.height > 0 &&
                        n.boundsInWindow.top < limit - 2 && n.boundsInWindow.bottom > limit + 2 && n.boundsInWindow.top < winH
                }.map { it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text }.orEmpty().take(30) }
                // 2.8: no empty strip above the bar: the "add" button sits right over it (16dp)
                val fab = nodes.firstOrNull { (it.config.getOrNull(SemanticsProperties.TestTag) ?: "") in setOf("budget_fab", "fin_fab") }
                if (fab != null && barTop != null) {
                    val gap = (barTop - fab.boundsInWindow.bottom) / inst.targetContext.resources.displayMetrics.density
                    // the bar's items start a little below the bar's own top
                    if (gap > 34) problems += "$r: an empty strip of ${gap.toInt()}dp above the bar [win $winH nav $navInset ime $ime bar $barTop fab ${fab.boundsInWindow} area ${nodes.firstOrNull { (it.config.getOrNull(SemanticsProperties.TestTag) ?: "").startsWith("fin_") }?.boundsInWindow}]"
                }
                // 2.8: and nothing is drawn under the clock
                val under = nodes.filter { n -> !n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.isNullOrBlank() && n.boundsInWindow.height > 0 && n.boundsInWindow.bottom > 2 && n.boundsInWindow.top < top - 2 }
                    .map { "under the clock: " + it.config.getOrNull(SemanticsProperties.Text)?.joinToString { t -> t.text }.orEmpty().take(30) }
                if (under.isNotEmpty()) problems += "$r: ${under.distinct().take(3)}"
                val bmp = inst.uiAutomation.takeScreenshot()
                File(shots, "$prefix${r.replace('/', '_')}.png").outputStream().use { bmp?.compress(Bitmap.CompressFormat.PNG, 80, it) }
                if (cut.isNotEmpty()) problems += "$r: ${cut.distinct().take(3)}"
            }
        }
        assertTrue("Text hidden under the navigation area after scrolling to the end:\n" + problems.joinToString("\n"), problems.isEmpty())
    }
}
