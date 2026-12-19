# SonyILCE Toolkit Android Application

## Overview
The **SonyILCE Toolkit** is a professional, high-performance Android application built with Jetpack Compose, Navigation 3, and Material Design 3. It interfaces with Sony Alpha camera hardware (including Sony Alpha 7R III / ILCE-7RM3) via the Android USB Host API, managing device enumeration, permissions, connection lifecycles, extension modules, and secure service boundaries.

## Key Features
- **Android USB Host Integration**: Robust device detection (`VID 0x054C`), asynchronous permission handling, and bulk transfer endpoint management.
- **Firmware Verification Separation**: Clear architectural boundary separating USB physical connection from firmware compatibility verification.
- **Extension Modules Catalog**: Four-tier taxonomy (`documentedFeature`, `localDocumentAvailable`, `detectedInCamera`, `verifiedActive`) ensuring zero false-positive reporting.
- **Injection Engine & Safety Boundaries**: Safe mock implementations (`MockInjectionService`) and fail-safe stubbing (`NotImplementedInjectionService`) to protect hardware integrity and experimental RAM extensions.
- **Modern UI & Navigation**: Pure Jetpack Compose UI, Edge-to-Edge display support, dynamic color themes, adaptive layouts, and Jetpack Navigation 3 (`androidx.navigation3`).

## Documentation
Comprehensive technical documentation is available in the `docs/` directory:
- [Architecture](docs/ARCHITECTURE.md)
- [Android USB Host API](docs/ANDROID_USB.md)
- [Camera Integration](docs/CAMERA_INTEGRATION.md)
- [Extension Modules](docs/EXTENSION_MODULES.md)
- [Injection Engine](docs/INJECTION_ENGINE.md)
- [Security & Safety](docs/SECURITY.md)
- [Development Guide](docs/DEVELOPMENT.md)
- [Testing Strategy](docs/TESTING.md)
- [Dependencies Reference](docs/DEPENDENCIES.md)
- [Reference Project Audit](docs/REFERENCE_PROJECT_AUDIT.md)

## Building and Testing
Build the debug variant:
```bash
./gradlew assembleDebug
```

Run unit tests:
```bash
./gradlew testDebugUnitTest
```

## License
Copyright © SonyILCE Toolkit Contributors. All rights reserved.
