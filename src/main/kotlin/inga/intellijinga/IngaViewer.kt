package inga.intellijinga

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowserBuilder
import com.redhat.devtools.lsp4ij.LanguageServerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLoadHandlerAdapter
import java.awt.BorderLayout
import javax.swing.JPanel
import javax.swing.SwingConstants
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class IngaViewer(
    private val cs: CoroutineScope
) : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val status = JBLabel("Starting Inga…", SwingConstants.CENTER)
        val panel = JPanel(BorderLayout()).apply { add(status, BorderLayout.CENTER) }
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        val lifetime = Disposer.newCheckedDisposable("Inga viewer")
        content.setDisposer(lifetime)
        toolWindow.contentManager.addContent(content)

        val job = cs.launch(Dispatchers.Default) {
            try {
                val server = LanguageServerManager.getInstance(project).getLanguageServer("ingaLanguageServer").await()
                if (server == null) {
                    withContext(Dispatchers.EDT) { status.text = "Unable to start Inga" }
                    return@launch
                }
                val settings = project.service<IngaSettings>()
                var url = reportUrl(settings)
                while (url == null) {
                    delay(250.milliseconds)
                    url = reportUrl(settings)
                }
                val initialUrl = url
                val browser = withContext(Dispatchers.EDT) {
                    if (!JBCefApp.isSupported()) {
                        status.text = "Inga requires the IntelliJ embedded browser"
                        return@withContext null
                    }
                    status.text = "Loading Inga…"
                    JBCefBrowserBuilder()
                        .setUrl(initialUrl)
                        .setCreateImmediately(true)
                        .setEnableOpenDevToolsMenuItem(true)
                        .build().apply {
                            Disposer.register(lifetime, this)
                            jbCefClient.addLoadHandler(object : CefLoadHandlerAdapter() {
                                override fun onLoadEnd(browser: CefBrowser?, frame: CefFrame?, httpStatusCode: Int) {
                                    if (frame?.isMain != true || !frame.url.startsWith("http://localhost:")) return
                                    if (httpStatusCode == 200) {
                                        cs.launch(Dispatchers.EDT) { status.isVisible = false }
                                    } else {
                                        cs.launch(Dispatchers.EDT) { status.isVisible = true }
                                        cs.launch {
                                            delay(10.seconds)
                                            if (!lifetime.isDisposed) browser?.reload()
                                        }
                                    }
                                }
                            }, cefBrowser)
                            panel.removeAll()
                            panel.add(component, BorderLayout.CENTER)
                            panel.add(status, BorderLayout.SOUTH)
                            panel.revalidate()
                            panel.repaint()
                        }
                } ?: return@launch

                while (isActive) {
                    delay(1.seconds)
                    val nextUrl = reportUrl(settings) ?: continue
                    if (nextUrl != url) {
                        url = nextUrl
                        browser.loadURL(nextUrl)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.getInstance(IngaViewer::class.java).warn("Unable to open Inga", e)
                withContext(Dispatchers.EDT) {
                    status.text = "Unable to open Inga"
                    status.isVisible = true
                }
            }
        }
        Disposer.register(lifetime, Disposable { job.cancel() })
    }

    private fun reportUrl(settings: IngaSettings): String? {
        val serverPort = settings.serverPort ?: return null
        val webSocketPort = settings.webSocketPort ?: return null
        val theme = if (JBColor.isBright()) "light" else "dark"
        return "http://localhost:$serverPort/?wsPort=$webSocketPort&theme=$theme&sourceScope=true"
    }
}
