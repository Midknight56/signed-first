package com.midknightltd.signedfirst

import android.app.Application
import com.midknightltd.signedfirst.logic.Shared

class SignedFirstApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Shared.reader = { path -> assets.open("shared/$path").use { it.readBytes().toString(Charsets.UTF_8) } }
    }
}
