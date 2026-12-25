package io.github.cheesege.raclette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** rules/ 和 conformance/ 底下每個樣本都要和 expected 一樣 */
class SamplesTest {
    private fun check(root: File) {
        val rules = Raclette.load(root)
        val samples = Samples.load(root)
        assertTrue("$root 沒有樣本", samples.isNotEmpty())
        val failures = samples.mapNotNull { s ->
            val diffs = Samples.mismatches(Samples.run(rules, s), s.expected)
            if (diffs.isEmpty()) null else "${s.file}：${s.name}\n    " + diffs.joinToString("\n    ")
        }
        assertEquals("${failures.size}/${samples.size} 個樣本不符", "", failures.joinToString("\n"))
        val hit = samples.mapNotNull { it.expected?.get("rule")?.toString()?.trim('"') }.toSet()
        assertEquals("沒有樣本的規則", emptySet<String>(), rules.map { it.id }.toSet() - hit)
    }

    @Test fun communityRules() = check(File(Samples.repo, "rules"))

    @Test fun conformance() = check(File(Samples.repo, "conformance"))
}
