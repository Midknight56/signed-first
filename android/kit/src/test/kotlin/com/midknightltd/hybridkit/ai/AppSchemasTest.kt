package com.midknightltd.hybridkit.ai

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every app answer schema must reach the cloud form. Set APP_SCHEMA_ROOTS to a list of apps' shared/schemas folders
 * (separated by the path separator); each ai/[name].schema.json is flattened and converted. With it unset there is
 * nothing to check. A WWG walk (25 Nov 2026) found three files that threw here.
 */
class AppSchemasTest {
    @Test fun everyAppAnswerSchemaConverts() {
        val roots = System.getenv("APP_SCHEMA_ROOTS")?.split(File.pathSeparator)?.filter { it.isNotBlank() }.orEmpty()
        val failures = roots.flatMap { root ->
            val dir = File(root)
            File(dir, "ai").listFiles { f -> f.name.endsWith(".schema.json") }.orEmpty().sortedBy { it.name }.mapNotNull { file ->
                runCatching { answerSchemaFromText(flatSchemaText("ai/${file.name}") { File(dir, it).readText() }) }
                    .exceptionOrNull()?.let { "$root/ai/${file.name}: ${it.message}" }
            }
        }
        File("build/proofs").mkdirs()
        File("build/proofs/app-schemas.txt").writeText((listOf("roots ${roots.size}") + failures).joinToString("\n"))
        assertEquals(emptyList(), failures)
    }
}
