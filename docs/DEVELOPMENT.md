# Development Guide & Onboarding

## Overview
Welcome to the **SonyILCE Toolkit** development guide. This document provides setup instructions, toolchain configuration, building workflows, and coding guidelines for working with the Flutter frontend and native Android USB plugin engine.

---

## Toolchain & Verified Versions

| Component | Version | Notes |
| :--- | :--- | :--- |
| **Flutter SDK** | `3.38.4` (Channel stable) | Dart `3.10.3` |
| **Android SDK** | `compileSdk 35` / `minSdk 21` | Delegates to Flutter SDK |
| **Android Gradle Plugin (AGP)** | `8.11.1` | Configured in `android/settings.gradle.kts` |
| **Kotlin** | `2.2.20` | Native Android plugin language |
| **Gradle** | `8.14` | Wrapper distribution `gradle-8.14-all.zip` |
| **Java Compatibility** | JDK 17 | Required for Kotlin 2.2+ & AGP 8.11+ |
| **Application ID** | `com.racimsystems.sonyilcetoolkit` | Organization: `racimsystems` |

---

## Environment Setup

1. **Install Prerequisites**:
   - Flutter SDK `3.38.4`
   - Android Studio (Koala / Ladybug or newer) with Android SDK 35
   - JDK 17 configured in Android Studio / system environment

2. **Clone & Fetch Dependencies**:
   ```bash
   git clone https://github.com/HumamKhelili/sony-ilce-toolkit.git
   cd sony-ilce-toolkit
   flutter pub get
   ```

---

## Building and Testing Workflows

### Flutter Workflows
Run static code analysis:
```bash
flutter analyze
```

Execute Flutter unit and widget tests:
```bash
flutter test
```

Generate App Launcher Icons:
```bash
flutter pub run flutter_launcher_icons
```

Export ARM64-v8a Release APK:
```bash
flutter build apk --release --target-platform android-arm64
```
*Built APK output location:* `build/app/outputs/flutter-apk/app-release.apk`

### Android Native Workflows
Run full Android JVM unit test suite (119 passing Kotlin unit tests):
```bash
cd android
./gradlew testDebugUnitTest
```

---

## Coding Standards & Guidelines

- **Flutter / Dart UI**: Write all UI components using declarative Flutter widgets and Material 3 design guidelines. Use Riverpod (`flutter_riverpod`) for state providers and `go_router` for route navigation.
- **Native Android Plugin**: Implement low-level USB Host API, protocol framing, and payload staging in Kotlin under `android/app/src/main/kotlin/com/example/myapplication/camera/`.
- **Safety First**: Never perform direct hardware memory mutations or kernel module operations without passing the strict M1/M2/M3 safety checks, atomic locks, and user confirmation dialogs.
