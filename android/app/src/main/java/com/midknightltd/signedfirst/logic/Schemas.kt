package com.midknightltd.signedfirst.logic

import com.midknightltd.hybridkit.guard.SchemaGuard

// Every shared schema, loaded once into the kit's schema guard.

private val guardInstance by lazy {
    SchemaGuard { path ->
        val rel = if (path.startsWith("schemas/")) path else "schemas/$path"
        Shared.reader(rel)
    }
}

fun schemaGuard(): SchemaGuard = guardInstance
