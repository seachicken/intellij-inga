package inga.intellijinga

import com.intellij.openapi.vfs.VirtualFileManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IngaMapFileSystemTest {
    @Test
    fun `restore the same project map from a saved editor URL`() {
        val initialFileSystem = IngaMapFileSystem { IngaViewLocation.EDITOR }
        val original = initialFileSystem.fileForProject("project-a")

        val restoredFileSystem = IngaMapFileSystem { IngaViewLocation.EDITOR }
        val restored = restoredFileSystem.findFileByPath(VirtualFileManager.extractPath(original.url))

        assertThat(restored).isEqualTo(original)
        assertThat(restored?.url).isEqualTo(original.url)
        assertThat(restored?.name).isEqualTo(MAP_NAME)
        assertThat(restoredFileSystem.fileForProject("project-b")).isNotEqualTo(original)
    }

    @Test
    fun `skip restoration when tool window mode is configured`() {
        val fileSystem = IngaMapFileSystem { IngaViewLocation.TOOL_WINDOW }
        val file = fileSystem.fileForProject("project-a")

        assertThat(fileSystem.findFileByPath(file.path)).isNull()
    }
}
