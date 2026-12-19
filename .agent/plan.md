# Project Plan

A7R3 Toolkit — Flutter Android Companion for Sony A7R III (ILCE-7RM3).
Create initial project skeleton, architecture, documentation and dependency configuration for a native-quality Android application designed to communicate with and manage experimental RAM-based extensions for the Sony Alpha 7R III.

Features:
1. Detect connected Sony A7R III via USB OTG.
2. Identify camera USB device information (Vendor ID, Product ID, descriptors).
3. Request & manage Android USB permissions.
4. Establish & manage USB connection state.
5. Identify camera firmware compatibility.
6. Switch to required USB Service Mode (future verified protocol).
7. Abstract Injection Engine interface (with Mock & NotImplemented implementations for safety).
8. Dashboard with connection status, detected model, firmware info, injection status, quick access actions.
9. Camera Connection Screen for USB device enumeration, permissions, connection logs, retry logic.
10. Extension Modules Screen listing modules (Native Extension Menu, LUT Management, Histogram & Dual HUD, Focus & Playback Tools, Extended Exposure Tools, Custom Shutter Sounds) with explicit status (Available, Not detected, Experimental, Not implemented).
11. SD Card Manager screen UI architecture for file management (LUTs, configs, custom sounds) using Storage Access Framework.
12. Diagnostics Screen showing device info, USB OTG status, USB descriptors, logs export.
13. Settings Screen with Material 3 dark/light theme, language, logging level, diagnostics, about/licensing.
14. Comprehensive documentation suite (ARCHITECTURE.md, ANDROID_USB.md, CAMERA_INTEGRATION.md, EXTENSION_MODULES.md, INJECTION_ENGINE.md, SECURITY.md, DEVELOPMENT.md, TESTING.md, DEPENDENCIES.md, REFERENCE_PROJECT_AUDIT.md).

Tech Stack:
- Frontend: Flutter (Dart null safety, Material 3, Dark default theme, flutter_riverpod, go_router, logger, shared_preferences, path_provider).
- Native Layer: Android (Kotlin), Android USB Host API (UsbManager), MethodChannel and EventChannel bridge.
- Architecture: Feature-oriented layered architecture (Presentation, Application/State, Domain, Data, Platform Integration, Injection Engine Abstraction).

## Project Brief

# A7R3 Toolkit — Android Companion Project Brief

## Features

1. **USB OTG Camera Detection & Connection Management**
   Detect connected Sony A7R III via USB OTG, handle Android USB permission prompts, parse USB descriptors, and maintain real-time connection lifecycle state.

2. **Firmware Verification & Injection Engine Abstraction**
   Identify camera firmware compatibility and provide a safe Injection Engine interface (including Mock and Safety-First fallback implementations) for future protocol integration.

3. **Dashboard & Status Center**
   A unified Material 3 dashboard showing live USB connection status, detected camera model, firmware details, injection engine status, and quick diagnostic actions.

4. **Extension Modules Catalog**
   Browse and monitor RAM extension modules (LUT Management, Histogram & Dual HUD, Focus & Playback Tools, Custom Shutter Sounds) with explicit status tracking (Available, Experimental, Not Implemented).

5. **Storage Access Framework (SAF) File Manager**
   Manage user assets (LUT files, configurations, and custom shutter audio files) on local and external storage using Android Storage Access Framework.

---

## High-Level Tech Stack

- **Language & Async Core:** Kotlin, Kotlin Coroutines, Kotlin Flow
- **UI Framework:** Jetpack Compose with Material 3 (Dark Theme default)
- **Navigation Strategy:** Jetpack Navigation 3 (State-driven navigation architecture)
- **Adaptive UI Strategy:** Compose Material Adaptive library (`androidx.compose.material3.adaptive`) for responsive layouts across phone and tablet form factors
- **Hardware Interop:** Android USB Host API (`android.hardware.usb.UsbManager`)

## Implementation Steps
**Total Duration:** 1h 4m 33s

### Task_1_Setup_USB_Bridge_Native_Android: Implement Kotlin native Android layer (UsbManager integration, MethodChannel & EventChannel) for USB OTG Sony A7R III camera detection, permission requests, USB descriptor parsing, and connection state streaming.
- **Status:** COMPLETED
- **Updates:** Implemented Kotlin native USB bridge including UsbDeviceManager, UsbPermissionHandler, UsbConnectionManager, PlatformInfo, and UsbCameraPlugin. Set up MethodChannel (com.a7r3toolkit/camera) and EventChannel (com.a7r3toolkit/camera_events) supporting device enumeration, permission handling with Android 12+/14+ mutability/receiver flags, device opening/closing, status checks, and event broadcasts. Configured AndroidManifest.xml and device_filter.xml. Successfully compiled with ./gradlew assembleDebug and passed unit tests.
- **Acceptance Criteria:**
  - Native USB OTG bridge implemented in Kotlin with UsbManager
  - MethodChannel and EventChannel created for USB status and permission handling
  - Sony A7R III vendor/product ID detection logic implemented
- **Duration:** 49m 37s

### Task_2_Injection_Engine_Domain_And_State: Implement domain models, firmware compatibility check logic, safe Injection Engine abstraction (Mock and Fallback implementations), and Riverpod state management for camera connection and extensions.
- **Status:** COMPLETED
- **Updates:** Completed Task 2: Implemented core error handling, logging, platform channel wrappers (MethodChannel & EventChannel), domain models respecting architectural constraints (firmware unknown until verified, extension status taxonomy, independent USB connection vs injection), InjectionService abstraction with Mock and NotImplemented implementations, CameraRepositoryImpl, and unit tests (all 13 tests passed, build successful). Created docs/REFERENCE_PROJECT_AUDIT.md.
- **Acceptance Criteria:**
  - Injection Engine abstraction interface and Mock/Fallback implementations created
  - Firmware verification logic for Sony A7R III implemented
  - Riverpod providers set up for USB status, camera info, and extension modules state
- **Duration:** 7m 38s

### Task_3_UI_Screens_And_SAF_Manager: Build Flutter Material 3 UI screens (Dashboard, Connection, Extension Modules Catalog, SAF File Manager, Diagnostics, Settings) with navigation using go_router and dark theme.
- **Status:** COMPLETED
- **Updates:** Completed Task 3: Built Material 3 dark-themed UI (color palette, typography, app theme), go_router navigation with responsive layout (bottom nav + nav rail), Dashboard screen, Camera Connection screen, Extension Modules Catalog screen with strict status taxonomy, SAF File Manager screen (separating local storage vs camera SD card), Diagnostics screen, Settings screen, and widget tests. All tests passed successfully.
- **Acceptance Criteria:**
  - Material 3 dark themed UI implemented with go_router navigation
  - Dashboard screen showing USB connection status, camera details, and quick diagnostics
  - Extension Modules Catalog screen displaying module statuses
  - SAF File Manager implemented for managing LUT and custom audio files
- **Duration:** 6m 21s

### Task_4_Run_And_Verify: Run unit/widget tests, verify app build stability, verify USB and UI flows, instruct critic_agent to verify application stability (no crashes), confirm alignment with user requirements, and report critical UI issues.
- **Status:** COMPLETED
- **Updates:** Completed Task 4: Ran unit and widget tests, verified app build stability with gradle and flutter, invoked critic_agent for quality assurance and verification on smartphone and tablet form factors, confirmed zero crashes and full compliance with all architecture and safety constraints.
- **Acceptance Criteria:**
  - build pass
  - make sure all existing tests pass
  - app does not crash
  - all user requirements verified for A7R3 Toolkit features
- **Duration:** 57s

