package inga.intellijinga

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.EditorDiffViewer
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.contents.FileContent
import com.intellij.diff.requests.ContentDiffRequest
import com.intellij.diff.requests.DiffRequest
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.ex.FocusChangeListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFilePathWrapper
import com.intellij.openapi.vcs.changes.actions.diff.ChangeDiffRequestProducer
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentPositionParams

class IngaDiffExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        val diffViewer = viewer as? EditorDiffViewer
        val project = context.project ?: diffViewer?.editors?.firstNotNullOfOrNull { it.project } ?: return
        val contents = (request as? ContentDiffRequest)?.contents?.filterIsInstance<DocumentContent>().orEmpty()

        val change = request.getUserData(ChangeDiffRequestProducer.CHANGE_KEY)
        val path = (change?.afterRevision ?: change?.beforeRevision)?.file?.path
            ?: contents.asReversed().firstNotNullOfOrNull(::localFile)?.path ?: return
        val service = project.service<IngaService>()
        service.selectPath(path)
        for (editor in diffViewer?.editors.orEmpty().filterIsInstance<EditorEx>()) {
            editor.addFocusListener(object : FocusChangeListener {
                override fun focusGained(editor: Editor) {
                    service.selectPath(path)
                }
            }, viewer)
            editor.addEditorMouseListener(object : EditorMouseListener {
                override fun mouseClicked(event: EditorMouseEvent) {
                    service.selectPath(path)
                }
            }, viewer)
        }
    }

    private fun localFile(content: DocumentContent): VirtualFile? =
        sequenceOf(content.highlightFile, (content as? FileContent)?.file, FileDocumentManager.getInstance().getFile(content.document))
            .filterNotNull().firstNotNullOfOrNull { file ->
                when {
                    file.isInLocalFileSystem -> file
                    file is VirtualFilePathWrapper -> LocalFileSystem.getInstance().findFileByPath(file.presentablePath)
                    else -> null
                }
            }
}

internal fun cursorCharacter(event: CaretEvent): Int {
    val editor = event.editor
    val offset = editor.logicalPositionToOffset(event.newPosition)
    val line = editor.document.getLineNumber(offset)
    return offset - editor.document.getLineStartOffset(line)
}

internal fun publishCursor(project: Project, file: VirtualFile, line: Int, column: Int) {
    val params = TextDocumentPositionParams(TextDocumentIdentifier(file.url), Position(line, column))
    project.service<IngaService>().apply {
        clearFileSelection()
        languageServer?.cursorChanged(params)
    }
}
