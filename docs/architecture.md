# Architecture

Code analysis runs locally using [Inga](https://github.com/seachicken/inga), [Inga UI](https://github.com/seachicken/inga-ui), and the project's installed toolchain.

```mermaid
flowchart LR
  subgraph Host[Local machine]
    IDE["IntelliJ / LSP4IJ"]
    Server["<a href='https://github.com/seachicken/inga'>Inga</a>"]
    UI["<a href='https://github.com/seachicken/inga-ui'>Inga UI</a>"]
    Source[(Source code)]
    Reports[(".inga reports")]
    SDK["Project JDK / Go toolchain"]
    IDE <-->|LSP| Server
    IDE <-->|HTTP / WebSocket| UI
    UI --> Reports
    Server --> Source
    Server --> Reports
    Server --> SDK
  end
```

Each Marketplace distribution contains the native executable for its operating system and architecture. The UI and parser JARs are shared across distributions. Release builds download the pinned Inga archive and build the pinned Inga UI source. Local builds use the neighboring repositories.
