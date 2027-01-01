package inga.intellijinga

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.ui.Messages
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import javax.swing.JComponent
import javax.swing.JTextField
import javax.swing.JComboBox
import com.intellij.ui.components.JBLabel

class IngaConfigurable(private val project: Project) : Configurable {
    private val baseBranchField = JTextField()
    private val includePathPatternField = JTextField()
    private val excludePathPatternField = JTextField()

    private val viewLocationField = JComboBox(IngaViewLocation.entries.toTypedArray())
    private val copyStatus = JBLabel()

    override fun createComponent(): JComponent {
        val state = project.service<IngaSettings>().state
        reset()
        return panel {
            group("IDE settings (all projects)") {
                row("Impact map location:") {
                    cell(viewLocationField)
                }
            }
            group("Project settings") {
                row("Base branch:") {
                    cell(baseBranchField).bindText(state.ingaUserParameters::baseBranch)
                        .comment("By default, analysis is based on changed files.")
                }
                row("Include path pattern:") {
                    cell(includePathPatternField).bindText(state.ingaUserParameters::includePathPattern)
                }
                row("Exclude path pattern:") {
                    cell(excludePathPatternField).bindText(state.ingaUserParameters::excludePathPattern)
                        .comment("Filenames of glob pattern matching to exclude from analysis. (e.g., \"src/test/**\")")
                }
                row("Configuration:") {
                    button("Copy .inga.yml") { copyYaml() }
                        .comment("Copy the generated configuration to your project root to make it permanent.")
                    cell(copyStatus)
                }
            }
        }
    }

    private fun copyYaml() {
        val file = project.service<IngaService>().outputDirectory.resolve(".inga.yml")
        try {
            if (!Files.isRegularFile(file)) {
                copyStatus.text = "Open Impact Map to generate the configuration."
                return
            }
            CopyPasteManager.getInstance().setContents(StringSelection(Files.readString(file)))
            copyStatus.text = "Copied"
        } catch (e: java.io.IOException) {
            Messages.showErrorDialog(project, "Unable to read the generated configuration: ${e.message}", "Inga")
        }
    }

    override fun isModified(): Boolean {
        val state = project.service<IngaSettings>().state
        return state.ingaUserParameters.baseBranch != baseBranchField.text
                || state.ingaUserParameters.includePathPattern != includePathPatternField.text
                || state.ingaUserParameters.excludePathPattern != excludePathPatternField.text
                || service<IngaApplicationSettings>().state.viewLocation != viewLocationField.selectedItem
    }

    override fun reset() {
        val state = project.service<IngaSettings>().state
        baseBranchField.text = state.ingaUserParameters.baseBranch
        includePathPatternField.text = state.ingaUserParameters.includePathPattern
        excludePathPatternField.text = state.ingaUserParameters.excludePathPattern
        viewLocationField.selectedItem = service<IngaApplicationSettings>().state.viewLocation
        copyStatus.text = ""
    }

    override fun apply() {
        val applicationSettings = service<IngaApplicationSettings>().state
        val previousLocation = applicationSettings.viewLocation
        project.service<IngaSettings>().loadState(
            project.service<IngaSettings>().state.apply {
                ingaUserParameters = IngaUserParameters(
                    baseBranchField.text,
                    includePathPatternField.text,
                    excludePathPatternField.text
                )
            }
        )
        applicationSettings.viewLocation = viewLocationField.selectedItem as IngaViewLocation
        if (previousLocation != applicationSettings.viewLocation) {
            for (openProject in ProjectManager.getInstance().openProjects) {
                openProject.getServiceIfCreated(IngaViewService::class.java)
                    ?.locationChanged(requestFocus = openProject == project)
            }
        }
    }

    override fun getDisplayName(): String {
        return "Inga"
    }
}