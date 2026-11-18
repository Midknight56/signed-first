package com.midknightltd.signedfirst.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.midknightltd.signedfirst.data.savePrefs
import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Models, "Use the cloud" (spec 3.18, web more.tsx toggle): turning it on with no Yes yet asks 18 or older first. No
 * leaves it off; Yes turns it on and is kept.
 */
@RunWith(RobolectricTestRunner::class)
class ModelsAgeTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() {
        TestShared.install()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xxhdpi")
    }

    @Test fun turningTheCloudOnAsksFirstNoKeepsItOffYesTurnsItOn() {
        val w = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Main), adult = null)
        w.core.savePrefs(w.core.workspace.value.preferences!!.copy(useCloud = false))
        rule.setContent { ModelsScreen(w.core, onBack = {}) }
        rule.waitForIdle()

        rule.onNodeWithTag("switch:useCloud").performScrollTo().performClick()
        rule.waitForIdle()
        assertNotNull(w.core.ageAsk.value, "the age question is up").complete(false)
        rule.waitForIdle()
        assertFalse(w.core.workspace.value.preferences!!.useCloud, "No leaves the cloud off")
        assertNull(w.core.workspace.value.preferences!!.adultConfirmed)

        rule.onNodeWithTag("switch:useCloud").performScrollTo().performClick()
        rule.waitForIdle()
        assertNotNull(w.core.ageAsk.value).complete(true)
        rule.waitForIdle()
        assertTrue(w.core.workspace.value.preferences!!.useCloud)
        assertEquals(true, w.core.workspace.value.preferences!!.adultConfirmed)
    }
}
