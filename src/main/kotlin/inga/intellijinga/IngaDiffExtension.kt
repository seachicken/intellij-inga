package inga.intellijinga

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.EditorDiffViewer
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.contents.FileContent
import com.intellij.diff.requests.ContentDiffRequest
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer
import com.intellij.diff.tools.util.side.OnesideTextDiffViewer
import com.intellij.diff.tools.util.side.ThreesideTextDiffViewer
import com.intellij.diff.tools.util.side.TwosideTextDiffViewer
import com.intellij.diff.util.LineCol
import com.intellij.diff.util.Side
import com.intellij.diff.util.ThreeSide
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.LogicalPosition
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseEventArea
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.ex.FocusChangeListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFilePathWrapper
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextDocumentPositionParams

class IngaDiffExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        val diffViewer = viewer as? EditorDiffViewer ?: return
        val project = context.project ?: diffViewer.editors.firstNotNullOfOrNull { it.project } ?: return
        val contents = (request as? ContentDiffRequest)?.contents?.filterIsInstance<DocumentContent>().orEmpty()

        fun watch(editor: EditorEx, target: DocumentContent, mapPosition: (LineCol) -> LineCol) {
            val file = localFile(target) ?: contents.asReversed().firstNotNullOfOrNull(::localFile) ?: return
            fun notifyPosition(position: LineCol) {
                val mapped = mapPosition(position)
                if (mapped.line >= 0) publishCursor(project, file, mapped.line, mapped.column)
            }
            editor.caretModel.addCaretListener(object : CaretListener {
                override fun caretPositionChanged(event: CaretEvent) {
                    // F7 can move the active Diff editor while its toolbar holds focus.
                    if (diffViewer.currentEditor !== editor && !editor.contentComponent.isFocusOwner) return
                    notifyPosition(LineCol(event.newPosition.line, cursorCharacter(event)))
                }
            }, viewer)
            editor.addEditorMouseListener(object : EditorMouseListener {
                override fun mouseClicked(event: EditorMouseEvent) {
                    if (event.area != EditorMouseEventArea.EDITING_AREA) return
                    notifyPosition(LineCol.fromOffset(editor.document, event.offset))
                }
            }, viewer)
            editor.addFocusListener(object : FocusChangeListener {
                override fun focusGained(editor: Editor) {
                    notifyPosition(LineCol.fromCaret(editor))
                }
            }, viewer)
        }

        when (viewer) {
            is UnifiedDiffViewer -> watch(viewer.editor, viewer.content2) { position ->
                LineCol(viewer.transferLineFromOneside(Side.RIGHT, position.line), position.column)
            }
            is TwosideTextDiffViewer -> {
                watch(viewer.editor2, viewer.content2) { it }
                watch(viewer.editor1, viewer.content2) { viewer.transferPosition(Side.LEFT, it) }
            }
            is ThreesideTextDiffViewer -> {
                val target = viewer.getContent(ThreeSide.RIGHT)
                for (side in ThreeSide.entries) {
                    watch(viewer.getEditor(side), target) { position ->
                        if (side == ThreeSide.RIGHT) position
                        else viewer.transferPosition(side, ThreeSide.RIGHT, LogicalPosition(position.line, position.column)).let { LineCol(it.line, it.column) }
                    }
                }
            }
            is OnesideTextDiffViewer -> watch(viewer.editor, viewer.content) { it }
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
