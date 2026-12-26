# Dependencies Reference

## Overview
The **SonyILCE Toolkit** manages dependencies across its Flutter application layer (`pubspec.yaml`) and its Android native Gradle build (`android/app/build.gradle.kts`).

---

## Flutter & Dart Dependencies (`pubspec.yaml`)

| Package | Version | Role / Purpose |
| :--- | :--- | :--- |
| `flutter` | `SDK` | Declarative UI framework & engine |
| `flutter_riverpod` | `^2.5.1` | Reactive state management & provider container |
| `go_router` | `^13.2.0` | Declarative routing & navigation |
| `cupertino_icons` | `^1.0.6` | Standard iOS style icon set |
| `crypto` | `^3.0.3` | Cryptographic utilities & SHA-256 integrity hashing |

### Dev Dependencies
| Package | Version | Role / Purpose |
| :--- | :--- | :--- |
| `flutter_test` | `SDK` | Flutter widget and unit test harness |
| `flutter_lints` | `^3.0.0` | Recommended static analysis rules for Flutter |
| `flutter_launcher_icons` | `^0.13.1` | Automated Android app launcher icon generation |

---

## Android Native Dependencies (`android/app/build.gradle.kts`)

| Group / Dependency | Version | Role / Purpose |
| :--- | :--- | :--- |
| `com.android.application` | `8.11.1` | Android Gradle Plugin application builder |
| `org.jetbrains.kotlin.android` | `2.2.20` | Kotlin Android compiler and standard library |
| `dev.flutter.flutter-gradle-plugin` | `System` | Flutter Gradle integration plugin |
| `junit:junit` | `4.13.2` | JVM unit testing framework for Kotlin test suite |

---

## Bundled Payloads & Assets (`assets/`)

| Asset Path | Size | Description |
| :--- | :--- | :--- |
| `assets/icon.png` | `~5.5 MB` / `1.1 MB` | App main goldfinch & camera icon source |
| `assets/payloads/demo_native_tab7_ram_en.so` | `469,500 B` | Upstream RAM extension payload (English LCD menu) |
| `assets/payloads/a7r3_fl4.ko` | `40,800 B` | Kernel module payload for flash/RAM features |
| `assets/payloads/default-18.bin` | `38,832 B` | Binary payload template |
| `assets/payloads/dual_hud_payload.bin` | `2,392 B` | Dual-HUD payload template |
