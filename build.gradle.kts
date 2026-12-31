import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile
import org.jetbrains.changelog.markdownToHTML
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask

plugins {
    id("java") // Java support
    alias(libs.plugins.kotlin) // Kotlin support
    alias(libs.plugins.intelliJPlatform) // IntelliJ Platform Gradle Plugin
    alias(libs.plugins.changelog) apply false
    alias(libs.plugins.qodana) // Gradle Qodana Plugin
    alias(libs.plugins.kover) // Gradle Kover Plugin
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

// Set the JVM language level used to build the project.
kotlin {
    jvmToolchain(25)
}

// Configure project's dependencies
repositories {
    mavenCentral()

    // IntelliJ Platform Gradle Plugin Repositories Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-repositories-extension.html
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        intellijIdea(providers.gradleProperty("platformVersion"))

        // Plugin Dependencies. Uses `platformBundledPlugins` property from the gradle.properties file for bundled IntelliJ Platform plugins.
        bundledPlugins(providers.gradleProperty("platformBundledPlugins").map { it.split(',') })

        // Plugin Dependencies. Uses `platformPlugins` property from the gradle.properties file for plugin from JetBrains Marketplace.
        plugins(providers.gradleProperty("platformPlugins").map { it.split(',') })

        // Module Dependencies. Uses `platformBundledModules` property from the gradle.properties file for bundled IntelliJ Platform modules.
        bundledModules(providers.gradleProperty("platformBundledModules").map { it.split(',') })

        testFramework(TestFrameworkType.Platform)
    }

    implementation("com.google.code.gson:gson:2.15.0")
    implementation("org.java-websocket:Java-WebSocket:1.6.1")
    testImplementation(libs.junit)
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.junit.jupiter.params)
    testImplementation("org.assertj:assertj-core:3.27.7")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:${libs.versions.junit.jupiter.get()}")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Configure IntelliJ Platform Gradle Plugin - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-extension.html
intellijPlatform {
    pluginConfiguration {
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")

        // Extract the <!-- Plugin description --> section from README.md and provide for the plugin's manifest
        description = providers.fileContents(layout.projectDirectory.file("README.md")).asText.map {
            val start = "<!-- Plugin description -->"
            val end = "<!-- Plugin description end -->"

            with(it.lines()) {
                if (!containsAll(listOf(start, end))) {
                    throw GradleException("Plugin description section not found in README.md:\n$start ... $end")
                }
                subList(indexOf(start) + 1, indexOf(end)).joinToString("\n").let(::markdownToHTML)
            }
        }

        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
        }
    }

    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }

    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        // The pluginVersion is based on the SemVer (https://semver.org) and supports pre-release labels, like 2.1.7-alpha.3
        // Specify pre-release label to publish the plugin in a custom Release Channel automatically. Read more:
        // https://plugins.jetbrains.com/docs/intellij/publishing-plugin.html#specifying-a-release-channel
        channels = providers.gradleProperty("pluginVersion").map { listOf(it.substringAfter('-', "").substringBefore('.').ifEmpty { "default" }) }
    }

    pluginVerification {
        ides {
            recommended()
        }
    }
}

// Configure Gradle Kover Plugin - read more: https://kotlin.github.io/kotlinx-kover/gradle-plugin/#configuration-details
kover {
    reports {
        total {
            xml {
                onCheck = true
            }
        }
    }
}

configurations {
    runtimeClasspath {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }
}

tasks {
    wrapper {
        gradleVersion = providers.gradleProperty("gradleVersion").get()
    }

    test {
        useJUnitPlatform()
    }

}


// Bundle either locally built or published Inga servers.
val ingaSource = providers.gradleProperty("ingaSourceDir").orElse("../inga/go")
val ingaUiSource = providers.gradleProperty("ingaUiDir").orElse("../inga-ui/inga-report")
val ingaVersion = providers.gradleProperty("ingaVersion")
val ingaTargets = listOf("darwin", "linux", "windows").flatMap { os ->
    listOf("amd64", "arm64").map { arch -> os to arch }
}
val goExecutable = providers.gradleProperty("goExecutable").orElse(providers.provider {
    val windows = System.getProperty("os.name").startsWith("Windows")
    val binary = if (windows) "go.exe" else "go"
    val pathDirectories = providers.environmentVariable("PATH").orNull.orEmpty()
        .split(File.pathSeparator).filter { it.isNotBlank() }.map(::File)
    val goRoot = providers.environmentVariable("GOROOT").orNull?.let { File(it, "bin") }
    val standardDirectories = if (windows) emptyList() else listOf(
        File("/usr/local/go/bin"), File("/opt/homebrew/bin"), File("/usr/local/bin")
    )
    (pathDirectories + listOfNotNull(goRoot) + standardDirectories)
        .map { it.resolve(binary) }
        .firstOrNull { it.isFile && it.canExecute() }
        ?.absolutePath ?: binary
})
val ingaServerDirectory = layout.buildDirectory.dir("inga-server")
val ingaReleaseDirectory = ingaVersion.map { layout.buildDirectory.dir("inga-release/$it").get() }
val buildIngaServer = ingaTargets.map { (os, arch) ->
    tasks.register<Exec>("buildIngaServer-$os-$arch") {
        val sourceDirectory = file(ingaSource.get())
        val binaryName = if (os == "windows") "inga.exe" else "inga"
        val binary = ingaServerDirectory.map { it.file("$os-$arch/$binaryName") }
        workingDir(sourceDirectory)
        inputs.files(fileTree(sourceDirectory) {
            include("**/*.go", "go.mod", "go.sum")
        })
        outputs.file(binary)
        environment("GOOS", os)
        environment("GOARCH", arch)
        environment("CGO_ENABLED", "0")
        commandLine(goExecutable.get(), "build", "-o", binary.get().asFile.absolutePath, "./cmd/inga")
    }
}

val downloadIngaServer = if (ingaVersion.isPresent) ingaTargets.map { (os, arch) ->
    tasks.register("downloadIngaServer-$os-$arch") {
        val version = ingaVersion.get()
        val archiveName = "inga_${version}_${os}_${arch}.zip"
        val archive = ingaReleaseDirectory.map { it.file(archiveName) }
        val url = "https://github.com/seachicken/inga/releases/download/v$version/$archiveName"
        inputs.property("url", url)
        outputs.file(archive)
        doLast {
            val destination = archive.get().asFile
            destination.parentFile.mkdirs()
            val temporary = destination.resolveSibling("${destination.name}.tmp")
            try {
                URI(url).toURL().openStream().use { input ->
                    temporary.outputStream().use { output -> input.copyTo(output) }
                }
                ZipFile(temporary).use { zip ->
                    require(zip.getEntry(if (os == "windows") "inga.exe" else "inga") != null) {
                        "Missing Inga executable in $archiveName"
                    }
                }
                Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temporary.delete()
            }
        }
    }
} else emptyList()

val ingaVariants = ingaTargets.mapIndexed { index, (os, arch) ->
    val variantOs = if (os == "darwin") "mac" else os
    val variantArch = if (arch == "amd64") "x86_64" else arch
    val binaryName = if (os == "windows") "inga.exe" else "inga"
    val variant = tasks.register<Sync>("prepareInga-$variantOs-$variantArch") {
        into(layout.buildDirectory.dir("inga-variants/$variantOs-$variantArch"))
        if (ingaVersion.isPresent) {
            dependsOn(downloadIngaServer[index])
            val archive = ingaReleaseDirectory.map { it.file("inga_${ingaVersion.get()}_${os}_${arch}.zip") }
            from(archive.map { zipTree(it.asFile) }) {
                include(binaryName)
                into("bin/$os-$arch")
                filePermissions { unix("rwxr-xr-x") }
            }
        } else {
            dependsOn(buildIngaServer[index])
            from(ingaServerDirectory.map { it.dir("$os-$arch") }) {
                include(binaryName)
                into("bin/$os-$arch")
                filePermissions { unix("rwxr-xr-x") }
            }
        }
    }
    "$variantOs-$variantArch" to variant
}.toMap()

intellijPlatform.nativeVariants {
    enabled = true
    linux.x86_64.from(ingaVariants.getValue("linux-x86_64"))
    linux.arm64.from(ingaVariants.getValue("linux-arm64"))
    mac.x86_64.from(ingaVariants.getValue("mac-x86_64"))
    mac.arm64.from(ingaVariants.getValue("mac-arm64"))
    windows.x86_64.from(ingaVariants.getValue("windows-x86_64"))
    windows.arm64.from(ingaVariants.getValue("windows-arm64"))
}

tasks.withType<Zip>().configureEach {
    filesMatching("**/bin/**/inga") {
        permissions { unix("755") }
    }
}

tasks.withType<PrepareSandboxTask>().configureEach {
    val pluginDirectory = project.name
    if (ingaVersion.isPresent) {
        dependsOn(downloadIngaServer[ingaTargets.indexOf("linux" to "amd64")])
        val archive = ingaReleaseDirectory.map { it.file("inga_${ingaVersion.get()}_linux_amd64.zip") }
        from(archive.map { zipTree(it.asFile) }) {
            include("libs/*.jar")
            into(pluginDirectory)
        }
    } else {
        from(file(ingaSource.get()).parentFile.resolve("libs")) {
            include("*.jar")
            into("$pluginDirectory/libs")
        }
    }
    from(file(ingaUiSource.get())) {
        exclude("report/**")
        into("$pluginDirectory/ui")
    }
}
