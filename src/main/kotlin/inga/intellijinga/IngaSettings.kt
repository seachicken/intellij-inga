package inga.intellijinga

import com.intellij.openapi.components.*
import com.intellij.util.xmlb.annotations.Tag

@Service
@State(name = "inga-project", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class IngaSettings : PersistentStateComponent<IngaSettingsState> {
    var serverPort: Int? = null
    var webSocketPort: Int? = null
    var modulePaths: List<String> = emptyList()
    var config: IngaConfig? = null

    private var settings = IngaSettingsState()

    override fun getState(): IngaSettingsState {
        return settings
    }

    override fun loadState(settings: IngaSettingsState) {
        this.settings = settings
    }

    fun getCallerHint(path: String): List<Client>? {
        val modulePath = getModulePath(path)
        return config?.servers?.find { it.path == modulePath }?.clients
    }

    fun applyRequest(addRequest: AddConnectionPathsRequest): IngaSettings {
        config?.apply {
            val modulePath = getModulePath(addRequest.serverPath)
            if (modulePath.isEmpty()) {
                return@apply
            }
            if (servers.none { it.path == modulePath } && addRequest.clientPaths != null) {
                servers += Server(modulePath, addRequest.clientPaths.map { p -> Client(p) })
            } else {
                servers = servers.mapNotNull {
                    if (it.path == modulePath) {
                        if (addRequest.clientPaths == null) {
                            null
                        } else {
                            it.apply {
                                clients = addRequest.clientPaths.map { p -> Client(p) }
                            }
                        }
                    } else {
                        it
                    }
                }
            }
        }
        return this
    }

    private fun getModulePath(path: String): String {
        val normalized = path.trimEnd('/')
        return modulePaths.filter { module ->
            val prefix = module.trimEnd('/')
            prefix == "." || normalized == prefix || normalized.startsWith("$prefix/")
        }.maxByOrNull { if (it == ".") 0 else it.length } ?: ""
    }
}

data class IngaSettingsState(
    var ingaUserParameters: IngaUserParameters = IngaUserParameters(),
    var impactScope: String = "all"
)

@Service(Service.Level.APP)
@State(name = "inga-application", storages = [Storage("inga.xml")])
class IngaApplicationSettings : PersistentStateComponent<IngaApplicationSettingsState> {
    private var settings = IngaApplicationSettingsState()

    override fun getState(): IngaApplicationSettingsState = settings

    override fun loadState(state: IngaApplicationSettingsState) {
        settings = state
    }
}

data class IngaApplicationSettingsState(
    var viewLocation: IngaViewLocation = IngaViewLocation.TOOL_WINDOW
)

enum class IngaViewLocation(private val label: String) {
    TOOL_WINDOW("Tool Window"),
    EDITOR("Editor View");

    override fun toString(): String = label
}

// Retain the serialized name used by existing project settings.
@Tag("IngaContainerParameters")
data class IngaUserParameters(
    var baseBranch: String = "",
    var includePathPattern: String = "",
    var excludePathPattern: String = ""
)

data class IngaConfig(
    var servers: List<Server>
)

data class Server(
    var path: String,
    var clients: List<Client>
)

data class Client(
    var path: String
)
