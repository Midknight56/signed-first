package com.midknightltd.signedfirst.ui

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// Every screen the app can show is saved as text and rebuilt the same, with the screen under it kept.
@RunWith(RobolectricTestRunner::class)
class NavSaverTest {
    @Test fun everyScreenIsSavedAndRebuilt() {
        val all = listOf<ScreenDest>(
            ScreenDest.Tour, ScreenDest.Setup(true), ScreenDest.ModelGate(ScreenDest.Home), ScreenDest.Home,
            ScreenDest.JobEdit("j1", true), ScreenDest.JobEdit(null, false), ScreenDest.JobLedger("j1"), ScreenDest.Ask("j1", "two lights"),
            ScreenDest.PriceCard("o1"), ScreenDest.LineEdit("o1", "l1"), ScreenDest.LineEdit("o1", null), ScreenDest.Signed("o1"),
            ScreenDest.SignedExtra("o1"), ScreenDest.PriceBook, ScreenDest.PriceItemEdit("i1"), ScreenDest.PriceItemEdit(null),
            ScreenDest.RateCard, ScreenDest.ContractClause, ScreenDest.Settings, ScreenDest.Models, ScreenDest.AccountScreen,
            ScreenDest.WhatGoesUp, ScreenDest.LedgerScreen, ScreenDest.DeleteMyDataScreen, ScreenDest.About,
        )
        for (dest in all) {
            val nav = Navigator(ScreenDest.Home).also { it.navigate(dest) }
            val back = Navigator.Saver.restore(nav.save())
            assertTrue(back != null, "$dest was not rebuilt")
            assertEquals(dest, back.current)
            assertTrue(back.canGoBack, "$dest lost the screen under it")
        }
    }
}
