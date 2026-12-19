# Dependencies Reference

## Overview
The SonyILCE Toolkit manages project dependencies centrally via `gradle/libs.versions.toml`. This document details the primary libraries, versions, and architectural roles.

## Core Libraries & Versions

| Library Group / Name | Version | Role / Purpose |
| :--- | :--- | :--- |
| `androidx.compose.material3` | BOM `2026.05.01` | Material Design 3 UI components & expressive themes |
| `androidx.navigation3` | `1.1.2` | State-driven navigation (`androidx.navigation3-ui`, runtime) |
| `androidx.compose.material3.adaptive` | `1.3.+` | Adaptive layouts (`ListDetailPaneScaffold`, multi-pane) |
| `androidx.lifecycle` | `2.10.0` | Lifecycle, ViewModel, and Compose runtime integration |
| `androidx.room` | `2.8.4` | Local database persistence and relational queries |
| `org.jetbrains.kotlinx` | `1.11.0` | Coroutines, Flow, and Kotlinx Serialization |
| `androidx.camera` | `1.6.1` | CameraX core, lifecycle, camera2 interoperability |
| `com.squareup.okhttp3` / `retrofit` | `5.3.2` / `3.0.0` | Network client and REST API integration |
| `com.squareup.moshi` | `1.15.2` | JSON serialization and codegen |
| `androidx.datastore` | `1.2.1` | Preferences DataStore for lightweight local storage |

## Dependency Management Guidelines
- Version updates must be verified against Gradle sync and unit tests.
- Unused dependencies should be pruned to maintain app performance and binary size efficiency.
