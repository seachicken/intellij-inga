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
import com.redhat.devtools.lsp4ij.LanguageServerManager
import com.redhat.devtools.lsp4ij.ServerStatus
import com.redhat.devtools.lsp4ij.client.features.LSPClientFeatures
import com.redhat.devtools.lsp4ij.installation.LanguageServerInstallerBase
import com.redhat.devtools.lsp4ij.server.OSProcessStreamConnectionProvider
import com.redhat.devtools.lsp4ij.server.StreamConnectionProvider
import org.eclipse.lsp4j.services.LanguageServer
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

class IngaLanguageServerFactory : LanguageServerFactory {
    private lateinit var fileListener: VirtualFileListener
    private var messageBusConnection: MessageBusConnection? = null
    private var installer: LanguageServerInstallerBase? = null

    override fun createConnectionProvider(project: Project): StreamConnectionProvider {
        return object : OSProcessStreamConnectionProvider() {
            override fun start() {
                val local = project.service<LocalIngaService>()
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
                project.service<LocalIngaService>().stop()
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
                    gitDiff(
                        project.service<IngaSettings>().state.ingaUserParameters.baseBranch,
                        project
                    ).thenAccept {
                        (languageServer as IngaLanguageServerApi).diffChanged(DiffChanged(it))
                    }

                    val gson = Gson()
                    LanguageServerManager.getInstance(project)
                        .getLanguageServer("ingaLanguageServer")
                        .thenApply { it?.server }
                        .thenCompose {
                            (it as IngaLanguageServerApi).getModulePaths()
                        }
                        .thenAccept { r ->
                            project.service<IngaSettings>().modulePaths =
                                gson.fromJson(gson.toJson(r), GetModulePathsResponse::class.java).modulePaths
                                    .filter { p ->  p.isNotEmpty() }
                        }

                    LanguageServerManager.getInstance(project)
                        .getLanguageServer("ingaLanguageServer")
                        .thenApply { it?.server }
                        .thenCompose {
                            (it as IngaLanguageServerApi).getConfig()
                        }
                        .thenAccept { r ->
                            project.service<IngaSettings>().config = gson.fromJson(gson.toJson(r), IngaConfig::class.java)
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
            override fun contentsChanged(event: VirtualFileEvent) {
                gitDiff(
                    clientFeatures.project.service<IngaSettings>().state.ingaUserParameters.baseBranch,
                    clientFeatures.project
                ).thenAccept {
                    (clientFeatures.languageServer as IngaLanguageServerApi).diffChanged(DiffChanged(it, event.file.url))
                }
            }
        }

        return clientFeatures
    }

    override fun getServerInterface(): Class<out LanguageServer> {
        return IngaLanguageServerApi::class.java
    }

    private fun gitDiff(baseBranch: String, project: Project): CompletableFuture<String> {
        val commands = mutableListOf("git", "diff")
        if (baseBranch.isNotEmpty()) {
            commands.add(baseBranch)
        }
        commands += "--unified=0"
        commands += "--"
        return CompletableFuture.supplyAsync {
            val process = ProcessBuilder(commands)
                .directory(project.basePath?.let { Path.of(it).toFile() })
                .start()
            process.waitFor()
            process.inputReader().readText()
        }
    }
}