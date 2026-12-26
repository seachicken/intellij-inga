package inga.intellijinga

import com.intellij.openapi.application.PathManager
import java.nio.file.Files
import java.nio.file.Path

object BundledInga {
    val directory: Path
        get() = requireNotNull(PathManager.getJarForClass(javaClass)).parent.parent

    val executable: Path
        get() {
            val operatingSystem = System.getProperty("os.name").lowercase()
            val os = when {
                operatingSystem.startsWith("mac") -> "darwin"
                operatingSystem.startsWith("windows") -> "windows"
                operatingSystem.startsWith("linux") -> "linux"
                else -> error("Unsupported operating system: $operatingSystem")
            }
            val arch = when (val architecture = System.getProperty("os.arch")) {
                "aarch64", "arm64" -> "arm64"
                "amd64", "x86_64" -> "amd64"
                else -> error("Unsupported architecture: $architecture")
            }
            val binary = if (os == "windows") "inga.exe" else "inga"
            return directory.resolve("bin/$os-$arch/$binary")
        }

    fun isInstalled(): Boolean = Files.isRegularFile(executable)
}
