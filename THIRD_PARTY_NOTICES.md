# Third-Party Notices & Licensing

This repository (`sony-ilce-toolkit`) is licensed under the **GNU General Public License v3.0 (GPL-3.0)**; see the top-level `LICENSE` file for the full text.

---

## 1. Sony-PMCA-RE (MIT License)

Protocol constants, cryptographic keys, Service Mode authentication framing, and `FileControl` (`0xFF01`) transfer logic -- adapted into Kotlin from `tools/vendor/pmca/` inside `a7r3-ram-extension-menu` (`SenserKeys.kt`, `SenserAuthManager.kt`, `SenserServiceModeProtocol.kt`, and planned `SenserFileTransfer.kt`) -- originate from `ma1co/Sony-PMCA-RE` (`tools/vendor/pmca/LICENSE-MIT.txt`) and remain under the MIT License below:

```text
The MIT License (MIT)

Copyright (c) 2015 ma1co

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## 2. a7r3-ram-extension-menu (GPL-3.0)

* **Upstream Repository:** https://github.com/Kevin2651486613/a7r3-ram-extension-menu
* **Maintained Fork:** https://github.com/HumamKhelili/a7r3-ram-extension-menu/
* **License:** GNU General Public License v3.0 (`GPL-3.0`)
* **Scope Used / Referenced:**
  * Compiled extension payload bundled at `assets/payloads/demo_native_tab7_ram_en.so`.
  * Pure-RAM deployment design and upcoming M3 loader/orchestration ports derived from `tools/deploy_ram.py`, `tools/ram_loader/*`, and `mobile/*`.

### Corresponding Source for Bundled Binary Payload

* **Bundled File:** `assets/payloads/demo_native_tab7_ram_en.so`
* **Size:** `469,500` bytes
* **SHA-256:** `5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A`
* **Source Commit:** `14108e6af05f4d2362d2b538cb6fdc114e3b24c3` (upstream `Kevin2651486613/a7r3-ram-extension-menu`; maintained fork `HumamKhelili/a7r3-ram-extension-menu`)
* **Build Command:** `python tools/build_addon.py --locale en --out build/demo_native_tab7_ram_en.so`
* **Proprietary Firmware Build Inputs (Not Distributed):** Linking from source requires user-extracted Sony ILCE-7RM3 firmware 3.10 libraries (`libc-2.11.2.so`, `libdl-2.11.2.so`, `libpthread-2.11.2.so`, and optionally `viewStlrec.uxc` for dual-HUD generation). Those files are proprietary Sony software and are **not** distributed in this repository or its releases; supply them locally via `A7R3_FW_LIB_DIR`, `--fw-lib-dir`, `firmware/lib`, or `extraction/files/lib`.

---

## 3. Modification Notice & Other Dependencies

* **2026-12-21:** Adopted top-level `GPL-3.0` licensing for `sony-ilce-toolkit`, added `THIRD_PARTY_NOTICES.md`, and documented fork source provenance at https://github.com/HumamKhelili/a7r3-ram-extension-menu/. Ongoing file-level changes and dates are tracked in git commit history.
* **Flutter / Dart & Android Dependencies:** Transitive pub and Gradle dependencies retain their respective open-source licenses as recorded in `pubspec.lock` and Gradle dependency metadata.
* **Trademarks / Non-Affiliation:** Not affiliated with, endorsed by, or sponsored by Sony Corporation. Sony, Alpha, and ILCE-7RM3 are trademarks of Sony Corporation. No Sony firmware binaries are distributed in this repository.
