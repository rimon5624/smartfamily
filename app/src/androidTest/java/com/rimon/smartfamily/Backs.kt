package com.rimon.smartfamily

import androidx.test.platform.app.InstrumentationRegistry

/** Waits until the dialog that shows [text] is the active window (a key pressed before that goes to the screen behind it), then presses Back. */
fun backOnDialog(text: String) {
    val inst = InstrumentationRegistry.getInstrumentation()
    val until = System.currentTimeMillis() + 10_000
    while (inst.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(text).isNullOrEmpty()) {
        check(System.currentTimeMillis() < until) { "the dialog never became the active window: $text" }
        Thread.sleep(200)
    }
    Thread.sleep(300)
    inst.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
}
