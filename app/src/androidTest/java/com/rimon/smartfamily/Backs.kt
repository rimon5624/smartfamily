package com.rimon.smartfamily

import androidx.test.platform.app.InstrumentationRegistry

/** Waits until the open dialog's window has the focus (a key pressed before that goes to the screen behind it), then presses Back. */
fun backOnDialog() {
    val inst = InstrumentationRegistry.getInstrumentation()
    val until = System.currentTimeMillis() + 10_000
    fun windows(): List<Pair<String, Boolean>> {
        var l = emptyList<Pair<String, Boolean>>()
        inst.runOnMainSync { l = android.view.inspector.WindowInspector.getGlobalWindowViews().filter { it.isShown }.map { it.javaClass.simpleName + it.width + "x" + it.height to it.hasWindowFocus() } }
        return l
    }
    while (windows().let { it.size < 2 || !it.last().second }) {
        check(System.currentTimeMillis() < until) { "the dialog's window has no focus: ${windows()}" }
        Thread.sleep(200)
    }
    inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
}
