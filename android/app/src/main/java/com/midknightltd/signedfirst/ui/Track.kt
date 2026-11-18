package com.midknightltd.signedfirst.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.midknightltd.signedfirst.data.Core
import com.midknightltd.signedfirst.data.Span
import com.midknightltd.signedfirst.data.begin

/** A screen's event, as web's useSpan: `{name}_start` when the screen opens; it ends "cancelled" if the screen closes first. */
@Composable
fun rememberSpan(core: Core, name: String, on: Boolean = true): Span? {
    val span = remember(core) { if (on) core.telemetry.begin(name) else null }
    DisposableEffect(span) { onDispose { span?.end("cancelled") } }
    return span
}

/** A screen's one view event, as web's useView: logged once when the screen opens. */
@Composable
fun LogView(core: Core, name: String, params: Map<String, Any> = emptyMap()) {
    LaunchedEffect(core, name) { core.telemetry.log(name, params) }
}
