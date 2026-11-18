package com.midknightltd.hybridkit.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Whether the phone has a network right now. */
interface SignalSource {
    val online: StateFlow<Boolean>
}

/** A signal that tests and the fake model set by hand. */
class FixedSignal(online: Boolean = true) : SignalSource {
    override val online = MutableStateFlow(online)
    fun set(value: Boolean) { online.value = value }
}
