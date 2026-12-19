# Testing Strategy & Execution

## Overview
The SonyILCE Toolkit employs a robust testing strategy combining unit tests for domain logic and repositories, plugin mock tests, and instrumentation tests.

## Test Suites

### 1. Domain & Repository Unit Tests
- **File**: `SonyILCEToolkitDomainAndRepositoryTest.kt`
- **Scope**: Validates domain models, firmware state transitions, extension catalog taxonomy rules, and repository state flows.

### 2. USB Plugin & Connection Tests
- **File**: `UsbCameraPluginTest.kt`
- **Scope**: Tests USB device manager filtering, permission handling logic, and plugin communication contracts.

### 3. Instrumented Tests
- **File**: `ExampleInstrumentedTest.kt`
- **Scope**: Validates Android instrumentation environment and context binding.

---

## Running Tests
Execute unit tests via Gradle:
```bash
./gradlew testDebugUnitTest
```

Execute instrumented tests on an emulator or connected device:
```bash
./gradlew connectedDebugAndroidTest
```
