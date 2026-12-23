package com.rimon.smartfamily.ui

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * 2.5: "Undo" after deleting or marking something. A view model offers the way back; the main screen shows a
 * short message with an Undo button and runs it when tapped (then syncs).
 */
object Undo {
    data class Offer(val message: Int, val action: Int, val undo: suspend () -> Unit)
    private val _offers = MutableSharedFlow<Offer>(extraBufferCapacity = 4)
    val offers: SharedFlow<Offer> = _offers
    /** [action] = the text of the button ("Undo" unless said otherwise). */
    fun offer(message: Int, action: Int = com.rimon.smartfamily.R.string.undo, undo: suspend () -> Unit) { _offers.tryEmit(Offer(message, action, undo)) }
}
