package inga.intellijinga

import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

internal object IngaCache {
    fun outputDirectory(systemDirectory: Path, projectDirectory: Path): Path {
        val projectPath = projectDirectory.toAbsolutePath().normalize().toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(projectPath.toByteArray(Charsets.UTF_8))
        return systemDirectory.resolve("inga").resolve(HexFormat.of().formatHex(digest))
    }
}
