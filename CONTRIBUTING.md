# Contributing

Hi! Thanks for your interest in contributing to Inga for IntelliJ.

Please let us know about bugs and feature requests via [GitHub issues](https://github.com/seachicken/intellij-inga/issues/new/choose).  
If you find a security vulnerability, do NOT open an issue. Email lavish.hut.0z@icloud.com.

## Running the project

See [architecture.md](docs/architecture.md) for the local analysis setup.

### Prerequisites

- Git, Go and Node.js.
- Check out [inga](https://github.com/seachicken/inga) and [inga-ui](https://github.com/seachicken/inga-ui) alongside this repository.
- Build Inga UI with `npm ci` and `npm run build` in its repository. Make the JVM parser JARs available in `inga/libs` for Java analysis.

### Run

Run `./gradlew runIde`. Gradle builds the Inga executable for the current platform and bundles it with the parser JARs and UI. To override the default locations, set `-PingaSourceDir` and `-PingaUiDir`. A custom Go executable can be specified using `-PgoExecutable`.

For a distribution based on a published Inga version, use `-PingaVersion=<version>`. Run `./gradlew buildPluginVariants` to build the six OS/architecture distributions.
