package com.midknightltd.signedfirst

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
import java.io.File
import java.util.UUID
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val core = DebugHook.core(this, lifecycleScope) ?: realCore()
        setContent {
            SignedApp(core = core)
        }
    }

    private fun realCore(): Core {
        val app = application as SignedFirstApp
        return app.core ?: run {
            val defaults: Map<String, Any> = buildMap {
                Shared.json("rules/models.allow.json")["defaults"]?.jsonObject?.forEach { (k, v) -> put(k, v.jsonPrimitive.content) }
                put("cloud_enabled", "false")
            }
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
                    configValue = { kit.configValue(it) },
                    refreshConfig = { kit.refreshConfig() },
                    ledgerStore = FileLedgerStore(File(local, "local/ledger.json")),
                    jobStore = FileJobStore(File(local, "local/jobs.json")),
                    clock = Clock.SYSTEM,
                    deviceId = deviceId,
                    today = { Dates.today() },
                    scope = app.scope,
                ),
            ).also { app.core = it }
        }
    }
}
