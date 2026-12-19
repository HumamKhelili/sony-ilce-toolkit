# Extension Modules Catalog Taxonomy

## Overview
The SonyILCE Toolkit provides an extension modules catalog for managing camera features and modular enhancements (including experimental RAM extensions for Sony Alpha 7R III / ILCE-7RM3). To prevent false-positive reporting and hardware risks, extension modules adhere to a strict 4-tier taxonomy.

## 4-Tier Extension Taxonomy

```mermaid
graph LR
    T1[1. Documented Feature] --> T2[2. Local Doc Available]
    T2 --> T3[3. Detected in Camera]
    T3 --> T4[4. Verified Active]
```

### 1. `documentedFeature`
- **Definition**: A feature or extension described in project documentation, design specifications, or release notes.
- **Runtime Status**: Inactive; no local assets or camera connection verified.

### 2. `localDocumentAvailable`
- **Definition**: Documentation, metadata files, or resource bundles are present in local app storage or assets.
- **Runtime Status**: Available for inspection; not installed on hardware.

### 3. `detectedInCamera`
- **Definition**: A module or service signature is detected via camera enumeration, interface queries, or protocol responses over USB.
- **Runtime Status**: Detected but not active or fully initialized.

### 4. `verifiedActive`
- **Definition**: The extension module is verified as actively running, loaded, or successfully injected on the camera hardware via cryptographic or protocol confirmation.
- **Runtime Status**: Fully operational.

---

## Safety Guarantees
- **No False Positives**: The application must never report a `documentedFeature` as `verifiedActive` without concrete runtime verification evidence from the camera hardware.
