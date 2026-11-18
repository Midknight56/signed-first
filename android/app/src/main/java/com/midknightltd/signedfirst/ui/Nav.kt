package com.midknightltd.signedfirst.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.midknightltd.signedfirst.data.SigningSession

enum class Tab { HOME, BOOK, LEDGER, SETTINGS }

sealed interface ScreenDest {
    // 3.1, 3.2, 3.3 Onboarding
    data object Tour : ScreenDest
    data class Setup(val fromSettings: Boolean = false) : ScreenDest
    data class ModelGate(val returnTo: ScreenDest? = null) : ScreenDest

    // 3.4, 3.5, 3.6, 3.7 Home & Jobs
    data object Home : ScreenDest
    data class JobEdit(val jobId: String? = null, val thenAsk: Boolean = false) : ScreenDest
    data class JobLedger(val jobId: String) : ScreenDest
    data class Ask(val jobId: String, val prefill: String = "") : ScreenDest

    // 3.8, 3.9 Orders & Drafting
    data class PriceCard(val orderId: String) : ScreenDest
    data class LineEdit(val orderId: String, val lineId: String?) : ScreenDest

    // 3.10, 3.11, 3.12 Signing & Extras
    data class Sign(val session: SigningSession) : ScreenDest
    data class Signed(val orderId: String) : ScreenDest
    data class SignedExtra(val orderId: String) : ScreenDest

    // 3.13, 3.14, 3.15, 3.16 Price Book & Clauses
    data object PriceBook : ScreenDest
    data class PriceItemEdit(val itemId: String?) : ScreenDest
    data object RateCard : ScreenDest
    data object ContractClause : ScreenDest

    // 3.17, 3.18, 3.19, 3.20, 3.21, 3.22, 3.23 Settings & Support
    data object Settings : ScreenDest
    data object Models : ScreenDest
    data object AccountScreen : ScreenDest
    data object WhatGoesUp : ScreenDest
    data object LedgerScreen : ScreenDest
    data object DeleteMyDataScreen : ScreenDest
    data object About : ScreenDest
}

class Navigator(initial: ScreenDest = ScreenDest.Home) {
    private val stack = mutableStateListOf<ScreenDest>(initial)
    var currentTab by mutableStateOf(Tab.HOME)

    val current: ScreenDest get() = stack.lastOrNull() ?: ScreenDest.Home
    val canGoBack: Boolean get() = stack.size > 1

    fun navigate(dest: ScreenDest) {
        stack.add(dest)
    }

    fun replace(dest: ScreenDest) {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        stack.add(dest)
    }

    fun goBack(): Boolean {
        if (stack.size > 1) {
            stack.removeAt(stack.lastIndex)
            return true
        }
        return false
    }

    /**
     * Where the system Back goes: the screen before this one; with none, the Home tab; on Home and the first run
     * screens null, so the system closes the app as on any Android app.
     */
    val systemBackTarget: ScreenDest?
        get() = when {
            stack.size > 1 -> stack[stack.lastIndex - 1]
            current is ScreenDest.Home || current is ScreenDest.Tour || current is ScreenDest.ModelGate -> null
            current is ScreenDest.Setup && !(current as ScreenDest.Setup).fromSettings -> null
            else -> ScreenDest.Home
        }

    /** The system Back. True when the app took it. */
    fun systemBack(): Boolean {
        if (goBack()) return true
        if (systemBackTarget == null) return false
        switchTab(Tab.HOME)
        return true
    }

    fun switchTab(tab: Tab) {
        currentTab = tab
        stack.clear()
        val dest = when (tab) {
            Tab.HOME -> ScreenDest.Home
            Tab.BOOK -> ScreenDest.PriceBook
            Tab.LEDGER -> ScreenDest.LedgerScreen
            Tab.SETTINGS -> ScreenDest.Settings
        }
        stack.add(dest)
    }

    fun resetTo(dest: ScreenDest) {
        stack.clear()
        stack.add(dest)
    }
}
