package com.midknightltd.signedfirst.ui

import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertTrue

/**
 * The files the app reads at run time are in the APK's assets, where a phone reads them (tests read shared/ from
 * disk, so a file left out of the APK passes every other test). The ready workspace and the starter price book are
 * product data, not test data: web bundles both (web/src/app/db.ts).
 */
@RunWith(RobolectricTestRunner::class)
class AppAssetsTest {
    @Test fun theReadyWorkspaceAndTheStarterBookShipInTheApk() {
        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        for (path in listOf("shared/fixtures/workspace.w1.json", "shared/fixtures/starter-book.json")) {
            val text = runCatching { assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
            assertTrue(text != null && text.trimStart().startsWith("{"), "$path is in the APK")
        }
    }

    @Test fun testFixturesStayOutOfTheApk() {
        val assets = ApplicationProvider.getApplicationContext<android.content.Context>().assets
        val shipped = assets.list("shared/fixtures")?.toSet().orEmpty()
        assertTrue(shipped == setOf("workspace.w1.json", "starter-book.json"), "only product data ships: $shipped")
    }
}
