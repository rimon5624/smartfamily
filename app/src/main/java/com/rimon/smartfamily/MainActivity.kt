package com.rimon.smartfamily

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.lifecycle.lifecycleScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.model.Role
import com.rimon.smartfamily.ui.AppViewModel
import com.rimon.smartfamily.ui.HomeLifeViewModel
import com.rimon.smartfamily.ui.ApplianceViewModel
import com.rimon.smartfamily.ui.KitchenViewModel
import com.rimon.smartfamily.ui.screens.ApplianceDetailScreen
import com.rimon.smartfamily.ui.screens.AppliancesScreen
import com.rimon.smartfamily.ui.screens.SmartHomeScreen
import com.rimon.smartfamily.ui.screens.CookingScreen
import com.rimon.smartfamily.ui.screens.KitchenScreen
import com.rimon.smartfamily.ui.screens.RecipeDetailScreen
import com.rimon.smartfamily.ui.screens.RecipeEditScreen
import com.rimon.smartfamily.ui.ShoppingViewModel
import com.rimon.smartfamily.ui.screens.CalendarScreen
import com.rimon.smartfamily.ui.screens.ChoresScreen
import com.rimon.smartfamily.ui.screens.AiSettingsScreen
import com.rimon.smartfamily.ui.screens.InventoryScreen
import com.rimon.smartfamily.ui.screens.ShoppingListScreen
import com.rimon.smartfamily.ui.screens.ShoppingListsScreen
import com.rimon.smartfamily.ui.screens.Viewer
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import com.rimon.smartfamily.ui.UiMessage
import com.rimon.smartfamily.ui.screens.BackupScreen
import com.rimon.smartfamily.ui.screens.CloudScreen
import com.rimon.smartfamily.ui.screens.FamiliesScreen
import com.rimon.smartfamily.ui.screens.FamilyDetailScreen
import com.rimon.smartfamily.ui.screens.HomeScreen
import com.rimon.smartfamily.ui.screens.ModulesScreen
import com.rimon.smartfamily.ui.screens.OnboardingScreen
import com.rimon.smartfamily.ui.screens.SettingsScreen
import com.rimon.smartfamily.ui.theme.SmartFamilyTheme

class MainActivity : AppCompatActivity() {
    private val vm: AppViewModel by viewModels()
    private val locked = androidx.compose.runtime.mutableStateOf(false)

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            val s = vm.settings.first { it != null }!!
            locked.value = com.rimon.smartfamily.security.AppLock.needsUnlock(s.appLock, s.lockMinutes) &&
                com.rimon.smartfamily.security.AppLock.canAuthenticate(this@MainActivity)
            if (locked.value) unlock()
        }
    }

    override fun onStop() {
        super.onStop()
        com.rimon.smartfamily.security.AppLock.onBackground()
    }

    private fun unlock() = com.rimon.smartfamily.security.AppLock.prompt(this, getString(R.string.lock_title)) { ok -> if (ok) locked.value = false }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_FOCUS)?.takeIf { it.isNotBlank() }?.let { focus.value = it }
        intent.getStringExtra(EXTRA_ROUTE)?.let { pendingRoute.value = it }
    }

    companion object {
        const val EXTRA_ROUTE = "route"
        /** 2.8: the item a reminder is about ("day:2026-12-22", "chore:id", "bill:id"); its screen opens it and clears this. */
        const val EXTRA_FOCUS = "focus"
        val focus = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        /** A route asked for by a shortcut, widget, tile or notification; MainNav consumes it. */
        val pendingRoute = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            intent?.getStringExtra(EXTRA_FOCUS)?.takeIf { it.isNotBlank() }?.let { focus.value = it }
            intent?.getStringExtra(EXTRA_ROUTE)?.let { pendingRoute.value = it }
        }
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val s = settings
            SmartFamilyTheme(
                themeMode = s?.themeMode ?: com.rimon.smartfamily.data.prefs.ThemeMode.SYSTEM,
                dynamicColor = s?.dynamicColor == true,
            ) {
                // 2.8: the clock and the navigation buttons follow the app's own theme. They followed the phone's, so with a light
                // app on a dark phone (or the opposite) they were drawn in the background's colour and could not be seen.
                val background = MaterialTheme.colorScheme.background
                val lightBars = (0.299f * background.red + 0.587f * background.green + 0.114f * background.blue) > 0.5f
                LaunchedEffect(lightBars) {
                    val clear = android.graphics.Color.TRANSPARENT
                    val style = if (lightBars) androidx.activity.SystemBarStyle.light(clear, clear) else androidx.activity.SystemBarStyle.dark(clear)
                    enableEdgeToEdge(style, style)
                    if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    var crash by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(CrashLog.take(this@MainActivity)) }
                    crash?.let { report ->
                        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                        com.rimon.smartfamily.ui.components.AlertDialog(
                            onDismissRequest = { crash = null },
                            title = { Text(androidx.compose.ui.res.stringResource(R.string.crash_title)) },
                            text = {
                                androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                                    Text(androidx.compose.ui.res.stringResource(R.string.crash_body))
                                    Text(report.take(1500), style = MaterialTheme.typography.labelSmall)
                                }
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(report)); crash = null }) {
                                    Text(androidx.compose.ui.res.stringResource(R.string.crash_copy))
                                }
                            },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = { crash = null }) { Text(androidx.compose.ui.res.stringResource(R.string.cancel)) } },
                        )
                    }
                    // Screenshots and the recent-apps preview are blocked when the user asks for it.
                    val sensitiveOpen = com.rimon.smartfamily.security.Sensitive.open.intValue
                    LaunchedEffect(s?.secureScreens, s?.secureSensitive, sensitiveOpen) {
                        val auto = sensitiveOpen > 0 && s?.secureSensitive != false && !com.rimon.smartfamily.security.Sensitive.allowCaptureForTests
                        if (s?.secureScreens == true || auto) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                    }
                    when {
                        s == null -> Box(Modifier.fillMaxSize()) // settings are loading (a few ms)
                        locked.value -> com.rimon.smartfamily.ui.screens.LockScreen(onUnlock = { unlock() })
                        !s.onboardingDone -> OnboardingScreen(vm)
                        else -> {
                            MainNav(vm)
                            com.rimon.smartfamily.ui.screens.WhatsNewAndUpdates(vm, s, news = !s.childDevice)
                        }
                    }
                }
            }
        }
    }
}

private enum class Tab(val route: String, val label: Int, val on: ImageVector, val off: ImageVector) {
    HOME("today", R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home),
    FAMILIES("families", R.string.nav_families, Icons.Filled.Groups, Icons.Outlined.Groups),
    SETTINGS("settings", R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings),
}

@Composable
private fun MainNav(vm: AppViewModel) {
    val shopVm: ShoppingViewModel = viewModel()
    val lifeVm: HomeLifeViewModel = viewModel()
    val kitchenVm: KitchenViewModel = viewModel()
    val applianceVm: ApplianceViewModel = viewModel()
    val chatVm: com.rimon.smartfamily.ui.ChatViewModel = viewModel()
    val extrasVm: com.rimon.smartfamily.ui.ExtrasViewModel = viewModel()
    val priceVm: com.rimon.smartfamily.ui.PriceViewModel = viewModel()
    val shareVm: com.rimon.smartfamily.ui.screens.ShareViewModel = viewModel()
    val assistantVm: com.rimon.smartfamily.ui.screens.AssistantViewModel = viewModel()
    val recordsVm: com.rimon.smartfamily.ui.RecordsViewModel = viewModel()
    val financeVm: com.rimon.smartfamily.ui.FinanceViewModel = viewModel()
    val parcelsVm: com.rimon.smartfamily.ui.ParcelsViewModel = viewModel()
    var quickAdd by remember { mutableStateOf(false) }
    val nav = rememberNavController()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val family by vm.activeFamily.collectAsStateWithLifecycle()
    val uid = settings?.userId.orEmpty()
    val famId = family?.id.orEmpty()
    val me by remember(famId, uid) { vm.myMembership(famId, uid) }.collectAsState(initial = null)
    val modules by remember(famId, uid) { vm.modules(famId, uid) }.collectAsState(initial = emptyList())
    val role = me?.let { Role.parse(it.role) }
    // 0.9: a family that only shares with us: editable only where it allowed editing.
    val sharedIn by remember(famId, uid) { vm.sharedToMe(famId, uid) }.collectAsState(initial = emptyList())
    val sharedView = me == null && sharedIn.isNotEmpty()
    val viewer = Viewer(
        familyId = famId,
        userId = uid,
        isChild = role == Role.CHILD || role == Role.GUEST || (sharedView && sharedIn.none { it.canWrite }),
        canManage = role?.canManage == true,
        inventoryOn = modules.any { it.module == AppModule.INVENTORY && it.effective },
    )
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val currentHub = route?.takeIf { it.startsWith("hub_") }?.removePrefix("hub_")

    // ---- 2.1 navigation: areas in a bottom bar the user orders; the rest under "More" ----
    val on = modules.filter { it.effective }.map { it.module }.toSet()
    // 3.2 a child: what is open, in which order and which look — all chosen by the parents (null = not a child, or still loading)
    val kidRow by remember(me?.id) { me?.id?.let { id -> vm.kid(id).map { listOf(it) } } ?: kotlinx.coroutines.flow.flowOf(emptyList()) }.collectAsState(initial = emptyList())
    val isKid = role == Role.CHILD
    val kidReady = isKid && kidRow.isNotEmpty() && modules.isNotEmpty()
    val access = if (kidReady) com.rimon.smartfamily.model.KidAccess.of(kidRow.first(), on) else null
    val kidView = access?.kidView == true
    val chatOn = AppModule.CHAT in on
    val chatTab = (settings?.chatPlacement == "TAB" || isKid) && chatOn
    val navOrder = if (access != null) com.rimon.smartfamily.model.KidAccess.regularOrder(access.tabs) else com.rimon.smartfamily.model.NavItems.ordered(settings?.navOrder.orEmpty())
    val visibleNav = navOrder.filter { item ->
        when (item) {
            // 3.0: "Now" is the first section of the Home area; the old separate screen shows only when it was put in the bar
            com.rimon.smartfamily.model.NavItems.TODAY -> navOrder.indexOf(item) < 4
            com.rimon.smartfamily.model.NavItems.CHAT -> chatTab
            // every area is always there (2.1.1); an area with everything off offers its switches inside
            // 3.2: for a child, an area with nothing open in it is not shown at all
            else -> famId.isNotEmpty() && com.rimon.smartfamily.model.Hub.byKey(item)?.let { h -> !isKid || h.visibleSections(on).any { it.key != "now" } } == true
        }
    }
    val barItems = visibleNav.take(4)
    val moreItems = visibleNav.drop(4)
    var moreOpen by remember { mutableStateOf(false) }
    val hubSection = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    fun routeOf(item: String) = com.rimon.smartfamily.model.NavItems.route(item)
    fun goItem(item: String) = nav.navigate(routeOf(item)) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    fun kidRoute(t: com.rimon.smartfamily.model.KidTab?) = "kid_" + (t?.key ?: "more")
    fun goKid(r: String) = nav.navigate(r) { popUpTo(nav.graph.id) { saveState = true }; launchSingleTop = true; restoreState = true }
    /** Opens a screen; old module routes open inside their area and section. */
    fun open(r: String) {
        if (isKid) {
            // 3.2: a widget, a notification or a card in the chat never opens something that is closed for this child
            val a = access ?: return
            if (r == "chat" || r.startsWith("chat/")) { if (chatOn) { if (r == "chat" && kidView) goKid("kid_chat") else runCatching { nav.navigate(r) { launchSingleTop = true } } }; return }
            if (kidView) {
                val tab = when (r.substringBefore('/')) { "chores", "tasks" -> com.rimon.smartfamily.model.KidTab.TASKS; "kids" -> com.rimon.smartfamily.model.KidTab.ROUTINE
                    "calendar" -> com.rimon.smartfamily.model.KidTab.CALENDAR; "shopping" -> com.rimon.smartfamily.model.KidTab.SHOPPING; else -> null }
                if (tab != null && tab in a.tabs) goKid(kidRoute(tab)) else goKid(kidRoute(a.first))
                return
            }
            val area = com.rimon.smartfamily.model.NavItems.areaFor(r)
            if (area != null && com.rimon.smartfamily.model.Hub.byKey(area.first)?.visibleSections(on)?.any { it.key == area.second } != true) return
        }
        val area = com.rimon.smartfamily.model.NavItems.areaFor(r)
        if (area != null && r.count { it == '/' } <= 1 && !r.startsWith("shopping/list") && !r.startsWith("kitchen/x")) {
            hubSection[area.first] = area.second; goItem(area.first)
        } else runCatching { nav.navigate(r) { launchSingleTop = true } }
    }
    val currentItem = when {
        currentHub != null -> currentHub
        route == "today" -> com.rimon.smartfamily.model.NavItems.TODAY
        route == "chat" && chatTab -> com.rimon.smartfamily.model.NavItems.CHAT
        route == "families" -> "families"; route == "settings" -> "settings"
        else -> null
    }
    val kidTab = route?.takeIf { it.startsWith("kid_") }
    val showBar = if (kidView) kidTab != null else currentItem != null
    // unread chats for the chat icon / tab badge
    val chatsMine by remember(uid) { chatVm.chats(uid) }.collectAsState(initial = emptyList())
    val myReads by remember(famId, uid) { chatVm.myReads(famId, uid) }.collectAsState(initial = emptyList())
    val unread = chatsMine.count { c -> c.familyId == famId && c.kind != "ALBUM" && c.lastMessageAt > 0 &&
        c.lastMessageAt > (myReads.firstOrNull { it.chatId == c.id }?.lastReadAt ?: 0L) }
    val chatEntry = com.rimon.smartfamily.ui.components.ChatEntry(show = chatOn && !chatTab && !isKid && famId.isNotEmpty() && route?.startsWith("chat") != true, unread = unread, open = { nav.navigate("chat") })

    LaunchedEffect(Unit) {
        merge(vm.messages, shopVm.messages, lifeVm.messages, kitchenVm.messages, applianceVm.messages, chatVm.messages, extrasVm.messages, priceVm.messages, shareVm.messages, assistantVm.messages, recordsVm.messages, financeVm.messages).collect { msg ->
            val text = when (msg) {
                // Numbers are passed as numbers so both %1$s and %1$d work; a bad format never crashes the app.
                is UiMessage.Res -> runCatching {
                    val a = msg.arg
                    if (a == null) context.getString(msg.id) else context.getString(msg.id, a.toLongOrNull() ?: a)
                }.getOrElse { msg.arg.orEmpty() }
                is UiMessage.Text -> if (msg.text.contains("is not available any more")) context.getString(R.string.ai_model_gone) else context.getString(R.string.error_generic, msg.text)
            }
            // 2.2: "AI not connected" / "model stopped working" open the AI wizard straight away
            val toAi = (msg is UiMessage.Res && msg.id == R.string.ai_needed) || (msg is UiMessage.Text && msg.text.contains("is not available any more"))
            if (toAi) {
                if (snackbar.showSnackbar(text, actionLabel = context.getString(R.string.open), duration = androidx.compose.material3.SnackbarDuration.Long) == androidx.compose.material3.SnackbarResult.ActionPerformed) nav.navigate("ai")
            } else snackbar.showSnackbar(text)
        }
    }
    // 2.5: Undo after delete / "collected"
    val undoScope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) {
        com.rimon.smartfamily.ui.Undo.offers.collect { o ->
            snackbar.currentSnackbarData?.dismiss()
            undoScope.launch {
                val r = snackbar.showSnackbar(context.getString(o.message), actionLabel = context.getString(o.action),
                    duration = if (o.action == R.string.undo) androidx.compose.material3.SnackbarDuration.Short else androidx.compose.material3.SnackbarDuration.Long)
                if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                    runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { o.undo() } }
                    com.rimon.smartfamily.sync.SyncScheduler.requestSoon(context)
                    com.rimon.smartfamily.widget.Widgets.refresh(context)
                }
            }
        }
    }

    fun go(tab: Tab) = nav.navigate(tab.route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    // 2.1.2: ask once for notifications (Android 13+), so chat messages and reminders can be shown
    val notifAsk = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("sf_perm", android.content.Context.MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notif_asked", false) &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("notif_asked", true).apply()
            notifAsk.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // 3.1: "what is missing?" said from the shopping widget goes straight to the list
    val shopVoice = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { if (famId.isNotEmpty()) shopVm.addSpoken(famId, it, viewer.isChild) }
    }
    // Shortcuts, widgets and the quick-settings tile open a route here.
    val goTo by androidx.compose.runtime.rememberUpdatedState<(String) -> Unit> { r ->
        when (r) {
            "quickadd" -> quickAdd = true
            "shopvoice" -> {
                open("shopping")
                val he = context.resources.configuration.locales[0].language.let { it == "iw" || it == "he" }
                runCatching { shopVoice.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, if (he) "he-IL" else "en-US").putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.sv_prompt))) }
            }
            else -> open(r)
        }
    }
    val kidLoading by androidx.compose.runtime.rememberUpdatedState((isKid || settings?.childDevice == true) && access == null)
    // 3.2.1: each request is taken once. Comparing with the previous one lost the second of two requests for the same screen.
    // Only while the screen is shown, and always on the main thread (navigation breaks on any other).
    val screenOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(screenOwner) { screenOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
        while (true) {
            val r = MainActivity.pendingRoute.filterNotNull().first()
            // a child's tablet opened from a notification: first what is open for the child
            repeat(30) { if (kidLoading) kotlinx.coroutines.delay(100) }
            MainActivity.pendingRoute.compareAndSet(r, null)
            goTo(r)
        }
    } } }

    // UX-8 kid mode: everything bigger (buttons, text, touch targets) for children; SENIOR is bigger still.
    // 3.2: for a child it is the parents' choice, from their phone ("what is open for…")
    val kid = if (isKid) kidView && access?.small == true else settings?.kidMode in setOf("ON", "SENIOR")
    val senior = !isKid && settings?.kidMode == "SENIOR"
    val baseDensity = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        com.rimon.smartfamily.ui.screens.LocalAppInstalls provides (if (isKid || settings?.childDevice != false) access?.installs == true else me != null || sharedView),
        androidx.compose.ui.platform.LocalDensity provides when {
            senior -> androidx.compose.ui.unit.Density(baseDensity.density * 1.22f, baseDensity.fontScale * 1.25f)
            kid -> androidx.compose.ui.unit.Density(baseDensity.density * 1.15f, baseDensity.fontScale * 1.1f)
            else -> baseDensity
        },
    ) {
    val kidFrame: @Composable (@Composable () -> Unit) -> Unit = { body -> if (kidView) com.rimon.smartfamily.ui.screens.KidTheme(access!!, body) else body() }
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
    val kidTabs = access?.tabs.orEmpty()
    val kidMore = isKid && AppModule.entries.any { m -> m in on && com.rimon.smartfamily.model.KidTab.entries.none { it.module == m } }
    kidFrame {
    // 2.2: one keyboard rule for the whole app — content ends above the keyboard and the bar steps aside while typing,
    // so a field at the bottom of any screen stays visible (scrollable screens bring the focused field into view).
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val imeVisible = WindowInsets.isImeVisible
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (!imeVisible && !showBar && sharedView) {
                // SHR: in a family's shared view, always show whose items these are and whether I can edit.
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(if (sharedIn.any { it.canWrite }) R.string.shared_from else R.string.shared_from_ro, family?.name.orEmpty()),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            if (kidView) {
                if (kidTab != null && !imeVisible && !wide) NavigationBar {
                    kidTabs.forEach { t ->
                        NavigationBarItem(modifier = Modifier.testTag("kid_nav_${t.key}"), selected = kidTab == kidRoute(t), onClick = { goKid(kidRoute(t)) },
                            icon = { KidTabIcon(t, unread) }, label = { Text(stringResource(t.title), maxLines = 1) })
                    }
                    if (kidMore) NavigationBarItem(modifier = Modifier.testTag("kid_nav_more"), selected = kidTab == "kid_more", onClick = { goKid("kid_more") },
                        icon = { Icon(com.rimon.smartfamily.ui.screens.kidMoreIcon, null, Modifier.size(28.dp)) }, label = { Text(stringResource(R.string.nav_more), maxLines = 1) })
                }
            } else if (showBar && !imeVisible) {
                NavigationBar {
                    barItems.forEach { item ->
                        val selected = currentItem == item
                        NavigationBarItem(
                            modifier = Modifier.testTag("nav_$item"),
                            selected = selected,
                            onClick = { if (item == "home") hubSection["home"] = "now"; goItem(item) },
                            icon = {
                                if (item == com.rimon.smartfamily.model.NavItems.CHAT && unread > 0) androidx.compose.material3.BadgedBox(badge = { androidx.compose.material3.Badge { Text(unread.toString()) } }) { Icon(com.rimon.smartfamily.ui.screens.navIcon(item), null) }
                                else Icon(com.rimon.smartfamily.ui.screens.navIcon(item), null)
                            },
                            label = { Text(stringResource(com.rimon.smartfamily.ui.screens.navLabel(item)), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center) },
                        )
                    }
                    NavigationBarItem(
                        modifier = Modifier.testTag("nav_more"),
                        selected = currentItem != null && currentItem !in barItems,
                        onClick = { moreOpen = true },
                        icon = { Icon(Icons.Outlined.MoreHoriz, null) },
                        label = { Text(stringResource(R.string.nav_more)) },
                    )
                }
            }
        },
    ) { inner ->
        val barPadding = PaddingValues(bottom = inner.calculateBottomPadding())
        androidx.compose.runtime.CompositionLocalProvider(com.rimon.smartfamily.ui.components.LocalChatEntry provides chatEntry) {
        // 2.3: a screen without the bottom bar ends above the phone's own navigation buttons (3-button phones), so the
        // last line of every screen can be scrolled into view; with the bar, the bar already takes that space.
        androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
        if (kidView && wide && kidTab != null && !imeVisible) androidx.compose.material3.NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                kidTabs.forEach { t ->
                    androidx.compose.material3.NavigationRailItem(modifier = Modifier.testTag("kid_nav_${t.key}"), selected = kidTab == kidRoute(t), onClick = { goKid(kidRoute(t)) },
                        icon = { KidTabIcon(t, unread) }, label = { Text(stringResource(t.title)) })
                }
                if (kidMore) androidx.compose.material3.NavigationRailItem(modifier = Modifier.testTag("kid_nav_more"), selected = kidTab == "kid_more", onClick = { goKid("kid_more") },
                    icon = { Icon(com.rimon.smartfamily.ui.screens.kidMoreIcon, null, Modifier.size(28.dp)) }, label = { Text(stringResource(R.string.nav_more)) })
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.weight(1f).fillMaxSize()
            // 2.8: the keyboard's inset only while there is a keyboard — some phones report the height of the navigation
            // buttons as a "keyboard" when it is closed, which left an empty strip above the bar
            .then(when { imeVisible -> Modifier.navigationBarsPadding().imePadding(); !showBar || (kidView && wide) -> Modifier.navigationBarsPadding(); else -> Modifier })) {
        // 2.2: the app opens on the first tab of the bar (by default "Home") once the family is known
        var openedFirstTab by rememberSaveable { mutableStateOf(false) }
        // 3.2: a child's phone follows the parents' choice at once, also while it is open: the look, and an area that was closed
        LaunchedEffect(kidView, access?.tabs, access?.first, kidMore) {
            val a = access ?: return@LaunchedEffect
            repeat(20) { if (runCatching { nav.currentDestination }.getOrNull() == null) kotlinx.coroutines.delay(100) }
            val here = nav.currentDestination?.route.orEmpty()
            val target = if (kidView) kidRoute(a.first) else (when (a.first) { null -> visibleNav.firstOrNull(); com.rimon.smartfamily.model.KidTab.CHAT -> com.rimon.smartfamily.model.NavItems.CHAT
                com.rimon.smartfamily.model.KidTab.TASKS, com.rimon.smartfamily.model.KidTab.ROUTINE -> "tasks"; com.rimon.smartfamily.model.KidTab.CALENDAR -> "calendar"
                com.rimon.smartfamily.model.KidTab.SHOPPING -> "food" } ?: return@LaunchedEffect).let { routeOf(it) }
            val fits = if (kidView) kidTabs.any { kidRoute(it) == here } || here == "kid_look" || here == "kid_more" && kidMore || (here.startsWith("chat/") && chatOn)
                else here in visibleNav.map { routeOf(it) } || here == "settings" || (here.startsWith("chat/") && chatOn)
            if (!openedFirstTab || !fits) {
                openedFirstTab = true
                nav.navigate(target) { popUpTo(nav.graph.id) { inclusive = true }; launchSingleTop = true }
            }
        }
        LaunchedEffect(famId, barItems.firstOrNull(), me?.id) {
            if (isKid || openedFirstTab || famId.isEmpty()) return@LaunchedEffect
            if (me == null && !sharedView) kotlinx.coroutines.delay(1_200)   // who I am here is still loading
            val first = barItems.firstOrNull() ?: return@LaunchedEffect
            repeat(20) { if (runCatching { nav.currentDestination }.getOrNull() == null) kotlinx.coroutines.delay(100) }
            openedFirstTab = true
            if (first != com.rimon.smartfamily.model.NavItems.TODAY && nav.currentDestination?.route == Tab.HOME.route)
                nav.navigate(com.rimon.smartfamily.model.NavItems.route(first)) { popUpTo(nav.graph.id) { inclusive = true }; launchSingleTop = true }
        }
        val homeContent: @Composable (PaddingValues) -> Unit = { pad ->
            HomeScreen(
                vm, pad,
                onCreateFamily = { goItem("families") },
                onOpenModules = { nav.navigate("modules/$it") },
                onOpenCloud = { nav.navigate("cloud") },
                extras = buildList {
                    // 3.0: "what now" — refused changes, money, parcels, today, and features nobody uses
                    if (viewer.canManage) add { com.rimon.smartfamily.ui.screens.PendingJoinCard(vm, famId) }
                    if (!isKid) add { com.rimon.smartfamily.ui.screens.RejectedCard() }
                    if (famId.isNotEmpty() && AppModule.BUDGET in on && !viewer.isChild) add {
                        com.rimon.smartfamily.ui.screens.MoneyTodayCard(extrasVm, famId, onOpen = { open("budget") }, onSetUp = { open("finance/income") })
                    }
                    val city = settings?.zmanimCity ?: "jerusalem"
                    // 2.3: parcels waiting for pick-up, first on Today when there are any
                    if (famId.isNotEmpty() && AppModule.PARCELS in on) add {
                        com.rimon.smartfamily.ui.screens.ParcelsTodayCard(parcelsVm, viewer.familyId) { open("parcels") }
                    }
                    if (famId.isNotEmpty()) add {
                        com.rimon.smartfamily.ui.screens.NowPanel(viewer, city, lifeVm, kitchenVm, shopVm,
                            onQuickAdd = { quickAdd = true }, onSearch = { nav.navigate("search") }, onOpen = { open(it) })
                    }
                    add {
                        val shabbat by produceState<com.rimon.smartfamily.smart.ShabbatTimes?>(null, city) {
                            value = runCatching { lifeVm.shabbat(city) }.getOrNull()
                        }
                        var cityPick by remember { mutableStateOf(false) }
                        val he = isHebrew()
                        com.rimon.smartfamily.ui.screens.ShabbatCardAuto(settings?.homeShabbat ?: "AUTO", shabbat, System.currentTimeMillis(), emptyList(),
                            onMode = { vm.setHomeCards(shabbat = it) },
                            cityName = com.rimon.smartfamily.smart.Cities.byKey(city).let { if (he) it.he else it.en }, onCity = { cityPick = true })
                        if (cityPick) com.rimon.smartfamily.ui.screens.CityPickerDialog(he, city, settings?.favCities.orEmpty().split(',').filter { it.isNotBlank() },
                            onFav = { vm.toggleFavCity(it) }, onDismiss = { cityPick = false }, onPick = { vm.setZmanimCity(it); cityPick = false })
                    }
                    if (famId.isNotEmpty() && role?.canManage == true) add {
                        com.rimon.smartfamily.ui.screens.EmptyAreasCard(famId, on) { list -> list.forEach { vm.setModule(famId, it, false, null) } }
                    }
                },
                onOpenModule = { m ->
                    when (m) {
                        AppModule.SHOPPING -> nav.navigate("shopping")
                        AppModule.INVENTORY -> nav.navigate("inventory")
                        AppModule.CHORES -> nav.navigate("chores")
                        AppModule.CALENDAR -> nav.navigate("calendar")
                        AppModule.RECIPES -> nav.navigate("kitchen/0")
                        AppModule.PACKED_MEALS -> nav.navigate("kitchen/2")
                        AppModule.APPLIANCES -> nav.navigate("appliances")
                        AppModule.CHAT -> nav.navigate("chat")
                        AppModule.TRAVEL -> nav.navigate("travel")
                        AppModule.BUDGET -> nav.navigate("budget")
                        AppModule.HOME_BOOK -> nav.navigate("homebook/0")
                        AppModule.KNOWLEDGE -> nav.navigate("homebook/1")
                        AppModule.POLLS -> nav.navigate("polls")
                        AppModule.PRICES -> nav.navigate("prices")
                        AppModule.KIDS -> nav.navigate("kids")
                        AppModule.FAMILY -> nav.navigate("family")
                        AppModule.SHABBAT -> nav.navigate("shabbat")
                        AppModule.PARCELS -> open("parcels")
                        else -> Unit
                    }
                },
            )
        }
        NavHost(nav, startDestination = Tab.HOME.route) {
            composable(Tab.HOME.route) {
                // a child whose settings are still loading does not see the parents' screen for a moment
                if (!isKid && (me != null || sharedView || settings?.childDevice != true)) homeContent(barPadding)
            }
            // ---- 3.2 the children's screens ----
            val look = { nav.navigate("kid_look") { launchSingleTop = true } }
            fun kidScreen(r: String, body: @Composable () -> Unit) = composable(r) {
                if (famId.isNotEmpty() && kidView) androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().padding(barPadding).statusBarsPadding()) { body() }
            }
            kidScreen("kid_chat") { com.rimon.smartfamily.ui.screens.KidChatListScreen(chatVm, viewer, look) { nav.navigate("chat/$it") } }
            kidScreen("kid_tasks") { com.rimon.smartfamily.ui.screens.KidTasksScreen(lifeVm, viewer, look) }
            kidScreen("kid_routine") { com.rimon.smartfamily.ui.screens.KidRoutineScreen(recordsVm, viewer, look) }
            kidScreen("kid_calendar") { com.rimon.smartfamily.ui.screens.KidCalendarScreen(lifeVm, viewer, settings?.zmanimCity ?: "jerusalem", look) }
            kidScreen("kid_shopping") { com.rimon.smartfamily.ui.screens.KidShoppingScreen(shopVm, viewer, isHebrew(), look) }
            kidScreen("kid_more") { com.rimon.smartfamily.ui.screens.KidMoreScreen(on, look) { m ->
                nav.navigate(when (m) { AppModule.RECIPES -> "kitchen/0"; AppModule.PACKED_MEALS -> "kitchen/2"; AppModule.INVENTORY -> "inventory"; AppModule.APPLIANCES -> "appliances"; AppModule.TRAVEL -> "travel"
                    AppModule.BUDGET -> "budget"; AppModule.HOME_BOOK -> "homebook/0"; AppModule.KNOWLEDGE -> "homebook/1"; AppModule.POLLS -> "polls"; AppModule.PRICES -> "prices"; AppModule.FAMILY -> "family"
                    AppModule.PARCELS -> "kid_parcels"; else -> "shabbat" })
            } }
            kidScreen("kid_look") { com.rimon.smartfamily.ui.screens.KidLookScreen(me?.displayName.orEmpty(), onPick = { c, a -> me?.let { vm.setMyLook(it.id, famId, c, a) } }, onBack = { nav.popBackStack() }, onParents = { nav.navigate("settings") }) }
            composable("kid_parcels") { if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.ParcelsScreen(parcelsVm, viewer, onBack = { nav.popBackStack() }, onSetup = { }) }
            composable("kid/{fam}/{id}") { back ->
                com.rimon.smartfamily.ui.screens.KidControlScreen(vm, back.arguments?.getString("fam").orEmpty(), back.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
            }
            // one destination per area: they used to share "hub/{key}", so only the first area opened (2.1.0 bug)
            com.rimon.smartfamily.model.Hub.entries.forEach { hub -> composable("hub_${hub.key}") {
                val sections = hub.visibleSections(on)
                val toToday = { hubSection["home"] = "now"; goItem("home") }
                fun select(area: String, sec: String) { hubSection[area] = sec; if (area != hub.key) goItem(area) }
                com.rimon.smartfamily.ui.screens.HubScreen(
                    hub, sections, hubSection[hub.key], barPadding,
                    onSelect = { hubSection[hub.key] = it }, onSearch = { nav.navigate("search") }, onQuickAdd = { quickAdd = true },
                    empty = {
                        com.rimon.smartfamily.ui.screens.EmptyArea(hub, modules, role?.canManage == true) { m, en, mine -> vm.setModule(famId, m, en, if (mine) uid else null) }
                    },
                    actions = {
                        if (hub == com.rimon.smartfamily.model.Hub.FOOD && AppModule.PRICES in on) IconButton(onClick = { nav.navigate("prices") }) {
                            Icon(Icons.Outlined.Sell, stringResource(R.string.prices_cheapest))
                        }
                    },
                ) { sec ->
                    if (famId.isEmpty()) return@HubScreen
                    when (sec.key) {
                        "now" -> homeContent(PaddingValues(0.dp))
                        "lists" -> ShoppingListsScreen(shopVm, viewer, onBack = toToday, onOpen = { nav.navigate("shopping/list/$it") })
                        "pantry" -> InventoryScreen(shopVm, viewer, onBack = toToday)
                        "menu", "recipes", "school" -> KitchenScreen(kitchenVm, viewer, sec.tab ?: 0, onBack = toToday,
                            onOpenRecipe = { nav.navigate("recipe/$it") }, onEditRecipe = { nav.navigate("recipe/edit/$it") })
                        "calendar" -> {
                            val trips by remember(famId) { extrasVm.trips(famId) }.collectAsState(initial = emptyList())
                            CalendarScreen(lifeVm, viewer, settings, trips, onBack = toToday)
                        }
                        "shabbat", "holidays" -> com.rimon.smartfamily.ui.screens.ShabbatScreen(recordsVm, lifeVm, kitchenVm, extrasVm, viewer, settings?.zmanimCity ?: "jerusalem", isHebrew(),
                            onBack = toToday, onKitchen = { select("food", "menu") }, onPolls = { nav.navigate("polls") })
                        "trips" -> com.rimon.smartfamily.ui.screens.TravelScreen(extrasVm, viewer, onBack = toToday, onOpen = { nav.navigate("trip/$it") })
                        "chores", "points" -> ChoresScreen(lifeVm, viewer, settings?.zmanimCity ?: "jerusalem", onBack = toToday,
                            shabbatMode = settings?.homeShabbat ?: "AUTO", onShabbatMode = { vm.setHomeCards(shabbat = it) })
                        "routines", "growth" -> com.rimon.smartfamily.ui.screens.KidsScreen(recordsVm, viewer, hebrew = isHebrew(), onBack = toToday, onPocket = { select("money", "pocket") })
                        "budget" -> com.rimon.smartfamily.ui.screens.BudgetScreen(extrasVm, viewer, onBack = toToday,
                            onMoney = { t -> select("money", when (t) { 1 -> "pocket"; 2 -> "goals"; 3 -> "shared"; else -> "bills" }) }, onCards = { select("money", "cards") })
                        "analysis", "planned", "mortgage", "income", "cards" -> com.rimon.smartfamily.ui.screens.FinanceScreen(financeVm, viewer, sec.key, onBack = toToday,
                            onSection = { k -> select("money", k) })
                        "bills", "pocket", "goals", "shared" -> com.rimon.smartfamily.ui.screens.MoneyScreen(recordsVm, viewer, sec.tab ?: 0, onBack = toToday)
                        "appliances" -> AppliancesScreen(applianceVm, viewer, onBack = toToday, onOpen = { nav.navigate("appliance/$it") })
                        "parcels" -> com.rimon.smartfamily.ui.screens.ParcelsScreen(parcelsVm, viewer, onBack = toToday, onSetup = { nav.navigate("parcels_setup") })
                        "documents", "knowledge" -> com.rimon.smartfamily.ui.screens.HomeBookScreen(extrasVm, viewer, sec.tab ?: 0, onBack = toToday,
                            onExtras = { t -> select("home", when (t) { 1 -> "meters"; 2 -> "kits"; 3 -> "secrets"; else -> "repairs" }) })
                        "repairs", "meters", "kits", "secrets" -> com.rimon.smartfamily.ui.screens.HomeExtrasScreen(recordsVm, extrasVm, viewer, isHebrew(), sec.tab ?: 0, onBack = toToday)
                        "tree", "albums", "phones" -> com.rimon.smartfamily.ui.screens.FamilyHubScreen(recordsVm, chatVm, extrasVm, viewer, onBack = toToday,
                            onOpenAlbum = { nav.navigate("chat/$it") }, onGifts = { select("money", "shared") })
                    }
                }
            } }
            composable(Tab.FAMILIES.route) {
                FamiliesScreen(vm, barPadding, onOpen = { nav.navigate("family/$it") })
            }
            composable(Tab.SETTINGS.route) {
                SettingsScreen(
                    vm, barPadding,
                    onCloud = { nav.navigate("cloud") },
                    onBackup = { nav.navigate("backup") },
                    onModules = { nav.navigate("modules/$it") },
                    onAi = { nav.navigate("ai") },
                    onSmartHome = { nav.navigate("smarthome") },
                    onNotifyCheck = { nav.navigate("notify_check") },
                    onHealth = { nav.navigate("health") },
                    child = isKid,
                    onTranscription = { nav.navigate("transcription") },
                )
            }
            composable("family/{id}") { back ->
                FamilyDetailScreen(
                    vm, back.arguments?.getString("id").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onOpenModules = { nav.navigate("modules/$it") },
                    onOpenSharing = { nav.navigate("sharing/$it") },
                    onOpenAudit = { nav.navigate("audit/$it") },
                    onKid = { id -> nav.navigate("kid/${back.arguments?.getString("id").orEmpty()}/$id") },
                )
            }
            composable("audit/{id}") { back ->
                com.rimon.smartfamily.ui.screens.AuditScreen(vm, back.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
            }
            composable("sharing/{id}") { back ->
                val id = back.arguments?.getString("id").orEmpty()
                val mine by remember(id, uid) { vm.myMembership(id, uid) }.collectAsState(initial = null)
                com.rimon.smartfamily.ui.screens.SharingScreen(shareVm, id, isAdmin = mine?.let { Role.parse(it.role).canManage } == true, onBack = { nav.popBackStack() })
            }
            composable("modules/{id}") { back ->
                val fid = back.arguments?.getString("id").orEmpty()
                val states by remember(fid, uid) { vm.modules(fid, uid) }.collectAsState(initial = emptyList())
                val mine by remember(fid, uid) { vm.myMembership(fid, uid) }.collectAsState(initial = null)
                com.rimon.smartfamily.ui.screens.FeaturesScreen(states, mine?.let { Role.parse(it.role).canManage } == true, onBack = { nav.popBackStack() }) { m, en, me ->
                    vm.setModule(fid, m, en, if (me) uid else null)
                }
            }
            composable("cloud") { CloudScreen(vm, onBack = { nav.popBackStack() }) }
            composable("backup") { BackupScreen(vm, onBack = { nav.popBackStack() }) }
            composable("parcels_setup") { com.rimon.smartfamily.ui.screens.ParcelSetupScreen(parcelsVm, onBack = { nav.popBackStack() }) }
            composable("transcription") { com.rimon.smartfamily.ui.screens.TranscriptionScreen(isHebrew(), onBack = { nav.popBackStack() }) }
            composable("health") {
                com.rimon.smartfamily.ui.screens.HealthScreen(isAdmin = viewer.canManage, onBack = { nav.popBackStack() }) { r -> nav.navigate(r) }
            }
            composable("notify_check") { com.rimon.smartfamily.ui.screens.NotificationCheckScreen(vm, onBack = { nav.popBackStack() }) }
            composable("ai") {
                AiSettingsScreen(
                    shopVm,
                    currentModel = settings?.geminiModel.orEmpty(),
                    privacyMode = settings?.privacyMode == true,
                    viewer = viewer,
                    onBack = { nav.popBackStack() },
                )
            }
            composable("shopping") {
                if (famId.isNotEmpty()) {
                    ShoppingListsScreen(shopVm, viewer, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("shopping/list/$it") })
                }
            }
            composable("shopping/list/{id}") { back ->
                ShoppingListScreen(shopVm, viewer, back.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() },
                    onPrices = if (AppModule.PRICES in on) ({ nav.navigate("prices") }) else null)
            }
            composable("chores") {
                if (famId.isNotEmpty()) ChoresScreen(lifeVm, viewer, settings?.zmanimCity ?: "jerusalem", onBack = { nav.popBackStack() },
                    shabbatMode = settings?.homeShabbat ?: "AUTO", onShabbatMode = { vm.setHomeCards(shabbat = it) })
            }
            composable("calendar") {
                if (famId.isNotEmpty()) {
                    val trips by remember(famId) { extrasVm.trips(famId) }.collectAsState(initial = emptyList())
                    CalendarScreen(lifeVm, viewer, settings, trips, onBack = { nav.popBackStack() })
                }
            }
            composable("kitchen/{tab}") { back ->
                if (famId.isNotEmpty()) KitchenScreen(
                    kitchenVm, viewer, back.arguments?.getString("tab")?.toIntOrNull() ?: 0,
                    onBack = { nav.popBackStack() },
                    onOpenRecipe = { nav.navigate("recipe/$it") },
                    onEditRecipe = { nav.navigate("recipe/edit/$it") },
                )
            }
            composable("recipe/{id}") { back ->
                val id = back.arguments?.getString("id").orEmpty()
                RecipeDetailScreen(
                    kitchenVm, viewer, id,
                    onBack = { nav.popBackStack() },
                    onEdit = { nav.navigate("recipe/edit/$id") },
                    onCook = { nav.navigate("cook/$id") },
                )
            }
            composable("recipe/edit/{id}") { back ->
                RecipeEditScreen(kitchenVm, viewer, back.arguments?.getString("id").orEmpty(), onDone = { nav.popBackStack() })
            }
            composable("cook/{id}") { back ->
                CookingScreen(kitchenVm, back.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
            }
            composable("appliances") {
                if (famId.isNotEmpty()) AppliancesScreen(applianceVm, viewer, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("appliance/$it") })
            }
            composable("appliance/{id}") { back ->
                ApplianceDetailScreen(applianceVm, viewer, back.arguments?.getString("id").orEmpty(),
                    onBack = { nav.popBackStack() }, onSmartHome = { nav.navigate("smarthome") })
            }
            composable("smarthome") {
                SmartHomeScreen(applianceVm, settings?.homeConnectClientId.orEmpty(), onBack = { nav.popBackStack() })
            }
            composable("chat") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.ChatListScreen(chatVm, viewer, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("chat/$it") }, showBack = !chatTab)
            }
            composable("chat/{id}") { back ->
                if (famId.isNotEmpty() && kidView) androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().statusBarsPadding()) {
                    com.rimon.smartfamily.ui.screens.KidChatScreen(chatVm, viewer, back.arguments?.getString("id").orEmpty(), onBack = { if (!nav.popBackStack()) goKid("kid_chat") })
                } else if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.ChatScreen(chatVm, viewer, back.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }, onOpenRoute = { open(it) })
            }
            composable("travel") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.TravelScreen(extrasVm, viewer, onBack = { nav.popBackStack() }, onOpen = { nav.navigate("trip/$it") })
            }
            composable("trip/{id}") { back ->
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.TripScreen(extrasVm, viewer, back.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }, onLeaveHome = { open("homex/2") })
            }
            composable("budget") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.BudgetScreen(extrasVm, viewer, onBack = { nav.popBackStack() }, onMoney = { nav.navigate("money/$it") })
            }
            composable("homebook/{tab}") { back ->
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.HomeBookScreen(extrasVm, viewer, back.arguments?.getString("tab")?.toIntOrNull() ?: 0, onBack = { nav.popBackStack() }, onExtras = { nav.navigate("homex/$it") })
            }
            composable("money/{tab}") { back ->
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.MoneyScreen(recordsVm, viewer, back.arguments?.getString("tab")?.toIntOrNull() ?: 0, onBack = { nav.popBackStack() })
            }
            composable("kids") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.KidsScreen(recordsVm, viewer, hebrew = isHebrew(), onBack = { nav.popBackStack() }, onPocket = { nav.navigate("money/1") })
            }
            composable("homex/{tab}") { back ->
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.HomeExtrasScreen(recordsVm, extrasVm, viewer, isHebrew(), back.arguments?.getString("tab")?.toIntOrNull() ?: 0, onBack = { nav.popBackStack() })
            }
            composable("family") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.FamilyHubScreen(recordsVm, chatVm, extrasVm, viewer, onBack = { nav.popBackStack() },
                    onOpenAlbum = { nav.navigate("chat/$it") }, onGifts = { nav.navigate("money/3") })
            }
            composable("shabbat") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.ShabbatScreen(recordsVm, lifeVm, kitchenVm, extrasVm, viewer, settings?.zmanimCity ?: "jerusalem", isHebrew(),
                    onBack = { nav.popBackStack() }, onKitchen = { nav.navigate("kitchen/1") }, onPolls = { nav.navigate("polls") })
            }
            composable("search") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.SearchScreen(assistantVm, viewer, onBack = { nav.popBackStack() }) { h ->
                    open(when (h.kind) {
                        "item" -> "shopping/list/${h.id}"; "recipe" -> "recipe/${h.id}"; "home" -> if (h.sub == "KNOWLEDGE") "homebook/1" else "homebook/0"
                        "trip" -> "trip/${h.id}"; "poll" -> "polls"; "chore" -> "chores"; "pantry" -> "inventory"; "appliance" -> "appliance/${h.id}"
                        "parcel" -> "parcels"; "budget" -> "budget"; "bill" -> "money/0"; "repair" -> "homex/0"; "kit" -> "homex/2"; "chat" -> "chat/${h.id}"
                        else -> "calendar"
                    })
                }
            }
            composable("prices") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.PricesScreen(priceVm, viewer, onBack = { nav.popBackStack() })
            }
            composable("polls") {
                if (famId.isNotEmpty()) com.rimon.smartfamily.ui.screens.PollsScreen(extrasVm, viewer, onBack = { nav.popBackStack() })
            }
            composable("inventory") {
                if (famId.isNotEmpty()) InventoryScreen(shopVm, viewer, onBack = { nav.popBackStack() })
            }
        }
        }
        }
    }
    }
    }
    if (moreOpen) com.rimon.smartfamily.ui.screens.MoreSheet(moreItems, tail = if (isKid) listOf("settings") else listOf("families", "settings"), onPick = { moreOpen = false; goItem(it) }, onDismiss = { moreOpen = false })
    if (quickAdd) com.rimon.smartfamily.ui.screens.QuickAddDialog(assistantVm, viewer, onDismiss = { quickAdd = false })
    }

    // 3.2.2: something was shared from another app: ask where it should go
    val shared by com.rimon.smartfamily.share.ShareInbox.state.collectAsState()
    shared?.let { sh ->
        com.rimon.smartfamily.ui.screens.ShareInScreen(sh, viewer, on, kidView, ready = famId.isNotEmpty() && (me != null || sharedView) && modules.isNotEmpty() && (!isKid || access != null),
            inbox = viewModel(), chatVm = chatVm, extras = extrasVm, appliances = applianceVm, life = lifeVm, shop = shopVm, onGo = { MainActivity.pendingRoute.value = it })
    }
}



@Composable
private fun isHebrew(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language.let { it == "iw" || it == "he" }

@Composable
private fun KidTabIcon(t: com.rimon.smartfamily.model.KidTab, unread: Int) {
    val icon = com.rimon.smartfamily.ui.screens.kidTabIcon(t)
    if (t == com.rimon.smartfamily.model.KidTab.CHAT && unread > 0) androidx.compose.material3.BadgedBox(badge = { androidx.compose.material3.Badge { Text(unread.toString()) } }) { Icon(icon, null, Modifier.size(28.dp)) }
    else Icon(icon, null, Modifier.size(28.dp))
}
