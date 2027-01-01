package inga.intellijinga

import com.intellij.util.xmlb.XmlSerializer
import org.jdom.Element
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class IngaSettingsTest {
    private lateinit var settings: IngaSettings

    @BeforeEach
    fun setUp() {
        settings = IngaSettings().apply {
            modulePaths = listOf("a", "b", "c")
        }
    }

    @Test
    fun `load settings saved by the Docker based plugin`() {
        val legacyOptions = Element("IngaContainerParameters")
            .addContent(Element("option").setAttribute("name", "baseBranch").setAttribute("value", "main"))
            .addContent(Element("option").setAttribute("name", "includePathPattern").setAttribute("value", "*.go"))
            .addContent(Element("option").setAttribute("name", "excludePathPattern").setAttribute("value", "*_test.go"))
        val legacyState = Element("IngaSettingsState")
            .addContent(Element("option").setAttribute("name", "ingaUserParameters").addContent(legacyOptions))
        val restored = XmlSerializer.deserialize(legacyState, IngaSettingsState::class.java)
        assertThat(restored.ingaUserParameters).isEqualTo(IngaUserParameters("main", "*.go", "*_test.go"))
        assertThat(restored.impactScope).isEqualTo("all")
    }

    @Test
    fun `restore project impact scope from workspace settings`() {
        settings.state.impactScope = "production"
        val stored = XmlSerializer.serialize(settings.state)
        val restored = XmlSerializer.deserialize(stored, IngaSettingsState::class.java)
        assertThat(restored.impactScope).isEqualTo("production")
    }

    @Test
    fun `restore impact map location from application settings`() {
        val applicationSettings = IngaApplicationSettings()
        assertThat(applicationSettings.state.viewLocation).isEqualTo(IngaViewLocation.TOOL_WINDOW)
        for (location in IngaViewLocation.entries) {
            applicationSettings.state.viewLocation = location
            val stored = XmlSerializer.serialize(applicationSettings.state)
            val restored = IngaApplicationSettings()
            restored.loadState(XmlSerializer.deserialize(stored, IngaApplicationSettingsState::class.java))
            assertThat(restored.state.viewLocation).isEqualTo(location)
        }
    }

    @Test
    fun `get caller hint`() {
        settings.apply {
            config = IngaConfig(listOf(Server("a", listOf(Client("b")))))
        }
        assertThat(settings.getCallerHint("a/A.kt")).isEqualTo(listOf(Client("b")))
    }

    @Test
    fun `add a new client`() {
        settings.apply {
            config = IngaConfig(listOf(Server("a", emptyList())))
        }
        val addRequest = AddConnectionPathsRequest(
            "a/",
            listOf("c")
        )
        assertThat(settings.applyRequest(addRequest).config).isEqualTo(
            IngaConfig(listOf(Server("a", listOf(Client("c")))))
        )
    }

    @Test
    fun `update a client`() {
        settings.apply {
            config = IngaConfig(listOf(Server("a", listOf(Client("b")))))
        }
        val addRequest = AddConnectionPathsRequest(
            "a/",
            listOf("c")
        )
        assertThat(settings.applyRequest(addRequest).config).isEqualTo(
            IngaConfig(listOf(Server("a", listOf(Client("c")))))
        )
    }

    @Test
    fun `add a new server`() {
        settings.apply {
            config = IngaConfig(listOf(Server("a", emptyList())))
        }
        val addRequest = AddConnectionPathsRequest(
            "b/",
            emptyList()
        )
        assertThat(settings.applyRequest(addRequest).config).isEqualTo(
            IngaConfig(
                listOf(
                    Server("a", emptyList()),
                    Server("b", emptyList())
                )
            )
        )
    }

    @Test
    fun `remove a server`() {
        settings.apply {
            config = IngaConfig(listOf(Server("a", emptyList())))
        }
        val addRequest = AddConnectionPathsRequest(
            "a/",
            null
        )
        assertThat(settings.applyRequest(addRequest).config).isEqualTo(
            IngaConfig(
                emptyList()
            )
        )
    }

    @Test
    fun `choose the most specific module boundary`() {
        settings.modulePaths = listOf(".", "api", "api/orders", "api2")
        settings.config = IngaConfig(listOf(Server("api/orders", listOf(Client("api2")))))
        assertThat(settings.getCallerHint("api/orders/src/Controller.kt")).isEqualTo(listOf(Client("api2")))
        settings.applyRequest(AddConnectionPathsRequest("api2", listOf("api")))
        assertThat(settings.getCallerHint("api2/src/Controller.kt")).isEqualTo(listOf(Client("api")))
        settings.applyRequest(AddConnectionPathsRequest(".", listOf("api")))
        assertThat(settings.getCallerHint("src/Controller.kt")).isEqualTo(listOf(Client("api")))
    }
}
