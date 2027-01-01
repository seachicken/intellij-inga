package inga.intellijinga

import com.intellij.openapi.components.service
import com.intellij.openapi.vfs.DeprecatedVirtualFileSystem
import com.intellij.openapi.vfs.NonPhysicalFileSystem
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.testFramework.LightVirtualFile
import java.util.Base64

internal const val MAP_NAME = "Inga Impact Map"

class IngaMapFileSystem internal constructor(
    private val viewLocation: () -> IngaViewLocation
) : DeprecatedVirtualFileSystem(), NonPhysicalFileSystem {
    constructor() : this({ service<IngaApplicationSettings>().state.viewLocation })


    override fun getProtocol(): String = PROTOCOL

    override fun findFileByPath(path: String): IngaMapFile? {
        if (!filePathPattern.matches(path)) return null
        // Resolve independently of project initialization, including during editor history restore.
        if (viewLocation() != IngaViewLocation.EDITOR) return null
        return IngaMapFile(this, path)
    }

    override fun refreshAndFindFileByPath(path: String): IngaMapFile? = findFileByPath(path)

    override fun refresh(asynchronous: Boolean) {}

    override fun extractPresentableUrl(path: String): String = MAP_NAME

    fun fileForProject(projectHash: String): IngaMapFile = IngaMapFile(this, pathForProject(projectHash))

    companion object {
        const val PROTOCOL = "inga-map"
        private val filePathPattern = Regex("/[A-Za-z0-9_-]+/$MAP_NAME")

        fun getInstance(): IngaMapFileSystem =
            VirtualFileManager.getInstance().getFileSystem(PROTOCOL) as IngaMapFileSystem

        internal fun pathForProject(projectHash: String): String {
            val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(projectHash.toByteArray(Charsets.UTF_8))
            return "/$encoded/$MAP_NAME"
        }
    }
}

class IngaMapFile internal constructor(
    private val mapFileSystem: IngaMapFileSystem,
    private val mapPath: String
) : LightVirtualFile(MAP_NAME) {
    override fun getFileSystem(): IngaMapFileSystem = mapFileSystem
    override fun getPath(): String = mapPath
    override fun isWritable(): Boolean = false

    override fun equals(other: Any?): Boolean = other is IngaMapFile && mapPath == other.mapPath
    override fun hashCode(): Int = mapPath.hashCode()
}
