package com.midknightltd.signedfirst.ui

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** A phone's own bars for a screen test: a 24 dp status bar, a 48 dp navigation bar and, when asked, a keyboard. */
object SystemBars {
    fun show(rule: ComposeContentTestRule, view: View, keyboardDp: Float = 0f) {
        val d = view.resources.displayMetrics.density
        rule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (24 * d).toInt(), 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (48 * d).toInt()))
            if (keyboardDp > 0f) insets.setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (keyboardDp * d).toInt())).setVisible(WindowInsetsCompat.Type.ime(), true)
            ViewCompat.dispatchApplyWindowInsets(view.rootView.findViewById<ViewGroup>(android.R.id.content), insets.build())
        }
        rule.waitForIdle()
    }
}
