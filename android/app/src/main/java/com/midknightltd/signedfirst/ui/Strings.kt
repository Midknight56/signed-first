package com.midknightltd.signedfirst.ui

import com.midknightltd.signedfirst.logic.Shared
import kotlinx.serialization.json.jsonPrimitive

/**
 * Words from shared/strings/en.json.
 * A missing key shows the key, so tests can catch any gaps or typos.
 */
object S {
    private val table: Map<String, String> by lazy {
        Shared.json("strings/en.json").filterKeys { !it.startsWith("$") }.mapValues { it.value.jsonPrimitive.content }
    }

    operator fun invoke(key: String, vararg args: Pair<String, Any?>): String {
        var text = table[key] ?: return key
        text = fillForms(text, args.toMap())
        for ((name, value) in args) {
            text = text.replace("{$name}", value?.toString() ?: "")
        }
        return text
    }

    private val form = Regex("""\{(\w+)\|([^|{}]*)\|([^|{}]*)\}""")

    fun fillForms(text: String, args: Map<String, Any?>): String = form.replace(text) { m ->
        val (name, one, many) = m.destructured
        if (!args.containsKey(name)) m.value
        else if (args[name]?.toString()?.trim()?.toDoubleOrNull() == 1.0) one else many
    }

    fun has(key: String): Boolean = key in table

    val keys: Set<String> get() = table.keys
}

internal fun callFailureWords(failure: String?, rejected: String?): String {
    val key = "ledger.failure." + (failure ?: if (rejected != null) "bad_output" else "other")
    return S(if (S.has(key)) key else "ledger.failure.other")
}
