package com.rimon.smartfamily

import android.graphics.Bitmap
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rimon.smartfamily.data.db.ChatEntity
import com.rimon.smartfamily.data.repo.ChatRepository
import com.rimon.smartfamily.model.AppModule
import com.rimon.smartfamily.model.KidAccess
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * 3.2: the whole way of a child's tablet and of an adult who joins, on the app's real screens. The server is a small one in memory
 * that answers like ours: it keeps rows with a rising time, hides what is closed for the child, and knows codes and sessions.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class V32Test {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val perm: androidx.test.rule.GrantPermissionRule = androidx.test.rule.GrantPermissionRule.grant(android.Manifest.permission.POST_NOTIFICATIONS, android.Manifest.permission.RECORD_AUDIO)
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = inst.targetContext.applicationContext
    private val c get() = (ctx as SmartFamilyApp).container
    private val kidUid = "00000000-0000-4000-8000-0000000000aa"; private val parUid = "00000000-0000-4000-8000-0000000000bb"

    private inner class Server {
        val tables = HashMap<String, LinkedHashMap<String, JsonObject>>(); var clock = 1_000L
        var offline = false; var live = true; var confirmed = false; var requests = 0
        var kid = true; var me = kidUid; var state: String? = "ACTIVE"; var devices = 0
        val asked = ArrayList<String>()
        @Synchronized fun put(table: String, vararg f: Pair<String, Any?>) {
            val o = f.associate { (k, v) -> k to (when (v) { null -> kotlinx.serialization.json.JsonNull; is Number -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }) }
            val t = tables.getOrPut(table) { LinkedHashMap() }; val id = (o["id"] ?: o["code"])!!.jsonPrimitive.content
            t[id] = JsonObject(t[id].orEmpty() + o + ("updated_at" to JsonPrimitive(++clock)))
        }
        private fun closed(table: String): Boolean {
            if (!kid) return false
            if (!live) return true
            val open = KidAccess.modulesOf(tables["kid_profiles"]?.get("m-kid")?.get("modules")?.jsonPrimitive?.content ?: KidAccess.DEFAULT_MODULES.joinToString(",") { it.key })
            return KidAccess.TABLES.any { (m, l) -> table in l && m !in open }
        }
        @Synchronized fun answer(method: String, path: String, body: String?): Pair<Int, String> {
            requests++; asked += "$method ${path.substringBefore('?')}"
            if (offline) throw java.net.UnknownHostException("no network")
            fun session(uid: String) = """{"access_token":"a","refresh_token":"r","expires_in":360000,"user":{"id":"$uid"}}"""
            val b = body?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
            fun arg(k: String) = (b as? JsonObject)?.get(k)?.jsonPrimitive?.content.orEmpty()
            return when {
                path.startsWith("/functions/v1/child-link") -> when (arg("code")) { "GOODCODE" -> 200 to """{"session":${session(kidUid)},"family_id":"f-kid","member_id":"m-kid","name":"נועה"}"""
                    "OLDCODE2" -> 400 to """{"error":"expired"}"""; else -> 400 to """{"error":"not_found"}""" }
                path.startsWith("/auth/v1/signup") -> 200 to """{"id":"$parUid","email":"${arg("email")}","identities":[{"id":"1"}]}"""
                path.startsWith("/auth/v1/resend") -> 200 to "{}"
                path.startsWith("/auth/v1/token") -> if (confirmed) 200 to session(parUid) else 400 to """{"code":400,"error_code":"email_not_confirmed","msg":"Email not confirmed"}"""
                path.endsWith("/rpc/my_access") -> 200 to """{"live":$live,"families":${state?.let { """[{"family_id":"f-kid","member_id":"m-kid","role":"X","state":"$it","family":"משפחת בדיקה"}]""" } ?: "[]"}}"""
                path.endsWith("/rpc/join_family") -> when (arg("p_code")) { "JOINCODE" -> { state = "PENDING"; 200 to "\"f-kid\"" }; else -> 200 to "\"ERR:not_found\"" }
                path.endsWith("/rpc/create_device_code") -> 200 to """{"code":"GOODCODE","expires_at":${System.currentTimeMillis() + 600_000}}"""
                path.endsWith("/rpc/child_devices") -> 200 to """[{"member_id":"m-kid","managed":true,"devices":$devices,"last_seen":${if (devices > 0) System.currentTimeMillis() else "null"}}]"""
                path.contains("/rpc/") -> 200 to "true"
                method == "POST" && path.startsWith("/rest/v1/") -> {
                    val t = path.removePrefix("/rest/v1/").substringBefore('?')
                    if (closed(t)) 403 to """{"message":"new row violates row-level security policy"}""" else {
                        ((b as? JsonArray) ?: JsonArray(listOfNotNull(b))).forEach { r -> val o = r.jsonObject; put(t, *o.filterKeys { it != "updated_at" }.map { (k, v) -> k to v }.toTypedArray().map { (k, v) -> k to (v as? JsonPrimitive)?.let { p -> if (p is kotlinx.serialization.json.JsonNull) null else if (p.isString) p.content else p.content.toBooleanStrictOrNull() ?: p.content.toLongOrNull() ?: p.content.toDouble() } }.toTypedArray()) }
                        201 to "" }
                }
                method == "GET" && path.startsWith("/rest/v1/") -> {
                    val t = path.removePrefix("/rest/v1/").substringBefore('?'); val since = Regex("updated_at=gt\\.(\\d+)").find(path)!!.groupValues[1].toLong()
                    val visible = !closed(t) && (state == "ACTIVE" || t == "profiles") && live
                    200 to JsonArray(if (!visible) emptyList() else tables[t].orEmpty().values.filter { it["updated_at"]!!.jsonPrimitive.long > since }.sortedBy { it["updated_at"]!!.jsonPrimitive.long }).toString()
                }
                else -> 200 to "{}"
            }
        }
        fun family() {
            val now = System.currentTimeMillis()
            put("profiles", "id" to kidUid, "display_name" to "נועה"); put("profiles", "id" to parUid, "display_name" to "דנה")
            put("families", "id" to "f-kid", "name" to "משפחת בדיקה", "owner_id" to parUid, "created_at" to now)
            put("family_members", "id" to "m-kid", "family_id" to "f-kid", "user_id" to kidUid, "display_name" to "נועה", "role" to "CHILD", "status" to "ACTIVE", "joined_at" to now)
            put("family_members", "id" to "m-par", "family_id" to "f-kid", "user_id" to parUid, "display_name" to "דנה", "role" to "OWNER", "status" to "ACTIVE", "joined_at" to now)
            put("kid_profiles", "id" to "m-kid", "family_id" to "f-kid", "view" to "KID", "age" to "SMALL", "modules" to "chat,chores,kids,calendar,shopping", "nav_order" to "chat,tasks,routine,calendar,shopping", "first_screen" to "chat", "color" to "purple", "avatar" to "cat")
            AppModule.entries.forEach { m -> put("module_settings", "id" to "f-kid||${m.key}", "family_id" to "f-kid", "user_id" to "", "module" to m.key, "enabled" to true) }
            fun chore(id: String, t: String, who: String, p: Int) = put("chores", "id" to id, "family_id" to "f-kid", "title" to t, "assignee" to who, "points" to p, "next_due" to now - 1000, "schedule" to "DAILY", "created_by" to parUid)
            chore("c1", "לסדר את המיטה", kidUid, 5); chore("c2", "להשקות את העציצים", "", 10)
            put("points_entries", "id" to "p1", "family_id" to "f-kid", "user_id" to kidUid, "delta" to 35, "reason" to "x", "created_at" to now)
            put("rewards", "id" to "r1", "family_id" to "f-kid", "title" to "ערב סרט", "cost" to 50)
            listOf("🪥" to "צחצוח שיניים", "👕" to "להתלבש", "🎒" to "תיק מוכן").forEachIndexed { i, (e, t) -> listOf("MORNING", "EVENING").forEach { p ->
                put("routine_steps", "id" to "s$i$p", "family_id" to "f-kid", "user_id" to kidUid, "title" to t, "emoji" to e, "part" to p, "sort" to i, "days" to 127) } }
            put("events", "id" to "e1", "family_id" to "f-kid", "title" to "חוג כדורסל", "start_at" to now + 60_000, "end_at" to now + 3_600_000, "all_day" to false, "owner_id" to parUid)
            put("shopping_lists", "id" to "l1", "family_id" to "f-kid", "name" to "סופר", "created_by" to parUid, "created_at" to now)
            put("chats", "id" to "ch1", "family_id" to "f-kid", "kind" to "FAMILY", "title" to "", "members" to "$kidUid,$parUid", "epoch" to 1, "created_by" to parUid, "last_message_at" to 0)
            put("budget_entries", "id" to "b1", "family_id" to "f-kid", "kind" to "EXPENSE", "amount" to 77.5, "category" to "food", "note" to "סוד", "date" to now, "created_by" to parUid)
        }
    }

    private lateinit var srv: Server
    @Before fun setUp() = runBlocking<Unit> {
        MainActivity.pendingRoute.value = null; MainActivity.focus.value = null; com.rimon.smartfamily.share.ShareInbox.close(); c.api.testFiles.clear()
        com.rimon.smartfamily.security.Sensitive.allowCaptureForTests = true
        srv = Server(); c.forgetFamily(); c.api.testServer = srv::answer
        c.settings.setLastSeenVersion(BuildConfig.VERSION_NAME); c.settings.setUpdateChecks(false); c.settings.setAppLock(false); c.settings.setRepairedV201()
    }
    @After fun tearDown() = runBlocking<Unit> { c.forgetFamily(); c.api.testServer = null; c.settings.setOnboardingDone(true) }

    private fun s(id: Int, vararg a: Any) = ctx.createConfigurationContext(android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale("iw")) }).getString(id, *a)
    private fun tag(t: String) = runCatching { compose.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
    private fun text(t: String) = runCatching { compose.onAllNodesWithText(t, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
    private fun wait(what: String, ms: Long = 20_000, ok: () -> Boolean) = try { compose.waitUntil(ms) { ok() } } catch (e: Throwable) { shot("failed"); throw AssertionError("waited for: $what", e) }
    private fun shot(n: String) {
        runCatching { compose.waitForIdle() }; Thread.sleep(800)
        val dir = File(ctx.getExternalFilesDir(null), "screens").apply { mkdirs() }
        inst.uiAutomation.takeScreenshot()?.let { b -> File(dir, "v32_$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    }
    private fun shell(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }
    private fun toChoice() {
        wait("language") { text("עברית") }; compose.onAllNodesWithText("עברית").onFirst().performClick()
        wait("the choice") { tag("onb_child") }
    }
    private fun connect() { toChoice(); compose.onNodeWithTag("onb_child").performScrollTo().performClick(); wait("code") { tag("join_code") }
        compose.onNodeWithTag("join_code").performTextInput("GOODCODE"); compose.onNodeWithTag("join_send").performScrollTo().performClick(); wait("connected") { tag("join_enter") } }

    /** No email: a wrong code, an old code and no network are all said in words; the right code opens the children's screens. */
    @Test fun a1_childConnects() { srv.family(); ActivityScenario.launch(MainActivity::class.java).use {
        toChoice(); shot("01_choice"); compose.onNodeWithTag("onb_child").performScrollTo().performClick()
        wait("code") { tag("join_code") }; shot("02_child_code"); assertFalse("an email is asked", tag("join_email"))
        fun send(code: String) { compose.onNodeWithTag("join_code").performTextClearance(); compose.onNodeWithTag("join_code").performTextInput(code); compose.onNodeWithTag("join_send").performScrollTo().performClick() }
        send("BADCODE1"); wait("wrong code") { text(s(R.string.jn_err_code)) }; shot("03_wrong_code")
        send("OLDCODE2"); wait("old code") { text(s(R.string.jn_err_expired)) }
        srv.offline = true; send("GOODCODE"); wait("offline") { text(s(R.string.jn_err_offline)) }
        srv.offline = false; compose.onNodeWithTag("join_retry").performScrollTo().performClick(); wait("connected") { tag("join_enter") }; shot("04_connected")
        compose.onNodeWithTag("join_enter").performScrollTo().performClick()
        wait("the chat first") { tag("kid_chat") }; shot("05_chat")
        runBlocking { assertTrue("money reached the child's phone", c.db.budgetEntrys().all().isEmpty()); assertEquals(2, c.db.chores().all().size) }
        compose.onNodeWithTag("kid_nav_tasks").performClick(); wait("chores") { tag("kid_chore") }; shot("06_tasks")
        compose.onAllNodesWithTag("kid_done").onFirst().performClick(); wait("waiting for approval") { text(s(R.string.kd_wait_approval)) }; shot("07_task_done")
        compose.onNodeWithTag("kid_nav_routine").performClick(); wait("routine") { tag("kid_step_done") }; shot("08_routine")
        repeat(3) { wait("step") { tag("kid_step_done") }; compose.onNodeWithTag("kid_step_done").performScrollTo().performClick(); Thread.sleep(700) }
        wait("all done") { text(s(R.string.kids_all_done)) }; shot("09_routine_done")
        compose.onNodeWithTag("kid_nav_calendar").performClick(); wait("calendar") { text("חוג כדורסל") }; shot("10_calendar")
        compose.onNodeWithTag("kid_nav_shopping").performClick(); wait("shopping") { tag("kid_shop_input") }
        compose.onNodeWithTag("kid_shop_input").performTextInput("גלידה"); compose.onNodeWithTag("kid_shop_go").performClick(); wait("my request") { tag("kid_request") }; shell("input keyevent 111"); shot("11_shopping")
        wait("the bar") { tag("kid_avatar") }; compose.onNodeWithTag("kid_avatar").performClick(); wait("look") { tag("avatar_dino") }; compose.onNodeWithTag("avatar_dino").performClick(); shot("12_look"); compose.onNodeWithTag("kid_look_list").performScrollToNode(hasTestTag("color_teal")); compose.onNodeWithTag("color_teal").performClick(); wait("teal") { runBlocking { c.db.kidProfiles().get("m-kid")!!.color == "teal" } }; shot("12b_look")
        runBlocking { val k = c.db.kidProfiles().get("m-kid")!!; assertEquals("teal dino", "${k.color} ${k.avatar}") }
        assertTrue(srv.asked.any { it.endsWith("set_my_look") })
            runBlocking {
                c.chat.ensureMyKey("f-kid", kidUid); val key = c.chatCrypto.newChatKey()
                srv.put("chats", "id" to "ch1", "epoch" to 2)
                srv.put("chat_keys", "id" to "ch1|${c.chatCrypto.deviceId}|2", "family_id" to "f-kid", "chat_id" to "ch1", "user_id" to kidUid, "device_id" to c.chatCrypto.deviceId, "epoch" to 2,
                    "wrapped" to c.chatCrypto.seal(key, c.chatCrypto.publicKeyset(), "smartfamily-chat|ch1|2"))
                repeat(2) { i -> srv.put("chat_messages", "id" to "old$i", "family_id" to "f-kid", "chat_id" to "ch1", "sender_id" to parUid, "epoch" to 1, "nonce" to "AAAA", "ciphertext" to "AAAA", "kind" to "text", "sent_at" to 1_000L + i) }
                c.sync.syncNow().getOrThrow(); c.chat.send(c.db.chats().get("ch1")!!, kidUid, com.rimon.smartfamily.data.repo.MessagePayload(text = "שלום לכולם"), "text")
            }
        compose.onNodeWithTag("kid_nav_chat").performClick(); wait("chat") { tag("kid_chat") }; compose.onNodeWithTag("kid_chat").performClick(); wait("inside") { tag("kid_chat_input") }; wait("one line for the old ones") { tag("chat_before") && text("שלום לכולם") }; assertFalse(text(s(R.string.chat_encrypted))); shot("13_chat_inside")
    } }

    /** The parents change things from afar while the tablet is open; closed information leaves the tablet; then it is disconnected. */
    @Test fun a2_parentsDecideFromAfar() { srv.family(); ActivityScenario.launch(MainActivity::class.java).use {
        connect(); compose.onNodeWithTag("join_enter").performScrollTo().performClick(); wait("chat") { tag("kid_chat") }
        srv.put("kid_profiles", "id" to "m-kid", "modules" to "chat,calendar,recipes", "nav_order" to "calendar,chat,tasks,routine,shopping", "first_screen" to "calendar")
        runBlocking { c.sync.syncTables(setOf("kid_profiles")).getOrThrow(); assertTrue("closed chores stay on the tablet", c.db.chores().all().isEmpty() && c.db.shoppingEmpty()) }
        wait("the bar follows") { !tag("kid_nav_tasks") && tag("kid_nav_more") }; assertFalse(tag("kid_nav_shopping"))
        compose.onNodeWithTag("kid_nav_more").performClick(); wait("recipes") { tag("kid_open_recipes") }; shot("20_more"); assertFalse(tag("kid_open_budget"))
        // a widget asks for something closed: the child stays in what is open
        MainActivity.pendingRoute.value = "budget"; wait("the first screen") { text(s(R.string.kd_calendar_title)) }
        srv.put("kid_profiles", "id" to "m-kid", "modules" to "chat,chores,calendar"); runBlocking { c.sync.syncTables(setOf("kid_profiles")).getOrThrow(); assertEquals("reopened chores come back", 2, c.db.chores().all().size) }
        wait("chores again") { tag("kid_nav_tasks") }
        srv.put("kid_profiles", "id" to "m-kid", "view" to "REGULAR"); runBlocking { c.sync.syncTables(setOf("kid_profiles")).getOrThrow() }
        wait("regular screens") { tag("nav_chat") && tag("nav_tasks") }; shot("21_regular"); assertFalse("an empty area is shown", tag("nav_money") || tag("nav_food") || tag("nav_home"))
        compose.onNodeWithTag("nav_chat").performClick(); compose.waitForIdle(); shot("22_regular_chat")
        srv.put("kid_profiles", "id" to "m-kid", "view" to "KID"); runBlocking { c.sync.syncTables(setOf("kid_profiles")).getOrThrow() }; wait("children's screens again") { tag("kid_nav_chat") }
        // no network: nothing is forgotten
        srv.offline = true; runBlocking { c.sync.syncNow(); assertTrue(c.settings.current().childDevice) }; srv.offline = false
        srv.live = false; runBlocking { c.sync.syncNow(); assertTrue("the family's information stayed", c.db.families().all().isEmpty() && c.db.chores().all().isEmpty()); assertFalse(c.api.isSignedIn) }
        wait("back to the start") { text("עברית") }
    } }

    /** An adult: every stage is visible — confirm the email, the code, waiting, approved. */
    @Test fun b1_adultJoins() { srv.family(); srv.kid = false; srv.state = null; srv.me = parUid; ActivityScenario.launch(MainActivity::class.java).use {
        toChoice(); compose.onNodeWithText(s(R.string.onb_join_title)).performClick()
        wait("name") { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }; compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("דנה"); compose.onNodeWithText(s(R.string.next)).performClick()
        wait("account") { tag("join_email") }; shot("30_account")
        compose.onNodeWithTag("join_email").performTextInput("dana@example.com"); compose.onNodeWithTag("join_password").performTextInput("Blue-Kettle-49-river"); compose.onNodeWithTag("join_account").performScrollTo().performClick()
        wait("check your email") { tag("join_confirmed") && text("dana@example.com") }; shot("31_check_email")
        compose.onNodeWithTag("join_confirmed").performScrollTo().performClick(); wait("not yet") { text(s(R.string.jn_not_yet)) }; shot("32_not_yet")
        srv.confirmed = true; compose.onNodeWithTag("join_confirmed").performScrollTo().performClick(); wait("code") { tag("join_code") }; shot("33_code")
        compose.onNodeWithTag("join_code").performTextInput("BADCODE1"); compose.onNodeWithTag("join_send").performScrollTo().performClick(); wait("wrong") { text(s(R.string.jn_err_code)) }
        compose.onNodeWithTag("join_code").performTextClearance(); compose.onNodeWithTag("join_code").performTextInput("JOINCODE"); compose.onNodeWithTag("join_send").performScrollTo().performClick()
        wait("waiting") { text(s(R.string.jn_wait_title)) }; shot("34_waiting")
        it.recreate(); wait("still waiting after a restart") { text(s(R.string.jn_wait_title)) }
        srv.state = "ACTIVE"; wait("approved") { tag("join_enter") }; shot("35_joined"); compose.onNodeWithTag("join_enter").performScrollTo().performClick(); wait("the app") { tag("nav_home") }
    } }

    /** The parent's phone: the child's row, the code with its live status, the switches, a request to join. */
    @Test fun c1_parentsPhone() {
        srv.family(); srv.kid = false; srv.me = parUid; srv.confirmed = true
        srv.put("family_members", "id" to "m-kid", "user_id" to "child-$kidUid"); srv.put("chores", "id" to "c1", "assignee" to "child-$kidUid")
        srv.put("family_members", "id" to "m-new", "family_id" to "f-kid", "user_id" to "u-new", "display_name" to "רותי", "role" to "ADMIN", "status" to "PENDING", "joined_at" to 1)
        runBlocking { c.api.signIn("dana@example.com", "x"); c.settings.setUserId(parUid); c.settings.setActiveFamily("f-kid"); c.sync.syncNow().getOrThrow(); c.settings.setOnboardingDone(true) }
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("someone asks to join") { tag("pending_join") }; shot("40_request")
            compose.onAllNodesWithText(s(R.string.family_approve)).onFirst().performClick(); wait("approved") { !tag("pending_join") }
            MainActivity.pendingRoute.value = "family/f-kid"; wait("family") { tag("kid_control") }; shot("41_family")
            compose.onNodeWithTag("kid_connect").performScrollTo().performClick(); wait("code") { tag("kid_code") }; shot("42_code")
            // the tablet used the code: the server moved the profile to its own account
            srv.put("family_members", "id" to "m-kid", "user_id" to kidUid); srv.devices = 1
            wait("connected", 30_000) { text(s(R.string.kp_connected, "נועה")) }; shot("43_connected")
            wait("chores follow the new account", 30_000) { runBlocking { c.db.chores().get("c1")!!.assignee == kidUid && c.db.members().get("m-kid")!!.userId == kidUid } }
            compose.onNodeWithText(s(R.string.ok)).performClick(); compose.onNodeWithTag("kid_control").performScrollTo().performClick(); wait("what is open") { tag("kid_control_list") && tag("open_chat") }; shot("44_control")
            compose.onNodeWithTag("open_shopping").let { n -> compose.onNodeWithTag("kid_control_list").performScrollToNode(hasTestTag("open_shopping")); n.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
            wait("closed") { runBlocking { "shopping" !in c.db.kidProfiles().get("m-kid")!!.modules } }
            compose.onNodeWithTag("kid_control_list").performScrollToNode(hasTestTag("open_history")); shot("46_history"); compose.onNodeWithTag("open_history").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            wait("older messages allowed") { runBlocking { c.db.kidProfiles().get("m-kid")!!.history } }
            compose.onNodeWithTag("kid_control_list").performScrollToNode(hasTestTag("open_installs")); shot("47_installs"); assertFalse(runBlocking { c.db.kidProfiles().get("m-kid")!!.installs })
            compose.onNodeWithTag("open_installs").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); wait("installing allowed") { runBlocking { c.db.kidProfiles().get("m-kid")!!.installs } }
            compose.onNodeWithTag("kid_control_list").performScrollToNode(hasTestTag("open_budget")); shot("45_control_more")
        }
    }

    /** A 10-inch tablet, lying down: the tabs move to the side and the cards sit next to each other. */
    @Test fun d1_tablet() { srv.family(); try {
        shell("wm size 2560x1600"); shell("wm density 320"); Thread.sleep(2500)
        ActivityScenario.launch(MainActivity::class.java).use {
            connect(); compose.onNodeWithTag("join_enter").performScrollTo().performClick(); wait("chat") { tag("kid_chat") }; shot("50_tablet_chat")
            compose.onNodeWithTag("kid_nav_tasks").performScrollTo().performClick(); wait("chores") { tag("kid_chore") }; shot("51_tablet_tasks")
            compose.onNodeWithTag("kid_nav_calendar").performScrollTo().performClick(); wait("calendar") { text("חוג כדורסל") }; shot("52_tablet_calendar")
            compose.onNodeWithTag("kid_nav_shopping").performScrollTo().performClick(); wait("shopping") { tag("kid_shop_input") }; shot("53_tablet_shopping")
        }
    } finally { shell("wm size reset"); shell("wm density reset"); Thread.sleep(2500) } }

    // ---------- 3.2.2: "share → SmartFamily" from another app ----------

    /** A file that belongs to the phone's own library, as a gallery or a files app shares it. */
    private fun foreign(name: String, mime: String, bytes: ByteArray): android.net.Uri {
        val v = android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name); put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime) }
        val u = ctx.contentResolver.insert(if (mime.startsWith("image/")) android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI else android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
        ctx.contentResolver.openOutputStream(u)!!.use { it.write(bytes) }; return u
    }
    private fun picture(color: Int): ByteArray { val b = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888); b.eraseColor(color); return java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray() }
    private fun share(mime: String, text: String? = null, vararg uris: android.net.Uri) {
        val i = android.content.Intent(if (uris.size > 1) android.content.Intent.ACTION_SEND_MULTIPLE else android.content.Intent.ACTION_SEND).setType(mime)
            .setClassName(ctx, "com.rimon.smartfamily.share.ShareActivity").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        if (uris.size > 1) i.putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, ArrayList(uris.toList())) else uris.firstOrNull()?.let { i.putExtra(android.content.Intent.EXTRA_STREAM, it) }
        text?.let { i.putExtra(android.content.Intent.EXTRA_TEXT, it) }
        ctx.startActivity(i); wait("the question where to") { tag("share_in") }
    }
    private fun click(t: String) { compose.onNodeWithTag(t).performScrollTo().performClick() }
    private suspend fun payloads(chat: String) = c.chat.observeMessages(chat).first().sortedBy { it.sentAt }.map { it.kind to c.chat.decrypt(it)!! }

    @Test fun f1_theAppIsInTheShareListForEveryKind() {
        for (m in listOf("image/jpeg", "video/mp4", "application/pdf", "application/zip", "text/plain", "text/calendar", "application/octet-stream")) for (a in listOf(android.content.Intent.ACTION_SEND, android.content.Intent.ACTION_SEND_MULTIPLE)) {
            val l = ctx.packageManager.queryIntentActivities(android.content.Intent(a).setType(m), 0).filter { it.activityInfo.packageName == ctx.packageName }
            assertEquals("$a $m", listOf("com.rimon.smartfamily.share.ShareActivity"), l.map { it.activityInfo.name })
        }
    }

    @Test fun f2_aParentShares() {
        srv.family(); srv.kid = false; srv.me = parUid; srv.confirmed = true
        val chat = runBlocking { c.api.signIn("dana@example.com", "x"); c.settings.setUserId(parUid); c.settings.setActiveFamily("f-kid"); c.sync.syncNow().getOrThrow(); c.settings.setOnboardingDone(true)
            c.chat.ensureMyKey("f-kid", parUid); val key = c.chatCrypto.newChatKey()
            srv.put("chats", "id" to "ch1", "epoch" to 2)
            srv.put("chat_keys", "id" to "ch1|${c.chatCrypto.deviceId}|2", "family_id" to "f-kid", "chat_id" to "ch1", "user_id" to parUid, "device_id" to c.chatCrypto.deviceId, "epoch" to 2,
                "wrapped" to c.chatCrypto.seal(key, c.chatCrypto.publicKeyset(), "smartfamily-chat|ch1|2"))
            c.sync.syncNow().getOrThrow(); c.db.chats().get("ch1")!!
        }
        runBlocking { c.db.appliances().upsert(com.rimon.smartfamily.data.db.ApplianceEntity(id = "a1", familyId = "f-kid", name = "מכונת כביסה", createdBy = parUid)) }
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("home") { text("משפחת בדיקה") }
            // two photos to the chat; the connection drops once, and nothing is sent twice
            val red = picture(android.graphics.Color.RED); val blue = picture(android.graphics.Color.BLUE)
            share("image/*", null, foreign("sf_red.jpg", "image/jpeg", red), foreign("sf_blue.jpg", "image/jpeg", blue))
            wait("places") { tag("share_to_chat") }; assertTrue(tag("share_to_docs") && tag("share_to_receipt")); assertFalse(tag("share_to_calendar") || tag("share_to_appliance")); shot("60_share_photos")
            click("share_to_chat"); wait("chats") { tag("share_chat_${chat.id}") }; compose.onNodeWithTag("share_text").performScrollTo().performTextInput("תמונות מהטיול"); shell("input keyevent 111"); shot("61_share_chat")
            srv.offline = true; click("share_go"); wait("says there is no connection") { tag("share_error") }; shot("62_share_offline"); srv.offline = false
            click("share_go"); wait("sent") { !tag("share_in") }
            val sent = runBlocking { payloads(chat.id) }; assertEquals(listOf("image", "image", "text"), sent.map { it.first }); assertEquals("תמונות מהטיול", sent[2].second.text)
            shot("63_share_sent")
            // a PDF as a new warranty, encrypted, and opened again
            val pdf = "%PDF-1.4 warranty".toByteArray()
            share("application/pdf", null, foreign("sf_warranty.pdf", "application/pdf", pdf)); wait("places") { tag("share_to_docs") }; assertTrue(tag("share_to_appliance")); assertFalse(tag("share_to_receipt")); shot("64_share_pdf")
            click("share_to_docs"); wait("form") { tag("share_doc_name") }; shot("65_share_docs"); click("share_go"); wait("saved") { !tag("share_in") }
            wait("in the list") { tag("entry_file") }; shot("66_docs")
            runBlocking {
                val e = c.extras.section("f-kid", "HOME").first().single(); assertTrue("not readable by the server", e.files.startsWith("enc1:"))
                val f = Json.parseToJsonElement(c.chat.decryptNote(e.files)!!).jsonArray.single().jsonObject; val path = f["path"]!!.jsonPrimitive.content
                assertTrue(c.chat.downloadMedia(path, f["key"]!!.jsonPrimitive.content)!!.contentEquals(pdf)); assertFalse(c.api.testFiles[path]!!.contentEquals(pdf))
            }
            // the same document gets another file
            share("image/jpeg", null, foreign("sf_back.jpg", "image/jpeg", red)); wait("places") { tag("share_to_docs") }; click("share_to_docs")
            val id = runBlocking { c.extras.section("f-kid", "HOME").first().single().id }; wait("existing") { tag("share_doc_$id") }; click("share_doc_$id"); click("share_go"); wait("saved") { !tag("share_in") }
            wait("both files") { compose.onAllNodesWithTag("entry_file", useUnmergedTree = true).fetchSemanticsNodes().size == 2 }; shot("67_docs_two")
            // the manual of an appliance
            share("application/pdf", null, foreign("sf_manual.pdf", "application/pdf", pdf)); wait("places") { tag("share_to_appliance") }; click("share_to_appliance"); wait("appliances") { tag("share_apl_a1") }; click("share_apl_a1"); shot("68_share_manual"); click("share_go")
            wait("kept") { !tag("share_in") }; assertTrue(File(ctx.filesDir, "manuals/a1.pdf").readBytes().contentEquals(pdf))
            // an invitation
            val ics = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:1\r\nSUMMARY:אסיפת הורים\r\nDTSTART:20270110T170000Z\r\nDTEND:20270110T180000Z\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
            share("text/calendar", null, foreign("sf_meeting.ics", "text/calendar", ics.toByteArray())); wait("places") { tag("share_to_calendar") }; click("share_to_calendar"); wait("the event") { text("אסיפת הורים") }; shot("69_share_ics"); click("share_go")
            wait("in the calendar") { runBlocking { c.homeLife.allEventsForReminders().any { it.title == "אסיפת הורים" } } }
            // too big, and one of our own private files
            share("application/zip", null, foreign("sf_big.zip", "application/zip", ByteArray(21 * 1024 * 1024))); wait("says it is too big") { text(s(R.string.chat_too_big)) && tag("share_none") }; shot("70_share_big"); compose.onNodeWithTag("share_close").performClick(); wait("closed") { !tag("share_in") }
            share("image/jpeg", null, android.net.Uri.parse("content://${ctx.packageName}.files/manuals/a1.pdf")); wait("refused") { text(s(R.string.sh_unreadable)) }; compose.onNodeWithTag("share_close").performClick(); wait("closed") { !tag("share_in") }
            // text: a shopping list; a link has no shopping
            share("text/plain", "חלב\n2 לחם\nביצים"); wait("places") { tag("share_to_shopping") }; assertTrue(tag("share_to_parcels") && tag("share_to_chat")); shot("71_share_text"); click("share_to_shopping"); wait("items") { text("• לחם") }; shot("72_share_shopping"); click("share_go")
            wait("in the list") { runBlocking { c.db.listItems().dirty().map { it.name }.containsAll(listOf("חלב", "לחם", "ביצים")) } || srv.tables["list_items"].orEmpty().size >= 3 }
            share("text/plain", "https://example.com/recipe"); wait("places") { tag("share_to_chat") }; assertFalse(tag("share_to_shopping"))
            click("share_to_parcels"); wait("asks") { tag("share_go") }; click("share_go"); wait("not a parcel, said here") { tag("share_error") }; shot("73_share_not_parcel")
        }
    }

    /** A child's tablet: only what is open, and in the children's screens photos only, as in the chat itself. */
    @Test fun f3_aChildShares() { srv.family(); ActivityScenario.launch(MainActivity::class.java).use {
        connect(); compose.onNodeWithTag("join_enter").performScrollTo().performClick(); wait("chat") { tag("kid_chat") }
        share("image/jpeg", null, foreign("sf_kid.jpg", "image/jpeg", picture(android.graphics.Color.GREEN))); wait("only the chat") { tag("share_to_chat") }; assertFalse(tag("share_to_docs") || tag("share_to_receipt")); shot("74_share_kid"); compose.onNodeWithTag("share_close").performClick(); wait("closed") { !tag("share_in") }
        share("application/pdf", null, foreign("sf_kid.pdf", "application/pdf", "%PDF".toByteArray())); wait("nowhere") { tag("share_none") }; compose.onNodeWithTag("share_close").performClick(); wait("closed") { !tag("share_in") }
        srv.put("kid_profiles", "id" to "m-kid", "modules" to "calendar,shopping"); runBlocking { c.sync.syncTables(setOf("kid_profiles")).getOrThrow() }
        share("text/plain", "גלידה"); wait("shopping only") { tag("share_to_shopping") && !tag("share_to_chat") && !tag("share_to_parcels") }
    } }

    // ---------- 3.2.3: open, install and save what was sent ----------

    private suspend fun received(uid: String, name: String, mime: String, kind: String, bytes: ByteArray) {
        val (path, key) = c.chat.uploadMedia("f-kid", bytes)
        c.chat.send(c.db.chats().get("ch1")!!, uid, com.rimon.smartfamily.data.repo.MessagePayload(mediaKey = key, mediaMime = mime, mediaName = name), kind, mediaPath = path)
    }
    private suspend fun chatKey(uid: String) {
        srv.put("chats", "id" to "ch1", "epoch" to 2)
        srv.put("chat_keys", "id" to "ch1|${c.chatCrypto.deviceId}|2", "family_id" to "f-kid", "chat_id" to "ch1", "user_id" to uid, "device_id" to c.chatCrypto.deviceId, "epoch" to 2,
            "wrapped" to c.chatCrypto.seal(c.chatCrypto.newChatKey(), c.chatCrypto.publicKeyset(), "smartfamily-chat|ch1|2"))
        c.sync.syncNow().getOrThrow()
    }
    private fun downloads(like: String): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        ctx.contentResolver.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf("_id", "_display_name", "relative_path"), "_display_name LIKE ?", arrayOf(like), null)!!.use { q -> while (q.moveToNext()) {
            assertEquals("Download/SmartFamily/", q.getString(2)); out += q.getString(1) to ctx.contentResolver.openInputStream(android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, q.getLong(0)))!!.use { it.readBytes() } } }
        return out
    }
    private fun apk() = File(inst.context.applicationInfo.sourceDir).readBytes()
    private fun top() = shell("dumpsys activity activities").lines().filter { "ResumedActivity" in it }.joinToString()
    private fun count(t: String) = compose.onAllNodesWithTag(t, useUnmergedTree = true).fetchSemanticsNodes().size

    /** A parent: an app is installed by the phone's own installer, and every file is saved as it was sent. */
    @Test fun g1_aParentInstallsAndSaves() {
        srv.family(); srv.kid = false; srv.me = parUid; srv.confirmed = true; val app = apk()
        runBlocking { c.api.signIn("dana@example.com", "x"); c.settings.setUserId(parUid); c.settings.setActiveFamily("f-kid"); c.sync.syncNow().getOrThrow(); c.settings.setOnboardingDone(true)
            c.chat.ensureMyKey("f-kid", parUid); chatKey(parUid); received(parUid, "sf_game.apk", "application/octet-stream", "file", app) }
        shell("appops set ${ctx.packageName} REQUEST_INSTALL_PACKAGES deny")
        ActivityScenario.launch(MainActivity::class.java).use {
            wait("home") { text("משפחת בדיקה") }; MainActivity.pendingRoute.value = "chat/ch1"; wait("the file") { tag("file_open") }; shot("80_apk")
            // no connection: said, and "try again" works
            srv.offline = true; compose.onNodeWithTag("file_save").performClick(); wait("says why") { text(s(R.string.fl_offline)) && tag("file_again") }; shot("81_offline"); srv.offline = false
            compose.onNodeWithTag("file_again").performClick(); wait("saved") { tag("file_saved") }; shot("82_saved")
            val d = downloads("sf_game%"); assertEquals(1, d.size); assertTrue("the same file", d[0].first.endsWith(".apk") && d[0].second.contentEquals(app))
            compose.onNodeWithTag("file_open").performClick(); wait("asks to allow") { text(s(R.string.fl_allow_go)) }; shot("83_allow")
            compose.onNodeWithText(s(R.string.cancel)).performClick(); shell("appops set ${ctx.packageName} REQUEST_INSTALL_PACKAGES allow")
            compose.onNodeWithTag("file_open").performClick()
            val end = System.currentTimeMillis() + 15_000; while (System.currentTimeMillis() < end && "packageinstaller" !in top()) Thread.sleep(300)
            assertTrue("the installer opened: " + top(), "packageinstaller" in top()); Thread.sleep(1500); shot("84_installer")
            shell("input keyevent 4"); Thread.sleep(1500)
        }   // the permission stays: taking it back closes the app, and the test with it
    }

    /** A child: apps are closed, also under another name; pictures are saved; the parents' switch opens it. */
    @Test fun g2_aChildNeedsTheSwitch() { srv.family(); ActivityScenario.launch(MainActivity::class.java).use {
        connect(); compose.onNodeWithTag("join_enter").performScrollTo().performClick(); wait("chat") { tag("kid_chat") }
        runBlocking { c.chat.ensureMyKey("f-kid", kidUid); chatKey(kidUid); received(kidUid, "sf_photo.jpg", "image/jpeg", "image", picture(android.graphics.Color.RED)) }
        compose.onNodeWithTag("kid_chat").performClick(); wait("inside") { tag("kid_chat_input") }
        wait("the picture") { count("file_save") == 1 }; compose.onNodeWithTag("file_save").performClick(); wait("saved") { tag("file_saved") }; assertEquals(1, downloads("sf_photo%").size); shot("85_kid_photo")
        runBlocking { received(kidUid, "sf_kidgame.apk", "application/vnd.android.package-archive", "file", apk()) }
        wait("the app") { count("file_open") == 1 }; compose.onNodeWithTag("file_open").performClick(); wait("closed") { text(s(R.string.fl_apps_closed)) }; shot("86_kid_closed")
        runBlocking { received(kidUid, "sf_notes.zip", "application/zip", "file", apk()) }
        wait("the renamed one") { count("file_open") == 2 }; compose.onAllNodesWithTag("file_save").onLast().performClick()
        wait("closed too") { compose.onAllNodesWithText(s(R.string.fl_apps_closed)).fetchSemanticsNodes().size == 2 }; assertTrue(downloads("sf_kidgame%").isEmpty() && downloads("sf_notes%").isEmpty())
        srv.put("kid_profiles", "id" to "m-kid", "installs" to true); runBlocking { c.sync.syncTables(setOf("kid_profiles")).getOrThrow() }
        wait("open now") { runBlocking { c.db.kidProfiles().get("m-kid")!!.installs } }; Thread.sleep(500)
        compose.onAllNodesWithTag("file_save").onLast().performClick(); wait("saved") { downloads("sf_notes%").size == 1 }; shot("87_kid_open")
    } }

    /** The phones synced without a stop: sharing the chat keys asked for a sync even when no key was added. */
    @Test fun e1_sharingKeysAsksForNothing() = runBlocking {
        var asked = 0
        val repo = ChatRepository(c.db, c.chatCrypto, c.api) { asked++ }
        repo.ensureMyKey("f-x", "u1"); val chat: ChatEntity = repo.createChat("f-x", "u1", "GROUP", "x", listOf("u1"))
        asked = 0; repeat(5) { repo.shareKeys(chat) }
        assertEquals("syncs asked for with nothing to send", 0, asked)
        c.db.userKeys().upsert(com.rimon.smartfamily.data.db.UserKeyEntity(id = "d2|f-x", familyId = "f-x", userId = "u1", deviceId = "d2", publicKeyset = c.chatCrypto.publicKeyset(), fingerprint = "f"))
        repo.shareKeys(chat); assertEquals("a new device gets its key", 1, asked); repo.shareKeys(chat); assertEquals(1, asked)
    }
}

private suspend fun com.rimon.smartfamily.data.db.AppDatabase.shoppingEmpty() = lists().all().isEmpty() && listItems().dirty().isEmpty()
