package com.midknightltd.signedfirst.data

import com.midknightltd.signedfirst.debug.DebugWorld
import com.midknightltd.signedfirst.logic.TestShared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// "Do not ask again" per feature (spec 16 C2, lines 1683-1686: the standing consent ticked on the sheet once for that
// feature; line 3803: one box on the sheet; line 3981: the preferences hold scope_draft, second_reader, clause_cards and
// job_summary). The on device only features never get it. The kit's default is no, so the app declares the four.
@RunWith(RobolectricTestRunner::class)
class RememberFourTest {
    @Test fun theFourCloudFeaturesMayBeRememberedTheDeviceOnesMayNot() {
        TestShared.install()
        val core = DebugWorld(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)).core
        for (f in listOf(Features.SCOPE_DRAFT, Features.SECOND_READER, Features.CLAUSE_CARDS, Features.JOB_SUMMARY)) assertTrue(core.whatGoesUp.canRemember(f), f)
        for (f in listOf(Features.CLIENT_LINE, Features.CLIENT_SUMMARY)) assertFalse(core.whatGoesUp.canRemember(f), f)
    }
}
