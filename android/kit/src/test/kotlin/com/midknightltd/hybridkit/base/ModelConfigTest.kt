package com.midknightltd.hybridkit.base

import com.midknightltd.hybridkit.core.DeviceOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelConfigTest {
    private val remote = mutableMapOf<String, String>()
    private val defaults = mapOf(
        "cloud_models_light" to "gemini-3.5-flash-lite,gemini-3.8-flash",
        "cloud_enabled" to "false",
        "android_model_option" to "PREVIEW",
    )
    private val config = ModelConfig(
        values = { remote[it] ?: defaults[it] },
        defaults = defaults,
        allowList = setOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen"),
    )

    @Test fun defaultsAreUsedWhenRemoteIsEmpty() {
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"), config.models("cloud_models_light"))
    }

    @Test fun aNameOffTheAllowListIsDropped() {
        remote["cloud_models_light"] = "gemini-9-ultra-paid, gemini-3.8-flash ,gemini-3.8-flash"
        assertEquals(listOf("gemini-3.8-flash"), config.models("cloud_models_light"))
    }

    @Test fun aJsonArrayListIsRead() {
        remote["cloud_models_light"] = """["gemini-4-hydrogen", "gemini-3.8-flash"]"""
        assertEquals(listOf("gemini-4-hydrogen", "gemini-3.8-flash"), config.models("cloud_models_light"))
    }

    @Test fun aListWithNoAllowedNameFallsBackToTheDefaults() {
        remote["cloud_models_light"] = "gemini-9-ultra-paid"
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.8-flash"), config.models("cloud_models_light"))
    }

    @Test fun theCloudStartsOffUntilAFreshFetchSaysOn() {
        // Lead ruling 17 Nov: off until a fresh fetch this session; the Remote Config condition holds the countries.
        remote["cloud_enabled"] = "true"
        assertEquals(CloudState.NOT_CHECKED, config.cloudState(userSwitch = true))
        assertFalse(config.cloudOn(userSwitch = true), "a cached true from an old session does not count")
        config.markFresh()
        assertEquals(CloudState.ON, config.cloudState(userSwitch = true))
        assertTrue(config.cloudOn(userSwitch = true))
        assertEquals(CloudState.OFF_BY_USER, config.cloudState(userSwitch = false))
        remote["cloud_enabled"] = "false"
        assertEquals(CloudState.NOT_OFFERED, config.cloudState(userSwitch = true))
        assertFalse(config.cloudOn(userSwitch = true))
    }

    @Test fun deviceOptionIsRead() {
        assertEquals(DeviceOption.PREVIEW, config.deviceOption())
        remote["android_model_option"] = "stable"
        assertEquals(DeviceOption.STABLE, config.deviceOption())
        remote["android_model_option"] = "nonsense"
        assertEquals(DeviceOption.PREVIEW, config.deviceOption())
    }

    @Test fun splitList() {
        assertEquals(listOf("a", "b"), ModelConfig.splitList(" a, ,b,"))
        assertEquals(listOf("a", "b"), ModelConfig.splitList(""" ["a", " b "] """))
        assertEquals(emptyList(), ModelConfig.splitList(null))
    }
}
