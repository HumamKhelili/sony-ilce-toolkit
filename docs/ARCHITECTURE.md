# SonyILCE Toolkit - System Architecture

## Overview
The SonyILCE Toolkit is engineered following modern Android architectural best practices, adopting Clean Architecture principles, reactive state management using Kotlin Coroutines & Flow, Jetpack Compose for declarative UI, and Jetpack Navigation 3 for state-driven navigation.

## Architectural Layers

```mermaid
graph TD
    UI[Presentation Layer: Jetpack Compose & Navigation 3] --> VM[ViewModels & State Flows]
    VM --> Domain[Domain Layer: Use Cases & Models]
    Domain --> Data[Data & Platform Layer: Repositories & USB Bridge]
    Data --> HW[Android USB Host API & Camera Hardware (ILCE-7RM3)]
```

### 1. Presentation Layer
- **Jetpack Compose**: Pure declarative UI implementing Material Design 3 (M3) guidelines, dynamic color themes, and edge-to-edge layout support.
- **Navigation 3 (`androidx.navigation3`)**: State-driven navigation utilizing `@Serializable` `NavKey` objects and backstack management.
- **Adaptive Layouts**: Responsive design supporting phones, foldables, and tablets via `ListDetailPaneScaffold` and adaptive navigation primitives.

### 2. Domain Layer
- **Core Models**: Immutable Kotlin data classes representing domain entities (`CameraDevice`, `CameraFirmware`, `CameraConnectionState`, `ExtensionModule`, `InjectionStatus`).
- **Repositories & Interfaces**: Abstract contracts defining camera discovery, connection lifecycle, firmware status queries, and extension module management.
- **Business Logic**: Pure Kotlin business rules completely decoupled from Android framework dependencies and UI frameworks.

### 3. Data & Platform Layer
- **USB Host Integration**: Low-level communication via Android's `UsbManager`, `UsbDevice`, `UsbInterface`, `UsbEndpoint`, and `UsbRequest`.
- **Permission Management**: Asynchronous USB permission solicitation (`UsbPermissionHandler`) with PendingIntent broadcast receivers.
- **Safety Boundaries**: Decoupling of raw device enumeration from firmware protocol handshakes. Stubbing out experimental/risky injection operations (including experimental RAM extensions) through `NotImplementedInjectionService`.

---

## Architectural Invariants
1. **USB Detection $\neq$ Firmware Verification**: Discovering a USB device (VID `0x054C`) does not imply verified camera firmware compatibility. Firmware status defaults to `unknown` until protocol-level handshake succeeds.
2. **Strict Separation of Concerns**: USB connection transport is independent of the injection engine service.
3. **Fail-Safe Design**: Unsupported hardware features default to throwing explicit `UnsupportedOperationException` or returning safe fallback states (`NotImplementedInjectionService`).
