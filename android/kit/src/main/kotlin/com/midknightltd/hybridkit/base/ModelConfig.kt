package com.midknightltd.hybridkit.base

import com.midknightltd.hybridkit.core.DeviceOption
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Where the cloud stands, for the app's words. */
enum class CloudState {
    /** The person turned "Use the cloud" off. */
    OFF_BY_USER,
    /** No fresh Remote Config fetch yet this session; the app runs device only until one works. */
    NOT_CHECKED,
    /** A fresh fetch said no: the cloud is not offered in this country ("cloud not offered here"). */
    NOT_OFFERED,
    ON,
}

/**
 * Model names and switches from Remote Config, with the allow list applied. Names that are not on [allowList] are
 * dropped, so a bad Remote Config value can never send a call to a model that is not free on Spark.
 *
 * [values] reads one Remote Config key (the app passes its Remote Config, which already holds the in app defaults).
 * [defaults] is the in app defaults map, used when the remote value is empty or holds no allowed name.
 *
 * The cloud is off until a fresh fetch this session says on. The Remote Config template turns `cloud_enabled` on only
 * for free tier countries: the Gemini API terms say "You may use only Paid Services when making API Clients available
 * to users in the European Economic Area, Switzerland, or the United Kingdom" (https://aistudio.google.com/docs/terms,
 * read 17 Nov 2026).
 */
class ModelConfig(
    private val values: (String) -> String?,
    private val defaults: Map<String, String>,
    val allowList: Set<String>,
) {
    private val fresh = AtomicBoolean(false)

    /** Call after a Remote Config fetch and activate works (KitFirebase.refreshConfig does this). */
    fun markFresh() = fresh.set(true)

    val freshThisSession: Boolean get() = fresh.get()

    /** An ordered model list (a JSON array or a comma list), filtered by the allow list, without repeats. */
    fun models(key: String): List<String> {
        val live = allowed(splitList(values(key)))
        return live.ifEmpty { allowed(splitList(defaults[key])) }
    }

    private fun allowed(names: List<String>): List<String> = names.filter { it in allowList }.distinct()

    fun cloudState(userSwitch: Boolean, enabledKey: String = "cloud_enabled"): CloudState = when {
        !userSwitch -> CloudState.OFF_BY_USER
        !fresh.get() -> CloudState.NOT_CHECKED
        (values(enabledKey) ?: defaults[enabledKey])?.trim()?.lowercase() == "true" -> CloudState.ON
        else -> CloudState.NOT_OFFERED
    }

    fun cloudOn(userSwitch: Boolean, enabledKey: String = "cloud_enabled"): Boolean =
        cloudState(userSwitch, enabledKey) == CloudState.ON

    fun deviceOption(key: String = "android_model_option"): DeviceOption =
        DeviceOption.parse(values(key), DeviceOption.parse(defaults[key]))

    companion object {
        fun splitList(value: String?): List<String> {
            val t = value?.trim() ?: return emptyList()
            if (t.startsWith("[")) {
                val arr = runCatching { Json.parseToJsonElement(t) as? JsonArray }.getOrNull()
                if (arr != null) return arr.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.filter { it.isNotEmpty() }
            }
            return t.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
    }
}
