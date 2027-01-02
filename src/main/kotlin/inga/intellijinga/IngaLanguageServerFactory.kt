package inga.intellijinga

import com.google.gson.Gson
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFileEvent
import com.intellij.openapi.vfs.VirtualFileListener
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.impl.BulkVirtualFileListenerAdapter
import com.intellij.util.messages.MessageBusConnection
import com.redhat.devtools.lsp4ij.LanguageServerFactory
import com.redhat.devtools.lsp4ij.ServerStatus
import com.redhat.devtools.lsp4ij.client.features.LSPClientFeatures
import com.redhat.devtools.lsp4ij.installation.LanguageServerInstallerBase
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider
import com.redhat.devtools.lsp4ij.server.StreamConnectionProvider
import org.eclipse.lsp4j.services.LanguageServer
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

private val analysisExtensions = setOf("java", "kt", "go", "ts", "tsx", "js", "jsx", "mts", "cts", "mjs", "cjs")

class IngaLanguageServerFactory : LanguageServerFactory {
    private lateinit var fileListener: VirtualFileListener
    private var messageBusConnection: MessageBusConnection? = null
    private var installer: LanguageServerInstallerBase? = null

    override fun createConnectionProvider(project: Project): StreamConnectionProvider {
        return object : OSProcessStreamConnectionProvider() {
            override fun start() {
                val local = project.service<IngaService>()
                local.start()
                val settings = project.service<IngaSettings>().state.ingaUserParameters
                commandLine = GeneralCommandLine(
                    BundledInga.executable.toString(), "--mode", "server",
                    "--root-path", requireNotNull(project.basePath),
                    "--output-path", local.outputDirectory.toString(),
                    "--temp-path", local.outputDirectory.toString(),
                    "--inga-home", BundledInga.directory.toString(),
                    "--include", settings.includePathPattern,
                    "--exclude", settings.excludePathPattern,
                ).withEnvironment(ProjectToolchains.environment(project))
                try {
                    super.start()
                    messageBusConnection = project.messageBus.connect().also {
                        it.subscribe(VirtualFileManager.VFS_CHANGES, BulkVirtualFileListenerAdapter(fileListener))
                    }
                } catch (e: Exception) {
                    local.stop()
                    throw e
                }
            }

            override fun stop() {
                super.stop()
                messageBusConnection?.disconnect()
                messageBusConnection = null
                project.service<IngaService>().stop()
            }
        }
    }

    override fun createClientFeatures(): LSPClientFeatures {
        val clientFeatures = object : LSPClientFeatures() {
            override fun keepServerAlive(): Boolean {
                return true
            }

            override fun handleServerStatusChanged(serverStatus: ServerStatus) {
                if (serverStatus == ServerStatus.started) {
                    val api = languageServer as IngaLanguageServerApi
                    project.service<IngaService>().languageServer = api
                    val settings = project.service<IngaSettings>()
                    val gson = Gson()
                    api.getModulePaths().thenCombine(api.getConfig()) { paths, config ->
                        settings.modulePaths = gson.fromJson(gson.toJson(paths), GetModulePathsResponse::class.java)
                            .modulePaths.filter { it.isNotEmpty() }
                        settings.config = gson.fromJson(gson.toJson(config), IngaConfig::class.java)
                        project.service<IngaService>().publishCallerHints()
                    }.thenCompose {
                        gitDiff(settings.state.ingaUserParameters.baseBranch, project)
                    }.thenAccept {
                        api.diffChanged(DiffChanged(it))
                    }
                }
            }
        }.apply {
            installer = object : LanguageServerInstallerBase() {
                override fun checkServerInstalled(indicator: ProgressIndicator): Boolean {
                    return BundledInga.isInstalled()
                }

                override fun canBeCancelled(): Boolean {
                    return false
                }

                override fun install(indicator: ProgressIndicator) {
                    require(BundledInga.isInstalled()) { "Bundled Inga server is missing" }
                }
            }.also {
                setServerInstaller(it)
            }
        }

        fileListener = object : VirtualFileListener {
            override fun fileCreated(event: VirtualFileEvent) = refreshDiff(event)

            override fun fileDeleted(event: VirtualFileEvent) = refreshDiff(event)

            override fun contentsChanged(event: VirtualFileEvent) = refreshDiff(event)

            private fun refreshDiff(event: VirtualFileEvent) {
                val project = clientFeatures.project
                val file = event.file
                if (!file.isInLocalFileSystem) return
                val root = project.basePath?.let { Path.of(it) } ?: return
                val path = Path.of(file.path)
                if (!path.startsWith(root) || path.startsWith(project.service<IngaService>().outputDirectory)) return
                val isSource = file.extension in analysisExtensions
                val isGitChange = path == root.resolve(".git/index") || path == root.resolve(".git/HEAD") || path.startsWith(root.resolve(".git/refs"))
                if (!isSource && !isGitChange) return
                gitDiff(
                    clientFeatures.project.service<IngaSettings>().state.ingaUserParameters.baseBranch,
                    clientFeatures.project
                ).thenAccept {
                    (clientFeatures.languageServer as IngaLanguageServerApi).diffChanged(DiffChanged(it, file.url.takeIf { isSource && file.isValid }))
                }
            }
        }

        return clientFeatures
    }

    override fun getServerInterface(): Class<out LanguageServer> {
        return IngaLanguageServerApi::class.java
    }

    private fun gitDiff(baseBranch: String, project: Project): CompletableFuture<String> {
        return CompletableFuture.supplyAsync {
            workingTreeDiff(Path.of(requireNotNull(project.basePath)), baseBranch)
        }
    }
}

internal fun workingTreeDiff(root: Path, baseBranch: String): String {
    fun git(vararg args: String, allowedExitCodes: Set<Int> = setOf(0)): String {
        val process = ProcessBuilder(listOf("git") + args)
            .directory(root.toFile())
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        val output = process.inputReader(Charsets.UTF_8).use { it.readText() }
        check(process.waitFor() in allowedExitCodes) { "Git command failed: ${args.first()}" }
        return output
    }

    return buildString {
        append(git("diff", baseBranch.ifEmpty { "HEAD" }, "--unified=0", "--"))
        val untracked = git("ls-files", "--others", "--exclude-standard", "-z")
        for (path in untracked.split('\u0000').filter { it.isNotEmpty() }) {
            append(git("diff", "--no-index", "--unified=0", "--", "/dev/null", path,
                allowedExitCodes = setOf(0, 1)))
        }
    }
}
