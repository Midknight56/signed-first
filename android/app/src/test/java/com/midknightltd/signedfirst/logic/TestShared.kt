package com.midknightltd.signedfirst.logic

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Points the shared reader at the repo's shared/ folder (Gradle sets shared.dir). */
object TestShared {
    val dir: File = File(System.getProperty("shared.dir") ?: "../../shared")

    fun install() {
        Shared.reader = { path -> File(dir, path).readText(Charsets.UTF_8) }
    }

    fun fixture(name: String): JsonObject =
        Json.parseToJsonElement(File(dir, "fixtures/$name").readText(Charsets.UTF_8)).jsonObject

    fun cases(fx: JsonObject, key: String): List<JsonObject> = fx.getValue(key).jsonArray.map { it.jsonObject }
}
