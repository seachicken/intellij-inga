package inga.intellijinga

import com.google.gson.Gson
import com.intellij.ide.DataManager
import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.projectView.impl.AbstractProjectViewPane
import com.intellij.ide.projectView.impl.ProjectViewListener
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.roots.TestSourcesFilter
import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.LocalFileSystem
import javax.swing.event.TreeSelectionListener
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
    @Volatile private var selectedFile: String? = null
    @Volatile var languageServer: IngaLanguageServerApi? = null

    fun start() {
        if (http != null) return
        Files.createDirectories(outputDirectory)
        val ui = BundledInga.directory.resolve("ui")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/test-files") { exchange ->
            try {
                val paths = Gson().fromJson(exchange.requestBody.reader(Charsets.UTF_8), Array<String>::class.java)
                val testFiles = ReadAction.compute<List<String>, RuntimeException> {
                    val base = LocalFileSystem.getInstance().findFileByPath(requireNotNull(project.basePath))
                    paths.filter { path ->
                        val file = base?.findFileByRelativePath(path.replace('\\', '/'))
                        file != null && !file.isDirectory && TestSourcesFilter.isTestSources(file, project)
                    }
                }
                val body = Gson().toJson(testFiles).toByteArray(Charsets.UTF_8)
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
        websocket = IngaWebSocketServer(port, project).also {
            it.publishSelectedFile(selectedFile)
            it.start()
        }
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
        project.messageBus.connect(listener).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun selectionChanged(event: FileEditorManagerEvent) {
                val file = event.newFile ?: return
                if (!file.isInLocalFileSystem || file.isDirectory) return
                val editor = FileEditorManager.getInstance(project).selectedTextEditor
                if (editor != null && FileDocumentManager.getInstance().getFile(editor.document) == file) {
                    val offset = editor.caretModel.offset
                    val line = editor.document.getLineNumber(offset)
                    publishCursor(project, file, line, offset - editor.document.getLineStartOffset(line))
                } else {
                    selectFile(file)
                }
            }
        })
        ApplicationManager.getApplication().invokeLater {
            if (!project.isDisposed && !Disposer.isDisposed(listener)) watchProjectView(listener)
        }
        project.service<IngaSettings>().apply {
            serverPort = server.address.port
            webSocketPort = port
        }
    }

    private fun watchProjectView(lifetime: Disposable) {
        var detach: (() -> Unit)? = null
        fun watch(pane: AbstractProjectViewPane?) {
            detach?.invoke()
            detach = null
            val tree = pane?.tree ?: return
            val selection = TreeSelectionListener {
                if (!tree.isFocusOwner) return@TreeSelectionListener
                val file = CommonDataKeys.VIRTUAL_FILE.getData(DataManager.getInstance().getDataContext(tree))
                if (file != null && !file.isDirectory) selectFile(file)
            }
            tree.addTreeSelectionListener(selection)
            detach = { tree.removeTreeSelectionListener(selection) }
        }
        project.messageBus.connect(lifetime).subscribe(ProjectViewListener.TOPIC, object : ProjectViewListener {
            override fun paneShown(current: AbstractProjectViewPane, previous: AbstractProjectViewPane?) {
                watch(current)
            }
        })
        watch(ProjectView.getInstance(project).currentProjectViewPane)
        Disposer.register(lifetime, Disposable { detach?.invoke() })
    }

    fun selectFile(file: VirtualFile) {
        selectPath(file.path)
    }

    fun selectPath(path: String) {
        val root = project.basePath?.let { Path.of(it).normalize() } ?: return
        val target = Path.of(path).normalize()
        if (!target.startsWith(root) || target == root) return
        val relative = root.relativize(target).joinToString("/")
        selectedFile = relative
        websocket?.publishSelectedFile(relative)
    }

    fun clearFileSelection() {
        selectedFile = null
        websocket?.publishSelectedFile(null)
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
