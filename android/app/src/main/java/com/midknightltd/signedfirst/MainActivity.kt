package com.midknightltd.signedfirst

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.midknightltd.hybridkit.ai.FirebaseEngine
import com.midknightltd.hybridkit.base.AndroidSignal
import com.midknightltd.hybridkit.base.KitFirebase
import com.midknightltd.hybridkit.core.Clock
import com.midknightltd.hybridkit.core.PrefsKeyValueStore
import com.midknightltd.hybridkit.gate.FirebaseDeviceControl
import com.midknightltd.hybridkit.ledger.FileLedgerStore
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.Dates
import com.midknightltd.signedfirst.data.Env
import com.midknightltd.signedfirst.data.FileJobStore
import com.midknightltd.signedfirst.data.FileStore
import com.midknightltd.signedfirst.data.FirestoreAccount
import com.midknightltd.signedfirst.debug.DebugHook
import com.midknightltd.signedfirst.logic.Shared
import com.midknightltd.signedfirst.ui.SignedApp
import com.midknightltd.signedfirst.ui.Tokens
import com.google.firebase.appcheck.appCheck
import java.io.File
import kotlinx.coroutines.tasks.await
import java.util.UUID
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The palette follows the phone's light or dark setting. A change recreates the activity, so this runs again.
        Tokens.dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val core = DebugHook.core(this, lifecycleScope) ?: realCore()
        setContent {
            SignedApp(core = core)
        }
    }

    private fun realCore(): Core {
        val app = application as SignedFirstApp
        return app.core ?: run {
            val defaults: Map<String, Any> = com.midknightltd.signedfirst.data.remoteDefaults()
            val kit = KitFirebase(applicationContext, BuildConfig.DEBUG, defaults).also { it.start() }
            val engine = FirebaseEngine()
            val prefs = PrefsKeyValueStore(applicationContext)
            val deviceId = prefs.getString("device.id") ?: UUID.randomUUID().toString().also { prefs.putString("device.id", it) }
            val local = noBackupFilesDir
            Core(
                Env(
                    store = FileStore(local),
                    account = FirestoreAccount(kit),
                    engine = engine,
                    deviceControl = FirebaseDeviceControl(engine),
                    prefs = prefs,
                    signal = AndroidSignal(applicationContext),
                    fontBytes = { applicationContext.assets.open("fonts/Barlow-Regular.ttf").use { it.readBytes() } },
                    configValue = { kit.configValue(it) },
                    refreshConfig = { kit.refreshConfig() },
                    forceRefreshConfig = {
                        try {
                            kit.remoteConfig.fetch(0L).await()
                            kit.remoteConfig.activate().await()
                            true
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            false
                        }
                    },
                    ledgerStore = FileLedgerStore(File(local, "local/ledger.json")),
                    jobStore = FileJobStore(File(local, "local/jobs.json")),
                    clock = Clock.SYSTEM,
                    deviceId = deviceId,
                    today = { Dates.today() },
                    scope = app.scope,
                    wipeDevice = { com.midknightltd.signedfirst.data.androidWipeDevice(applicationContext) },
                    localCache = kit,
                    // V48: after an App Check or sign in refusal, a fresh App Check token and the sign in, then one more try.
                    refreshAuth = {
                        runCatching { com.google.firebase.Firebase.appCheck.getAppCheckToken(true).await() }
                        kit.ensureSignedIn(online = true)
                    },
                ),
            ).also { app.core = it }
        }
    }
}
