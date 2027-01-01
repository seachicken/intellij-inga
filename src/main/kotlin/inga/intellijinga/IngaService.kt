package inga.intellijinga

import com.google.gson.Gson
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

@Service(Service.Level.PROJECT)
class IngaService(private val project: Project) {
    val outputDirectory: Path
        get() = IngaCache.outputDirectory(Path.of(PathManager.getSystemPath()), Path.of(requireNotNull(project.basePath)))

    private var http: HttpServer? = null
    private var websocket: IngaWebSocketServer? = null
    private var cursorListener: Disposable? = null
    @Volatile var languageServer: IngaLanguageServerApi? = null

    fun start() {
        if (http != null) return
        Files.createDirectories(outputDirectory)
        val ui = BundledInga.directory.resolve("ui")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/source-roots") { exchange ->
            try {
                val roots = ReadAction.compute<List<SourceRoot>, RuntimeException> {
                    val base = Path.of(requireNotNull(project.basePath))
                    val manager = ProjectRootManager.getInstance(project)
                    manager.contentSourceRoots.mapNotNull { root ->
                        val path = Path.of(root.path)
                        if (!path.startsWith(base)) return@mapNotNull null
                        SourceRoot(base.relativize(path).joinToString("/"), manager.fileIndex.isInTestSourceContent(root))
                    }
                }
                val body = Gson().toJson(roots).toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.responseHeaders.set("Cache-Control", "no-store")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
            } finally {
                exchange.close()
            }
        }
        server.createContext("/") { exchange ->
            try {
                val requestPath = exchange.requestURI.path
                val root = if (requestPath.startsWith("/report/")) outputDirectory else ui
                val relative = if (root == outputDirectory) requestPath.removePrefix("/report/") else requestPath.removePrefix("/").ifEmpty { "index.html" }
                val file = root.resolve(relative).normalize()
                if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                    exchange.sendResponseHeaders(404, -1)
                } else {
                    val contentType = when (file.fileName.toString().substringAfterLast('.')) {
                        "html" -> "text/html; charset=utf-8"
                        "js" -> "text/javascript; charset=utf-8"
                        "css" -> "text/css; charset=utf-8"
                        "json" -> "application/json"
                        "png" -> "image/png"
                        "svg" -> "image/svg+xml"
                        else -> "application/octet-stream"
                    }
                    exchange.responseHeaders.set("Content-Type", contentType)
                    exchange.responseHeaders.set("Cache-Control", "no-store")
                    val attributes = Files.readAttributes(file, BasicFileAttributes::class.java)
                    if (root == outputDirectory && relative == "report.json") {
                        val modified = attributes.lastModifiedTime().toInstant()
                        val tag = "W/\"${attributes.fileKey()?.hashCode() ?: 0}-${attributes.size()}-${modified.epochSecond}-${modified.nano}\""
                        exchange.responseHeaders.set("ETag", tag)
                        if (exchange.requestHeaders.getFirst("If-None-Match") == tag) {
                            exchange.sendResponseHeaders(304, -1)
                            return@createContext
                        }
                    }
                    exchange.sendResponseHeaders(200, attributes.size())
                    Files.copy(file, exchange.responseBody)
                }
            } finally {
                exchange.close()
            }
        }
        val port = ServerSocket(0).use { it.localPort }
        websocket = IngaWebSocketServer(port, project).also { it.start() }
        server.start()
        http = server
        val listener = Disposer.newDisposable("Inga cursor listener")
        cursorListener = listener
        EditorFactory.getInstance().eventMulticaster.addCaretListener(object : CaretListener {
            override fun caretPositionChanged(event: CaretEvent) {
                val editor = event.editor
                if (editor.project != project || editor.editorKind != EditorKind.MAIN_EDITOR || !editor.contentComponent.isFocusOwner) return
                val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
                if (!file.isInLocalFileSystem) return
                publishCursor(project, file, event.newPosition.line, cursorCharacter(event))
            }
        }, listener)
        project.service<IngaSettings>().apply {
            serverPort = server.address.port
            webSocketPort = port
        }
    }

    fun publishCallerHints() {
        websocket?.publishCallerHints()
    }

    fun stop() {
        languageServer = null
        cursorListener?.let { Disposer.dispose(it) }
        cursorListener = null
        http?.stop(0)
        http = null
        websocket?.stop()
        websocket = null
    }
}

private data class SourceRoot(val path: String, val test: Boolean)
