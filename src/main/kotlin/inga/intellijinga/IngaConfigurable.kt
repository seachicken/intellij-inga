package inga.intellijinga

import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import javax.swing.JComponent
import javax.swing.JTextField

class IngaConfigurable(private val project: Project) : Configurable {
    private val baseBranchField = JTextField()
    private val includePathPatternField = JTextField()
    private val excludePathPatternField = JTextField()

    override fun createComponent(): JComponent {
        val state = project.service<IngaSettings>().state
        return panel {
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

        }
    }

    override fun isModified(): Boolean {
        val state = project.service<IngaSettings>().state
        return state.ingaUserParameters.baseBranch != baseBranchField.text
                || state.ingaUserParameters.includePathPattern != includePathPatternField.text
                || state.ingaUserParameters.excludePathPattern != excludePathPatternField.text
    }

    override fun apply() {
        project.service<IngaSettings>().loadState(
            project.service<IngaSettings>().state.apply {
                ingaUserParameters = IngaUserParameters(
                    baseBranchField.text,
                    includePathPatternField.text,
                    excludePathPatternField.text
                )
            }
        )
    }

    override fun getDisplayName(): String {
        return "Inga"
    }
}