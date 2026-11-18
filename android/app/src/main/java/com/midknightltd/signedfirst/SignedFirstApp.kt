package com.midknightltd.signedfirst

import android.app.Application
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.logic.Shared
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class SignedFirstApp : Application() {
    /** Lives as long as the app, so a sync or a queued call is not cut off when the screen turns. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var core: Core? = null

    override fun onCreate() {
        super.onCreate()
        Shared.reader = { path -> assets.open("shared/$path").use { it.readBytes().toString(Charsets.UTF_8) } }
    }
}
