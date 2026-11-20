package com.midknightltd.signedfirst.data

import android.app.Activity
import android.content.Context
import com.midknightltd.hybridkit.base.GoogleSignIn
import kotlinx.coroutines.CancellationException

/**
 * The project's web sign in client: the type 3 client in google-services.json, which the google-services plugin makes
 * into the string resource default_web_client_id. Read at run time, never typed in code. Null with no config file.
 */
fun serverClientId(context: Context): String? {
    val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
    return if (id == 0) null else context.getString(id).takeIf { it.isNotBlank() }
}

/**
 * A Google ID token from Credential Manager, whose picker needs an Activity. Null when the picker closes with no
 * token; a failed picker throws, so the link shows its failure line. The kit logs the reason.
 */
suspend fun googleIdToken(activity: Activity): String? =
    when (val t = GoogleSignIn.idToken(activity, serverClientId(activity) ?: error("no sign in client"))) {
        is com.midknightltd.hybridkit.base.GoogleToken.Token -> t.idToken
        is com.midknightltd.hybridkit.base.GoogleToken.Cancelled -> null
        is com.midknightltd.hybridkit.base.GoogleToken.Failed -> error("Google sign in failed: ${t.reason}")
    }

/**
 * "Link Google" (spec 4.7, web Account link): the picker, then the link. In every build, release too. Logs
 * link_google: success, cancelled, or failed (in use or any other error).
 */
suspend fun Core.linkGoogle(activity: Activity, token: suspend (Activity) -> String? = ::googleIdToken): LinkOutcome {
    val span = telemetry.begin("link_google")
    val r = try {
        token(activity)?.let { env.account.linkGoogle(it) } ?: LinkOutcome.CANCELLED
    } catch (e: CancellationException) {
        span.end("cancelled")
        throw e
    } catch (e: Exception) {
        LinkOutcome.OTHER
    }
    span.end(
        when (r) {
            LinkOutcome.LINKED -> "success"
            LinkOutcome.CANCELLED -> "cancelled"
            else -> "failed"
        },
    )
    return r
}
