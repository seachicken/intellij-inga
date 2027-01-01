package inga.intellijinga

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import kotlinx.coroutines.CoroutineScope
import java.awt.BorderLayout
import java.beans.PropertyChangeListener
import javax.swing.JComponent
import javax.swing.JPanel

private const val TOOL_WINDOW_ID = MAP_NAME

@Service(Service.Level.PROJECT)
class IngaViewService(private val project: Project, private val scope: CoroutineScope) {
    private val file = IngaMapFileSystem.getInstance().fileForProject(project.locationHash)
    private var toolPanel: JPanel? = null
    private var toolLifetime: Disposable? = null
    private var mapLifetime: Disposable? = null

    private val location get() = service<IngaApplicationSettings>().state.viewLocation

    fun open(requestFocus: Boolean = true) {
        if (location == IngaViewLocation.EDITOR) {
            FileEditorManager.getInstance(project).openFile(file, requestFocus, true)
        } else {
            val window = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)
            if (requestFocus) window?.activate(null) else window?.show(null)
        }
    }

    fun focusSourceWindow(target: VirtualFile) {
        val manager = FileEditorManagerEx.getInstanceEx(project)
        if (manager.currentWindow?.selectedFile != file) return
        val windows = manager.windows.filter { it.selectedFile != file }
        val targetWindow = windows.firstOrNull { target in it.fileList } ?: windows.firstOrNull()
        if (targetWindow != null) manager.currentWindow = targetWindow
    }

    fun createEditorPanel(lifetime: Disposable): JPanel = createIngaPanel(project, scope, lifetime)

    fun attachToolWindow(panel: JPanel, lifetime: Disposable) {
        toolPanel = panel
        toolLifetime = lifetime
        Disposer.register(lifetime, Disposable {
            toolPanel = null
            toolLifetime = null
            mapLifetime = null
        })
        updateToolWindow()
    }

    fun locationChanged(requestFocus: Boolean = true) {
        val manager = FileEditorManager.getInstance(project)
        val window = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)
        val wasOpen = manager.isFileOpen(file) || window?.isVisible == true
        if (location == IngaViewLocation.EDITOR) {
            window?.hide(null)
        } else {
            manager.closeFile(file)
        }
        updateToolWindow()
        if (wasOpen) open(requestFocus)
    }

    private fun updateToolWindow() {
        val panel = toolPanel ?: return
        val lifetime = toolLifetime ?: return
        mapLifetime?.let { Disposer.dispose(it) }
        mapLifetime = null
        panel.removeAll()
        if (location == IngaViewLocation.TOOL_WINDOW) {
            val map = Disposer.newDisposable("Inga tool window map")
            Disposer.register(lifetime, map)
            mapLifetime = map
            panel.add(createIngaPanel(project, scope, map), BorderLayout.CENTER)
        }
        panel.revalidate()
        panel.repaint()
    }
}

class IngaToolWindowListener : ToolWindowManagerListener {
    override fun toolWindowShown(toolWindow: ToolWindow) {
        if (toolWindow.id != TOOL_WINDOW_ID) return
        val project = toolWindow.project
        val manager = ToolWindowManager.getInstance(project)
        manager.invokeLater {
            if (project.isDisposed || !toolWindow.isVisible) return@invokeLater
            if (service<IngaApplicationSettings>().state.viewLocation == IngaViewLocation.EDITOR) {
                toolWindow.hide(null)
                project.service<IngaViewService>().open()
            }
        }
    }
}

class IngaOpenMapAction : AnAction(), DumbAware {
    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        event.getData(CommonDataKeys.VIRTUAL_FILE)?.takeIf { it.isInLocalFileSystem && !it.isDirectory }?.let {
            project.service<IngaService>().selectFile(it)
        }
        project.service<IngaViewService>().open()
    }

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabled = event.project != null
    }

    override fun getActionUpdateThread() = com.intellij.openapi.actionSystem.ActionUpdateThread.BGT
}

class IngaMapEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile): Boolean =
        file is IngaMapFile && file.path == IngaMapFileSystem.pathForProject(project.locationHash)
    override fun createEditor(project: Project, file: VirtualFile): FileEditor = IngaMapEditor(project, file)
    override fun getEditorTypeId(): String = "inga-impact-map"
    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

private class IngaMapEditor(project: Project, private val mapFile: VirtualFile) : UserDataHolderBase(), FileEditor {
    private val panel = project.service<IngaViewService>().createEditorPanel(this)
    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = panel
    override fun getName(): String = TOOL_WINDOW_ID
    override fun getFile(): VirtualFile = mapFile
    override fun setState(state: FileEditorState) {}
    override fun isModified(): Boolean = false
    override fun isValid(): Boolean = mapFile.isValid
    override fun addPropertyChangeListener(listener: PropertyChangeListener) {}
    override fun removePropertyChangeListener(listener: PropertyChangeListener) {}
    override fun dispose() {}
}
