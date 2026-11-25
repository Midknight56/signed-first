package com.midknightltd.signedfirst.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import com.midknightltd.signedfirst.data.SigningSession
import org.json.JSONArray
import org.json.JSONObject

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

// ---- Saved across a configuration change ----
// A font size change recreates the activity. The stack is saved as text and restored, so the person stays on the screen
// they were on. A signing session cannot be rebuilt, so the Sign screen comes back as its price card.

private fun JSONArray.opt0(i: Int): String? = if (isNull(i)) null else getString(i)

internal fun ScreenDest.toJson(): JSONArray = when (this) {
    ScreenDest.Tour -> JSONArray().put("Tour")
    is ScreenDest.Setup -> JSONArray().put("Setup").put(fromSettings)
    is ScreenDest.ModelGate -> JSONArray().put("ModelGate").put(returnTo?.toJson() ?: JSONObject.NULL)
    ScreenDest.Home -> JSONArray().put("Home")
    is ScreenDest.JobEdit -> JSONArray().put("JobEdit").put(jobId ?: JSONObject.NULL).put(thenAsk)
    is ScreenDest.JobLedger -> JSONArray().put("JobLedger").put(jobId)
    is ScreenDest.Ask -> JSONArray().put("Ask").put(jobId).put(prefill)
    is ScreenDest.PriceCard -> JSONArray().put("PriceCard").put(orderId)
    is ScreenDest.LineEdit -> JSONArray().put("LineEdit").put(orderId).put(lineId ?: JSONObject.NULL)
    is ScreenDest.Sign -> JSONArray().put("PriceCard").put(session.orderId)
    is ScreenDest.Signed -> JSONArray().put("Signed").put(orderId)
    is ScreenDest.SignedExtra -> JSONArray().put("SignedExtra").put(orderId)
    ScreenDest.PriceBook -> JSONArray().put("PriceBook")
    is ScreenDest.PriceItemEdit -> JSONArray().put("PriceItemEdit").put(itemId ?: JSONObject.NULL)
    ScreenDest.RateCard -> JSONArray().put("RateCard")
    ScreenDest.ContractClause -> JSONArray().put("ContractClause")
    ScreenDest.Settings -> JSONArray().put("Settings")
    ScreenDest.Models -> JSONArray().put("Models")
    ScreenDest.AccountScreen -> JSONArray().put("AccountScreen")
    ScreenDest.WhatGoesUp -> JSONArray().put("WhatGoesUp")
    ScreenDest.LedgerScreen -> JSONArray().put("LedgerScreen")
    ScreenDest.DeleteMyDataScreen -> JSONArray().put("DeleteMyDataScreen")
    ScreenDest.About -> JSONArray().put("About")
}

internal fun destFromJson(a: JSONArray): ScreenDest? = when (a.getString(0)) {
    "Tour" -> ScreenDest.Tour
    "Setup" -> ScreenDest.Setup(a.getBoolean(1))
    "ModelGate" -> ScreenDest.ModelGate(if (a.isNull(1)) null else destFromJson(a.getJSONArray(1)))
    "Home" -> ScreenDest.Home
    "JobEdit" -> ScreenDest.JobEdit(a.opt0(1), a.getBoolean(2))
    "JobLedger" -> ScreenDest.JobLedger(a.getString(1))
    "Ask" -> ScreenDest.Ask(a.getString(1), a.getString(2))
    "PriceCard" -> ScreenDest.PriceCard(a.getString(1))
    "LineEdit" -> ScreenDest.LineEdit(a.getString(1), a.opt0(2))
    "Signed" -> ScreenDest.Signed(a.getString(1))
    "SignedExtra" -> ScreenDest.SignedExtra(a.getString(1))
    "PriceBook" -> ScreenDest.PriceBook
    "PriceItemEdit" -> ScreenDest.PriceItemEdit(a.opt0(1))
    "RateCard" -> ScreenDest.RateCard
    "ContractClause" -> ScreenDest.ContractClause
    "Settings" -> ScreenDest.Settings
    "Models" -> ScreenDest.Models
    "AccountScreen" -> ScreenDest.AccountScreen
    "WhatGoesUp" -> ScreenDest.WhatGoesUp
    "LedgerScreen" -> ScreenDest.LedgerScreen
    "DeleteMyDataScreen" -> ScreenDest.DeleteMyDataScreen
    "About" -> ScreenDest.About
    else -> null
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

    /** The stack and the tab as text, for the saved state of the activity. */
    fun save(): String = JSONObject()
        .put("tab", currentTab.name)
        .put("stack", JSONArray().also { all -> stack.forEach { all.put(it.toJson()) } })
        .toString()

    companion object {
        /** Keeps the screens across a configuration change; a stack that cannot be read starts over (null). */
        val Saver: Saver<Navigator, String> = Saver(
            save = { it.save() },
            restore = { text ->
                runCatching {
                    val root = JSONObject(text)
                    val all = root.getJSONArray("stack")
                    val dests = (0 until all.length()).mapNotNull { destFromJson(all.getJSONArray(it)) }
                    if (dests.isEmpty()) null
                    else Navigator(dests.first()).also { n ->
                        dests.drop(1).forEach { n.navigate(it) }
                        n.currentTab = runCatching { Tab.valueOf(root.getString("tab")) }.getOrDefault(Tab.HOME)
                    }
                }.getOrNull()
            },
        )
    }
}
