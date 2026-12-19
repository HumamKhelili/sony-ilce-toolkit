# Development Guide & Onboarding

## Overview
Welcome to the SonyILCE Toolkit development guide. This document provides setup instructions, project structure guidelines, building workflows, and coding standards for working with Sony Alpha camera integration (ILCE-7RM3) and experimental modules.

## Project Setup

### Prerequisites
- Android Studio (Koala / Jellyfish or newer recommended)
- JDK 17 or higher
- Android SDK Platform 35 / Build-Tools 35.0.1
- Android Gradle Plugin (AGP) 9.5.3
- Kotlin 2.2.10

### Building the Project
Clone the repository and run Gradle build tasks from the project root:
```bash
./gradlew assembleDebug
```

Running unit tests:
```bash
./gradlew testDebugUnitTest
```

---

## Coding Standards & Guidelines
- **Pure Compose**: Build all UI components using Jetpack Compose with Material 3. Avoid XML layouts.
- **Edge-to-Edge**: Always enable edge-to-edge display and handle window insets properly in `Scaffold`.
- **Navigation 3**: Use Jetpack Navigation 3 (`androidx.navigation3`) with `@Serializable` navigation keys.
- **Coroutines**: Perform asynchronous operations using Kotlin Coroutines and StateFlow.
- **Accessibility**: Ensure interactive elements meet touch target sizes (48.dp) and include meaningful content descriptions.
- **Previews**: Include matching `@Preview` functions for all top-level Composables.
