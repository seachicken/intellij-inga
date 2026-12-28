package inga.intellijinga

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class IngaCacheTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `projects with the same name use separate cache directories`() {
        val system = directory.resolve("system")
        val firstProject = directory.resolve("first/project")
        val secondProject = directory.resolve("second/project")
        val first = IngaCache.outputDirectory(system, firstProject)
        val second = IngaCache.outputDirectory(system, secondProject)

        assertThat(first.parent).isEqualTo(system.resolve("inga"))
        assertThat(first.fileName.toString()).matches("[0-9a-f]{64}")
        assertThat(first).isNotEqualTo(second)
        assertThat(IngaCache.outputDirectory(system, firstProject.resolve("."))).isEqualTo(first)
    }
}
