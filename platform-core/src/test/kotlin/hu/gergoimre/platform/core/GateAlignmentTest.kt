package hu.gergoimre.platform.core

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.yaml.snakeyaml.Yaml
import java.io.File

/**
 * Two gates that disagree are one gate with a hole in it. Detekt's `ForbiddenMethodCall`
 * only fires under type resolution and only runs on main sources ([ClockDisciplineTest]
 * covers compiled bytecode instead); this proves they forbid exactly the same signatures.
 */
class GateAlignmentTest {
    @Test
    fun `detekt and ArchUnit forbid the same signatures`() {
        val config = Yaml().load<Map<String, Any?>>(detektConfigFile().readText())

        @Suppress("UNCHECKED_CAST")
        val style = config["style"] as Map<String, Any?>

        @Suppress("UNCHECKED_CAST")
        val forbiddenMethodCall = style["ForbiddenMethodCall"] as Map<String, Any?>

        @Suppress("UNCHECKED_CAST")
        val methods = forbiddenMethodCall["methods"] as List<Map<String, Any?>>

        val detektSignatures = methods.map { it["value"] as String }.toSet()

        assertThat(detektSignatures).isEqualTo(ClockDisciplineTest.FORBIDDEN_SIGNATURES)
    }

    private fun detektConfigFile(): File {
        var dir = File(System.getProperty("user.dir"))
        repeat(MAX_ANCESTORS) {
            val candidate = File(dir, "config/detekt/detekt.yml")
            if (candidate.isFile) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        error("config/detekt/detekt.yml not found above ${System.getProperty("user.dir")}")
    }

    private companion object {
        const val MAX_ANCESTORS = 6
    }
}
