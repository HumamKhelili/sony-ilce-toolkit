# Hardware Validation Report: First Successful Physical Sony A7R III M1 Round Trip

## 1. Purpose and Test Scope
This document records the official results and engineering observations of the **first successful physical M1 round-trip validation** executed on live camera hardware using the canonical SonyILCE Toolkit Android companion application. 

The test scope was strictly limited to validating the bi-directional **M1 Mass Storage Mode (0x054C:0x0BFF) $\leftrightarrow$ Service Mode (0x054C:0x0336)** transition sequence on physical hardware.

---

## 2. Hardware and Software Environment

### Test Environment Profile
- **Camera Model:** Sony Alpha 7R III / ILCE-7RM3
- **Camera Firmware Version:** 3.10
- **Android Host Device:** realme C85 Pro
- **Android OS Version:** Android 15
- **Physical Connection:** USB OTG Cable
- **Application Build Type:** Release APK (`arm64-v8a`)
- **APK Filename:** `7r3tk.apk`
- **APK File Size:** 17,297,549 bytes (~16.5 MB)
- **APK SHA-256 Hash:** `748C6EE327CAB7154B32217E356929D2F6F70F5CD0C483B79417C6EC55B91E1D`
- **Build Timestamp:** 2026-12-17 16:10:02

---

## 3. Initial USB Detection & Discovery Anomaly

Upon connecting the Sony ILCE-7RM3 via USB OTG to the Android device running the release APK:
- **Initial Scan for Devices Anomaly:** The application's initial **"Scan for Devices"** action did not immediately detect or display the connected camera.
- **Dashboard Recovery:** After navigating back to the main Dashboard view, the camera successfully registered and appeared in the device connection information panel with the exact initial identity:
  - **Vendor ID (VID):** `0x054C` (Sony Corp.)
  - **Product ID (PID):** `0x0BFF` (ILCE-7RM3 Mass Storage Mode)
  - **Android Runtime USB Device ID:** `1004` *(Note: Android runtime device IDs are volatile session descriptors and are not permanent camera identifiers)*.

> [!IMPORTANT]
> **FOLLOW-UP REQUIRED — USB SCAN / DASHBOARD STATE SYNCHRONIZATION**  
> The initial Scan for Devices action failing to show the connected camera on first invocation while correctly populating upon Dashboard navigation is documented as a UI/device discovery synchronization anomaly. No production code was modified during this validation task.

---

## 4. Forward Transition: Mass Storage → Service Mode

1. **User Action:** The developer selected **"Switch to Service Mode"** from the camera connection control panel.
2. **Confirmation Dialogs:** Two confirmation dialogs were presented to prevent accidental hardware mode switching. Upon confirming both prompts, the M1 orchestration sequence initiated.
3. **Authentication Handshake:** `M1Orchestrator` successfully validated preconditions, executed the `SenserAuthManager` 3-round authentication handshake over bulk endpoints, and awaited re-enumeration.
4. **Service Mode Readiness:** The camera successfully dropped Mass Storage mode and re-enumerated as Service Mode. Following fresh permission grant and connection verification, the application reported:
   - **State:** `SERVICE_MODE_READY`
   - **Vendor ID (VID):** `0x054C`
   - **Product ID (PID):** `0x0336` (Sony Service Mode)
   - **File Descriptor & Endpoints:** Verified active bulk IN/OUT endpoints and claimed interface 0.

---

## 5. Reverse Transition: Service Mode → Mass Storage (StopSenser)

1. **User Action:** With the camera active in Service Mode, the developer selected **"Return to Normal USB Mode"**.
2. **Confirmation Dialogs:** Two confirmation dialogs were presented and confirmed.
3. **StopSenser Command:** `M1Orchestrator` transmitted the upstream `StopSenser` vendor control request (`bmRequestType = 0x43`, `bRequest = 1`, `wValue = 0xC800`, `wIndex = 0x2855`, empty payload) over the verified Service Mode connection.
4. **Re-enumeration:** The camera successfully detached from Service Mode and re-enumerated back to Mass Storage Mode (`0x054C:0x0BFF`).
5. **Recovery:** Following fresh permission request and bulk endpoint verification, the application reported:
   - **State:** `NORMAL_USB_MODE_READY`
   - **Active Identity:** Restored Mass Storage Mode (`0x054C:0x0BFF`).

---

## 6. Physical Evidence vs. Automated Verification

### Physical Hardware Verification
- Actual Sony ILCE-7RM3 camera connected via USB OTG.
- Release APK (`7r3tk.apk`) installed and exercised on Android 15 (`realme C85 Pro`).
- Real physical Mass Storage $\leftrightarrow$ Service Mode bi-directional handshake and re-enumeration.
- Successful execution of upstream `StartSenser` (M1) and `StopSenser` (return) commands.

### Automated Test Suites Verified Prior to Field Test
- **Android JVM Unit Tests:** 47 tests passed successfully (`M1OrchestratorTest`, `SenserAuthTest`).
- **Flutter Unit/Widget Tests:** 4 tests passed successfully (`widget_test.dart`, `extension_payload_test.dart`).
- **Extension Payload Integrity:** Verified size (469,852 bytes) and SHA-256 hash (`2394D4574F3ED5312F97A8CF172FA59BEE29E037800E6F761E2064D042DF6448`).

---

## 7. Test Limitations & Unverified Behavior

This successful physical validation exercises **M1 round-trip mode switching only**. It explicitly does **NOT** establish or validate:
- M2 terminal authentication.
- Execution of shell commands on the camera.
- Transfer of the English extension binary to the camera (`demo_native_tab7_ram_en.so`).
- `/tmp_bt` upload or tmpfs verification.
- Remote memory allocation or ELF loading (`im.elf`).
- Functionality of extension features through the Android companion app.

---

## 8. Summary & Next Steps
The bi-directional M1 round-trip workflow is fully functional on physical hardware with Sony ILCE-7RM3 (firmware 3.10) and Android 15. 

### Follow-Up Action Items:
1. Investigate the USB scan discovery synchronization anomaly on initial app startup.
2. Proceed to controlled physical testing of subsequent extension transfer and memory staging milestones once formally scheduled.
