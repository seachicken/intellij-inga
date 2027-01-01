package inga.intellijinga

import com.esotericsoftware.kryo.kryo5.minlog.Log
import com.google.gson.Gson
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.redhat.devtools.lsp4ij.LanguageServerManager
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress
import java.nio.file.Paths
import kotlin.io.path.pathString

class IngaWebSocketServer(
    port: Int,
    private val project: Project
) : WebSocketServer(InetSocketAddress(port)) {
    @Volatile private var selectedFile: String? = null

    fun publishSelectedFile(path: String?) {
        if (selectedFile == path) return
        selectedFile = path
        broadcast(Gson().toJson(SelectedFileMessage(path)))
    }

    override fun onOpen(conn: WebSocket?, handshake: ClientHandshake?) {
        conn?.send(Gson().toJson(SelectedFileMessage(selectedFile)))
    }

    override fun onClose(conn: WebSocket?, code: Int, reason: String?, remote: Boolean) {
    }

    override fun onMessage(conn: WebSocket?, message: String?) {
        if (message == null) {
            return
        }

        val gson = Gson()
        when (gson.fromJson(message, BaseMessage::class.java).method) {
            "openSettings" -> {
                ApplicationManager.getApplication().invokeLater {
                    if (!project.isDisposed) {
                        ShowSettingsUtil.getInstance().showSettingsDialog(project, IngaConfigurable::class.java)
                    }
                }
            }
            "getImpactScope" -> {
                val scope = project.service<IngaSettings>().state.impactScope
                conn?.send(gson.toJson(GetImpactScopeResponse(scope)))
            }
            "setImpactScope" -> {
                val request = gson.fromJson(message, SetImpactScopeRequest::class.java)
                if (request.scope in setOf("all", "production", "test")) {
                    project.service<IngaSettings>().state.impactScope = request.scope
                    conn?.send(gson.toJson(request))
                }
            }
            "getCallerHints" -> {
                conn?.send(gson.toJson(callerHints()))
            }
            "getConnectionPaths" -> {
                val getRequest = gson.fromJson(message, GetConnectionPathsRequest::class.java)
                conn?.send(
                    gson.toJson(
                        GetConnectionPathsResponse(
                            project.service<IngaSettings>().modulePaths,
                            project.service<IngaSettings>().getCallerHint(getRequest.serverPath)
                        )
                    )
                )
            }
            "addConnectionPaths" -> {
                LanguageServerManager.getInstance(project)
                    .getLanguageServer("ingaLanguageServer")
                    .thenApply { it?.server }
                    .thenCompose {
                        val addRequest = gson.fromJson(message, AddConnectionPathsRequest::class.java)
                        (it as IngaLanguageServerApi).updateConfig(
                            project.service<IngaSettings>().applyRequest(addRequest).config
                        )
                    }
                    .thenAccept { r ->
                        val settings = project.service<IngaSettings>()
                        settings.config = gson.fromJson(gson.toJson(r), IngaConfig::class.java)
                        publishCallerHints()
                    }.exceptionally { e ->
                        Log.error("Failed to save Inga connection paths", e)
                        null
                    }
            }
            "openFile" -> {
                val openRequest = gson.fromJson(message, OpenFileRequest::class.java)
                val file = LocalFileSystem.getInstance()
                    .findFileByPath(Paths.get(project.basePath ?: "", openRequest.path).pathString)
                if (file != null) {
                    ApplicationManager.getApplication().invokeLater {
                        if (project.isDisposed) return@invokeLater
                        project.service<IngaViewService>().focusSourceWindow(file)
                        OpenFileDescriptor(project, file, openRequest.line - 1, openRequest.offset - 1).navigate(true)
                    }
                }
            }
        }
    }

    private fun callerHints(): GetCallerHintsResponse = GetCallerHintsResponse(
        project.service<IngaSettings>().config?.servers?.associate { server ->
            server.path to server.clients
        } ?: emptyMap()
    )

    fun publishCallerHints() {
        broadcast(Gson().toJson(callerHints()))
    }

    override fun onError(conn: WebSocket?, ex: Exception?) {
        Log.error("INGA WebSocket error", ex)
    }

    override fun onStart() {
    }
}

private data class SelectedFileMessage(val path: String?) : BaseMessage("selectFile")

open class BaseMessage(val method: String)

data class GetImpactScopeResponse(val scope: String) : BaseMessage("getImpactScope")

data class SetImpactScopeRequest(val scope: String, val revision: Int) : BaseMessage("setImpactScope")

data class GetCallerHintsResponse(
    val callerHints: Map<String, List<Client>>
) : BaseMessage("getCallerHints")

data class GetConnectionPathsResponse(
    val modulePaths: List<String>,
    val callerHint: List<Client>?
) : BaseMessage("getConnectionPaths")

data class GetConnectionPathsRequest(
    val serverPath: String
) : BaseMessage("getConnectionPaths")

data class AddConnectionPathsRequest(
    val serverPath: String,
    val clientPaths: List<String>?
) : BaseMessage("addConnectionPaths")

data class OpenFileRequest(
    val path: String,
    val line: Int,
    val offset: Int
) : BaseMessage("getConnectionPaths")
