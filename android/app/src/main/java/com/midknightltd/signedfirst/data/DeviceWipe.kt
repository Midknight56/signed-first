package com.midknightltd.signedfirst.data

import android.content.Context
import java.io.File

/**
 * Delete my data, the platform part (spec 4.8): the kit's settings file (consents, the log of words sent, the device
 * id, the model choice) and the exported PDF and CSV files in the cache. The app's own folder goes in [FileStore.clear].
 */
fun androidWipeDevice(context: Context) {
    context.getSharedPreferences("hybrid_kit", Context.MODE_PRIVATE).edit().clear().commit()
    File(context.cacheDir, "orders").deleteRecursively()
}
