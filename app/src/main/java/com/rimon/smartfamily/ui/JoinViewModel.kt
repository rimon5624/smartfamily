package com.rimon.smartfamily.ui

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rimon.smartfamily.R
import com.rimon.smartfamily.SmartFamilyApp
import com.rimon.smartfamily.sync.SupabaseException
import com.rimon.smartfamily.sync.SyncScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

/** Where the joining stands. Every stage is shown on the screen, so it never looks stuck. */
enum class JoinStage { FORM, CONFIRM_EMAIL, CODE, WAITING, DECLINED, DONE }

data class JoinState(
    val stage: JoinStage = JoinStage.FORM,
    val child: Boolean = false,
    /** The steps of this path and the one that runs now (or failed). -1: nothing was started. */
    val steps: List<Int> = emptyList(),
    val step: Int = -1,
    val busy: Boolean = false,
    @StringRes val error: Int? = null,
    @StringRes val note: Int? = null,
    val email: String = "",
    val family: String = "",
    val name: String = "",
    val resendAt: Long = 0,
)

/** 3.2: joining a family — a child's tablet with a parent's code, or an adult with an account — one visible step at a time. */
class JoinViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as SmartFamilyApp).container
    private val _state = MutableStateFlow(JoinState())
    val state = _state.asStateFlow()
    private var password = ""
    private var myName = ""
    private var waiting: Job? = null
    private var again: (() -> Unit)? = null

    private fun set(f: (JoinState) -> JoinState) { _state.value = f(_state.value) }
    private fun step(n: Int) = set { it.copy(step = n) }

    private fun run(retry: () -> Unit, block: suspend () -> Unit) {
        if (_state.value.busy) return
        again = retry
        viewModelScope.launch {
            set { it.copy(busy = true, error = null, note = null) }
            try { block() } catch (e: Exception) { set { it.copy(error = explain(e)) } }
            finally { set { it.copy(busy = false) } }
        }
    }
    fun retry() { again?.invoke() }

    /** Continues what was started before the app was closed. */
    fun resume(child: Boolean, name: String) {
        if (name.isNotBlank()) myName = name.trim()
        viewModelScope.launch {
            val s = c.settings.current()
            when {
                child && s.childDevice && c.api.isSignedIn -> { set { JoinState(child = true, steps = CHILD, step = 2, name = it.name) }; loadChild() }
                child -> if (!_state.value.child) _state.value = JoinState(child = true, steps = CHILD)
                _state.value.child -> _state.value = JoinState(steps = ADULT)
                _state.value.stage != JoinStage.FORM -> Unit
                c.api.isSignedIn && !s.childDevice -> where()
                s.pendingEmail.isNotBlank() -> set { it.copy(steps = ADULT, stage = JoinStage.CONFIRM_EMAIL, step = 0, email = s.pendingEmail) }
                else -> set { it.copy(steps = ADULT) }
            }
        }
    }

    // ---------- a child's tablet ----------

    fun connectChild(raw: String): Unit = run({ connectChild(raw) }) {
        val code = raw.trim().removePrefix(CHILD_QR).filter { it.isLetterOrDigit() }.uppercase()
        if (raw.trim().startsWith(JOIN_QR)) { set { it.copy(error = R.string.jn_err_adult_code) }; return@run }
        step(0)
        val link = c.api.linkChildDevice(code)
        again = { loadChild() }   // the code was used: from here on a retry only loads
        step(1)
        c.settings.setUserId(link.session.user?.id.orEmpty())
        c.settings.setChildDevice(true)
        c.settings.setActiveFamily(link.familyId)
        set { it.copy(name = link.name) }
        loadNow()
    }

    private fun loadChild() { run({ loadChild() }) { loadNow() } }
    private suspend fun loadNow() {
        step(2)
        c.sync.syncNow().getOrThrow()
        if (!c.api.isSignedIn) { set { JoinState(child = true, steps = CHILD, error = R.string.jn_err_disconnected) }; return }
        val me = c.settings.current().userId
        val m = c.db.members().all().firstOrNull { it.userId == me && it.deletedAt == null }
        val family = m?.let { c.db.families().get(it.familyId)?.name }.orEmpty()
        SyncScheduler.schedulePeriodic(getApplication())
        set { it.copy(stage = JoinStage.DONE, step = CHILD.size, name = m?.displayName ?: it.name, family = family) }
    }

    // ---------- an adult with an account ----------

    fun signIn(email: String, pass: String): Unit = run({ signIn(email, pass) }) {
        step(0); password = pass
        val s = try { c.api.signIn(email.trim(), pass) } catch (e: SupabaseException) {
            if (e.reason == "email_not_confirmed" || e.message.orEmpty().contains("not confirmed", true)) {
                c.settings.setPendingEmail(email.trim())
                set { it.copy(stage = JoinStage.CONFIRM_EMAIL, email = email.trim(), note = if (it.stage == JoinStage.CONFIRM_EMAIL) R.string.jn_not_yet else null) }
                return@run
            }
            throw e
        }
        signedIn(s.user?.id, email.trim())
    }

    fun signUp(email: String, pass: String): Unit = run({ signUp(email, pass) }) {
        step(0); password = pass
        val (s, known) = c.api.signUpState(email.trim(), pass)
        when {
            s != null -> signedIn(s.user?.id, email.trim())
            known -> set { it.copy(error = R.string.jn_err_known) }
            else -> {
                c.settings.setPendingEmail(email.trim())
                set { it.copy(stage = JoinStage.CONFIRM_EMAIL, email = email.trim(), resendAt = System.currentTimeMillis() + 60_000) }
            }
        }
    }

    val canCheckEmail: Boolean get() = password.isNotEmpty()
    /** After the link in the email was opened ("I confirmed", or on coming back to the app). */
    fun checkEmail() { if (password.isNotEmpty()) signIn(_state.value.email, password) else editEmail() }
    fun resend(): Unit = run({ resend() }) {
        c.api.resendConfirmation(_state.value.email)
        set { it.copy(resendAt = System.currentTimeMillis() + 60_000, note = R.string.jn_resent) }
    }
    fun editEmail() { viewModelScope.launch { c.settings.setPendingEmail("") }; set { it.copy(stage = JoinStage.FORM, step = -1, error = null, note = null) } }

    private suspend fun signedIn(uid: String?, email: String) {
        c.settings.setPendingEmail("")
        if (uid != null) c.families.adoptAccountId(uid)
        c.settings.setAccountEmail(email)
        c.families.setDisplayName(myName.ifBlank { email.substringBefore('@') })
        c.sync.syncNow()
        SyncScheduler.schedulePeriodic(getApplication())
        place()
    }

    private fun where() { run({ where() }) { place() } }
    /** Asks the server: no family yet (a code is needed), waiting for approval, or already in. */
    private suspend fun place() {
        val f = c.api.myAccess().families
        val inside = f.firstOrNull { it.state == "ACTIVE" }; val pending = f.firstOrNull { it.state == "PENDING" }
        when {
            inside != null -> finish(inside.familyId, inside.family)
            pending != null -> startWaiting(pending.familyId, pending.family)
            else -> set { it.copy(stage = JoinStage.CODE, step = 1, steps = ADULT) }
        }
    }

    fun sendCode(raw: String): Unit = run({ sendCode(raw) }) {
        if (raw.trim().startsWith(CHILD_QR)) { set { it.copy(error = R.string.jn_err_child_code) }; return@run }
        step(1)
        val code = raw.trim().removePrefix(JOIN_QR).filter { it.isLetterOrDigit() }.uppercase()
        c.sync.joinWithCode(code, myName).getOrThrow()
        place()
    }

    private fun startWaiting(familyId: String, family: String) {
        set { it.copy(stage = JoinStage.WAITING, step = 2, steps = ADULT, family = family, error = null) }
        waiting?.cancel()
        waiting = viewModelScope.launch {
            while (true) {
                delay(5_000)
                val f = runCatching { c.api.myAccess().families.firstOrNull { it.familyId == familyId } }.getOrNull() ?: continue
                if (f.state == "ACTIVE") { runCatching { finish(familyId, family) }.onFailure { e -> set { it.copy(error = explain(e)) } }; break }
                if (f.state == "GONE") { set { it.copy(stage = JoinStage.DECLINED) }; break }
            }
        }
    }
    fun newCode() { waiting?.cancel(); set { it.copy(stage = JoinStage.CODE, step = 1, error = null) } }

    private suspend fun finish(familyId: String, family: String) {
        step(3)
        c.sync.syncNow().getOrThrow()
        c.settings.setActiveFamily(familyId)
        set { it.copy(stage = JoinStage.DONE, step = ADULT.size, family = family, name = myName) }
    }

    /** Opens the app itself. */
    fun enter() = viewModelScope.launch { c.settings.setOnboardingDone(true); SyncScheduler.requestSoon(getApplication()) }

    private fun explain(e: Throwable): Int {
        val m = e.message.orEmpty()
        return when {
            e is SupabaseException -> when {
                e.reason == "not_found" -> R.string.jn_err_code
                e.reason == "expired" || m.contains("has expired") || m.contains("already used") -> R.string.jn_err_expired
                e.reason == "too_many" || e.code == 429 || e.reason.contains("rate_limit") -> R.string.jn_err_many
                e.reason == "has_account" -> R.string.jn_err_has_account
                e.reason == "not_child" -> R.string.jn_err_not_child
                e.reason == "invalid_credentials" || m.contains("Invalid login", true) -> R.string.jn_err_login
                e.reason == "weak_password" -> R.string.jn_err_weak
                e.reason == "email_address_invalid" || e.reason == "validation_failed" -> R.string.jn_err_email
                e.reason == "user_already_exists" -> R.string.jn_err_known
                else -> R.string.jn_err_server
            }
            m.contains("Too many wrong codes") -> R.string.jn_err_many
            m.contains("Invite code not found") -> R.string.jn_err_code
            e is IOException -> R.string.jn_err_offline
            else -> R.string.jn_err_server
        }
    }

    companion object {
        const val CHILD_QR = "smartfamily:child:"
        const val JOIN_QR = "smartfamily:join:"
        val CHILD = listOf(R.string.jn_step_code, R.string.jn_step_profile, R.string.jn_step_load)
        val ADULT = listOf(R.string.jn_step_account, R.string.jn_step_request, R.string.jn_step_approval, R.string.jn_step_load)
    }
}
