package inga.intellijinga

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.JavaSdkType
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.util.EnvironmentUtil
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

object ProjectToolchains {
    fun javaSdk(project: Project) =
        ProjectRootManager.getInstance(project).projectSdk?.takeIf { it.sdkType is JavaSdkType }

    fun environment(project: Project): Map<String, String> {
        val env = EnvironmentUtil.getEnvironmentMap().toMutableMap()
        val sdkHome = ProjectRootManager.getInstance(project).projectSdk?.homePath
        val javaHome = javaSdk(project)?.homePath?.let { toolchainHome(it, "java") }
        val goHome = goSdkHome(project)?.let { toolchainHome(it, "go") }
            ?: sdkHome?.let { toolchainHome(it, "go") }

        if (javaHome != null) env["JAVA_HOME"] = javaHome.toString()
        if (goHome != null) env["GOROOT"] = goHome.toString()

        val binDirectories = listOfNotNull(javaHome, goHome).map { it.resolve("bin").toString() }
        if (binDirectories.isNotEmpty()) {
            val pathKey = env.keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
            env[pathKey] = (binDirectories + listOfNotNull(env[pathKey])).joinToString(File.pathSeparator)
        }
        return env
    }

    private fun toolchainHome(home: String, executable: String): Path? {
        val path = Path.of(home)
        val name = if (System.getProperty("os.name").startsWith("Windows")) "$executable.exe" else executable
        return path.takeIf { Files.isRegularFile(it.resolve("bin").resolve(name)) }
    }

    private fun goSdkHome(project: Project): String? {
        val plugin = PluginManagerCore.getPlugin(PluginId.getId("org.jetbrains.plugins.go")) ?: return null
        val loader = plugin.pluginClassLoader ?: return null
        // Go support is optional, so resolve its project SDK only when the plugin is installed.
        return try {
            val serviceClass = loader.loadClass("com.goide.sdk.GoSdkService")
            val service = serviceClass.getMethod("getInstance", Project::class.java).invoke(null, project)
            val sdk = serviceClass.getMethod("getSdk", Module::class.java).invoke(service, null)
            val sdkClass = loader.loadClass("com.goide.sdk.GoSdk")
            sdkClass.getMethod("getHomePath").invoke(sdk) as? String
        } catch (e: ReflectiveOperationException) {
            Logger.getInstance(ProjectToolchains::class.java).warn("Could not resolve project Go SDK", e)
            null
        }
    }
}
