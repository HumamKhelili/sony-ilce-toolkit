# Milestone 3 (M3) — Pure-RAM Injection Design & Safety Contract 

> **Status:** IMPLEMENTED & PHYSICALLY VALIDATED (M3 v1 userspace pure-RAM passed on `ILCE-7RM3` fw `3.10` on `2026-12-23`, `app-debug.apk` SHA-256 `4117DC6A0A3F3F609956D5A64119C6DEF5A24ADC930115B7117B5C36380F349E`; see `docs/M3_PHYSICAL_VALIDATION.md`). Battery pull required to unload (power switch OFF/ON does not clear RAM).
> **Target:** Sony `ILCE-7RM3` (A7R III) **firmware `3.10` only**.
> **Baseline:** `main` @ `35409ec` (M2 physically validated read-only on `ILCE-7RM3` fw `3.10`, realme C85 Pro `RMX5555` / Android 15, APK SHA-256 `034EB48109D72AECBABD31CE6584BB4F53A041735833ED9AF7E92E547DD3B21D`).
> **M1 Anchor:** `80ff40c93e025ff1cfa79036949ae5a15a9509ab` (`7r3tk.apk`, 17,297,549 bytes, SHA-256 `748C6EE327CAB7154B32217E356929D2F6F70F5CD0C483B79417C6EC55B91E1D`).
> **Upstream Reference:** `Kevin2651486613/a7r3-ram-extension-menu` (fork: `HumamKhelili/a7r3-ram-extension-menu`; GPL-3.0, vendored `tools/vendor/pmca/` is MIT — see `LICENSE` and `THIRD_PARTY_NOTICES.md`).

---

## 1. Scope & Hard Non-Goals

M3 v1 performs a **userspace, pure-RAM `dlopen()`** of the bundled `demo_native_tab7_ram_en.so` into the camera's running `im.elf` process via `/tmp_bt` (`tmpfs`), with **zero flash writes** and **zero persistent modifications**.

### In Scope (M3 v1)
- Explicit user confirmation gate before any camera-side mutation.
- Transient `/tmp_bt` `tmpfs` resize/mount to `16M` (RAM-only; resets on camera power-cycle) and best-effort wake lock write.
- Senser `FileControl` (`0xFF01`) upload over `ep=0` with MD5 pre-check, MD5 readback, and `chmod 700` verification.
- Pure-Kotlin emission of the four freestanding ARM32 helper ELFs (`sdk_show_hex`, `sdk_mem_writer`, `sdk_mmap`/`sdk_cflush`/`sdk_munmap`, `sdk_dlopen`) + `dlopen` stub — **no Python, Keystone, or LLVM runtime inside the APK**.
- Dedicated `M3Orchestrator` sharing the existing single-thread USB executor with `M1Orchestrator` and `M2SessionManager`.
- Fail-closed abort, safe teardown leaving `activeConnection` intact for `StopSenser`, and explicit post-load `/tmp_bt/addon.log` readout.

### Explicitly Out of Scope (M3 v1)
- **Kernel modules (`insmod`):** `a7r3_fl4.ko`, `a7r3_lut_probe.ko`, `a7r3_bulb14.ko`, `a7r3_staple.ko` (`vermagic=3.0.27_nl-rt106+ SMP preempt mod_unload ARMv7`). No kernel-space hooking or `sys_call_table` patching.
- **Dual-HUD payload:** `gen_dual_hud_payload.py` / `/tmp_bt/dual_hud_payload.bin` (2,392 bytes, `DHUD` header `0x44554844` + 2,380 B patched `viewStlrec.uxc`). `deploy_ram.py` degrades gracefully without it; skipping avoids an extra camera system-file read on the first live load.
- **Forbidden Senser opcodes:** `SONY_PFUNC_MemoryDump` (`0xFF03`), `SONY_FILE_CONTROL_DELETE` (`3`), and `AdjustControl` backup writes/saves (`0x603`).
- **Firmware/flash writes:** Never write outside `/tmp_bt/<filename>`, never modify `/usr`, `/lib`, `/sbin`, `/etc`, or camera NVRAM.
- **Premature replacement of `NotImplementedInjectionService`:** Keep `lib/features/injection/domain/injection_service.dart` defaulting to its fail-safe stub until M3 passes physical camera validation.

---

## 2. Entry Preconditions & Required User Gate

Before `M3Orchestrator` may execute step 1 of the pipeline:

1. **M2 session ready:** Active `0x054C:0x0336` session authenticated and verified (`M2_READY`) with `PING` passed.
2. **Strict device & firmware identity:** Camera confirmed as `ILCE-7RM3` (via `ProductInfo(1,1)` or `/version.txt` build map prefix `37113`) running firmware `3.10`. Any mismatch or missing source fails closed (no `--force` bypass in production UI).
3. **Explicit confirmation modal (every run):** M3 performs two transient OS mutations that M2 intentionally avoided:
   - `echo -n 'keepalive' > /sys/power/wake_lock 2>/dev/null || true`
   - `mount -o remount,size=16M /tmp_bt` (or `mount -t tmpfs -o size=16M none /tmp_bt` only if `/tmp_bt` is unmounted **and** `[ -d /tmp_bt ]` succeeds).
   The UI must explain both mutations, note that loaded `.so` code cannot be unloaded without a **power-cycle**, and require explicit user confirmation (never run silently on connect/startup).
4. **Local payload hash lock:** Verify `assets/payloads/demo_native_tab7_ram_en.so` before touching USB:
   - Size: `469,500` bytes (`4,096 <= size <= 4,194,304`).
   - SHA-256: `5CFC25D8917D77E74C11F0E68EDD03676D1D1675D4608FE31B5E3EBFF23CC70A` (upstream commit `14108e6af05f4d2362d2b538cb6fdc114e3b24c3`).
   - ELF header: `\x7fELF`, class `1` (ELF32), data `1` (little-endian), `e_type = 3` (`ET_DYN`), `e_machine = 40` (`EM_ARM`).

### Why `/tmp_bt` Must Be Expanded
Physical M2 validation measured the camera's default `/tmp_bt` mount as:
```text
none /tmp_bt tmpfs rw,sync,dirsync,noatime,size=1024k 0 0
```
Applying `deploy_ram.py`'s headroom formula:
- `need_bytes = 469,500 + 4,096 = 473,596`
- `need_kb = (473,596 // 1024) + 1,024 = 462 + 1,024 = 1,486 KB`

`1,486 KB > 1,024 KB`, and loading a second slot without rebooting requires another ~459 KB of `tmpfs`. Remounting to `16M` keeps everything RAM-backed while avoiding out-of-space failures.

---

## 3. Verified Wire Protocols & Binary Formats

### 3.1 Senser File Transfer (`ep=0`, shared with M2)
Source: `tools/vendor/pmca/platform/backend/senser.py`, `tools/vendor/pmca/usb/sony.py`.

- **Endpoint & sequence:** Runs on **`ep=0`** (`epIn[0]` / `epOut[0]`), **not** the `ep=1` terminal shell. Must share M2's live 16-bit `sequence` counter (wraps mod `0x10000`).
- **Constants (`0x0336`):** `SenserMinSize = 0`, `SenserChunkSize = 0x8000` (32 KB), `SenserMaxSize = 0x100000` (1 MiB).
- **`pFunc`:** `SONY_PFUNC_FileControl = 0xFF01`.
- **`FileControlHeader` (4 bytes, little-endian):** `cmd: uint16`, `filenameSize: uint16` (`SONY_FILE_CONTROL_WRITE = 1`, `SONY_FILE_CONTROL_READ = 2`).
- **Filename encoding quirk (preserve verbatim):**
  - Encode as `latin1` (ASCII subset permitted by path regex).
  - Append `4 - (len(bytes) % 4)` zero bytes (always 1..4 trailing NUL bytes, keeping 4-byte alignment even when length is already a multiple of 4).
- **Packet payload:** `FileControlHeader + paddedFilename + data` (M3 v1 enforces `<= 0x100000` per upload or runs the exact `sendSenserPacket` loop).
- **Success check:** `header.response == 1`; any other value aborts.
- **Upload protocol (`upload_tmpbt`):**
  1. Path matches `^/tmp_bt/[A-Za-z0-9._-]+$` and does not contain `".."`.
  2. Data is non-empty and `<= 8 * 1024 * 1024` bytes.
  3. Compute local MD5; check `if [ -f <path> ]; then /bin/busybox md5sum <path>; fi`. Skip transfer only if output matches `<md5>\s+<path>` exactly.
  4. Otherwise call `writeFile(<path>, data)` and re-read `/bin/busybox md5sum <path>`. Abort on mismatch.
  5. If `executable == true`, run `/bin/busybox chmod 700 <path>; echo RC_$?` and require `RC_0`.

### 3.2 Freestanding ARM32 ELF Wrapper (`ram_loader/__init__.py`)
- `DEFAULT_ENTRY = 0x10100`.
- Total header size: `256` zero-initialized bytes before `code`.
- `e_ident[0..6] = \x7fELF\x01\x01\x01` (ELF32, LE, version 1; bytes `7..15` zero).
- ELF header fields at offset `16..51` (little-endian; confirm exact `struct.pack_into` format literal `<HHIIIIIHHHHHH` visually against `tools/ram_loader/__init__.py` when generating golden vectors, since notebook extraction clipped `<`):
  - `e_type = 2` (`ET_EXEC`), `e_machine = 40` (`EM_ARM`), `e_version = 1` (`EV_CURRENT`)
  - `e_entry = entry` (`0x10100`), `e_phoff = 52`, `e_shoff = 0`, `e_flags = 0x05000000` (`EF_ARM_EABI_VER5`)
  - `e_ehsize = 52`, `e_phentsize = 32`, `e_phnum = 1`, `e_shentsize = 0`, `e_shnum = 0`, `e_shstrndx = 0`
- Single `PT_LOAD` program header at offset `52` (`<8I`):
  - `p_type = 1`, `p_offset = 256`, `p_vaddr = entry`, `p_paddr = entry`
  - `p_filesz = len(code)`, `p_memsz = len(code)`, `p_flags = 7` (`PF_R|PF_W|PF_X`), `p_align = 4096`
  - (`p_offset % 4096 == p_vaddr % 4096 == 0x100`.)
- Output: `header (256 B) + code`.

### 3.3 Firmware 3.10 Offsets & Required `im.elf` Libraries
Source: `tools/deploy_ram.py`.

- Required `r-xp` mappings in `/proc/<pid>/maps`:
  - `/libc-2.11.2.so`
  - `/libdl-2.11.2.so`
  - `/libObj.so`
  - `/viewUnified2.so`
  - `/libBizFw.so`
  - `/libInfraFsys.so`
- Offsets relative to `r-xp` base:
  - `LIBC_SVC_OFF = 0x00024F78` (verified at runtime to contain ARM `svc #0` = `0xEF000000`)
  - `LIBDL_DLOPEN_OFF = 0x00000BC9` (Thumb bit set — invoked via `blx r3`)
  - `LIBDL_DLERROR_OFF = 0x00000E05` (Thumb bit set — invoked via `blx r3`)

### 3.4 Helper ELF Exit Codes & Internal Guards

| Helper Path | Purpose | Internal Budget & Key Guards | Exit Codes |
| :--- | :--- | :--- | :--- |
| `/tmp_bt/sdk_show_hex` | Reads `1..256` bytes from `/proc/<pid>/mem` at `<hex_addr>` as lowercase hex | `SYS__llseek` (140) + chunked `SYS_read` (3) | `0` OK, `1` argc < 3, `2` bad addr/len, `3` open, `4` lseek, `5` read/short EOF, `6` stdout write |
| `/tmp_bt/sdk_mem_writer` | Writes `<input_file>` to `/proc/<pid>/mem` at `<hex_addr>` | Direct `O_WRONLY` + `_llseek` + `write`; falls back to `ptrace` (`PEEKDATA`/`POKEDATA`) only on `-EPERM/-EIO/-EACCES/-EINVAL` at open or byte offset `0` | `0` OK, `1` argc < 3, `2` bad addr/null path, `3` open input, `4` open mem / rewind, `5` lseek, `6` read input, `7` write mem, `8` ptrace attach/wait, `9` peek/poke |
| `/tmp_bt/sdk_mmap`, `sdk_cflush`, `sdk_munmap` | Runs one syscall (`192`, `0xF0002`, `91`) at `libc_base + 0x24F78` via `ptrace` | `60 × 20 ms = 1.2 s` wait budget; checks `SIGSTOP` (19), `CPSR & 31 == 16` (USR), `*svc == 0xEF000000`, `PTRACE_O_TRACESYSGOOD`, stop `133`, `pc == svc + 4`, `r7 == nr`, byte-for-byte 18-reg restore readback | `0` OK, `20` attach/sigaction, `21` initial stop/GETREGS/mode/svc/opts, `22`/`23` syscall stop, `24` stdout != 9 B, `27` unexpected initial signal; **hangs in `SIGSTOP` on `recovery_failed`** |
| `/tmp_bt/sdk_dlopen` | Redirects stopped `im.elf` thread to `dlopen` stub with private stack `alloc_base + 0xF800` | `250 × 20 ms = 5.0 s` wait budget; checks `SIGSTOP` (19), USR mode, clears mode/Thumb bits (`bic 0x0600fc20`), expects `SIGTRAP` (5) at `trap_addr` (`bkpt #0` = `0xE1200070`), byte-for-byte 18-reg restore readback | `0` OK, `20` attach/sigaction, `21` initial stop/GETREGS/mode, `22` SETREGS/CONT, `25` unexpected signal / wrong PC; **hangs in `SIGSTOP` on `recovery_failed`** |

### 3.5 `dlopen` Stub Layout (`0x210` bytes at `alloc_base`)
- `+0x000..+0x0FF`: ARM code calling `dlopen(path_addr, RTLD_NOW=2)`, storing return `handle` at `+0x200` and `0` at `+0x204`; if `handle == 0`, calls `dlerror()` and stores pointer at `+0x204`; ends with `bkpt #0` (`0xE1200070`).
- `+0x100..+0x1FF`: NUL-terminated ASCII path (e.g., `/tmp_bt/addon_ram.so`).
- `+0x200..+0x203`: `handle` (`uint32` LE).
- `+0x204..+0x207`: `dlerror_ptr` (`uint32` LE).

---

## 4. End-to-End Execution Pipeline

1. **Validate local `.so`:** ELF32 LE `ET_DYN` `EM_ARM`, size bounds, exact SHA-256 match.
2. **Wake lock & `/tmp_bt` setup (gated by user modal):**
   - Write `'keepalive'` to `/sys/power/wake_lock` (best-effort).
   - Check `/bin/busybox grep ' /tmp_bt ' /proc/mounts`:
     - If already `tmpfs` (`^\S+\s+/tmp_bt\s+tmpfs\s`): `mount -o remount,size=16M /tmp_bt`.
     - If unmounted: require `if [ -d /tmp_bt ]; then echo DIR_OK; fi`, then `mount -t tmpfs -o size=16M none /tmp_bt`.
     - If mounted as anything other than `tmpfs`: **ABORT immediately** (flash protection).
   - **Re-verify** `/proc/mounts` shows `tmpfs` at `/tmp_bt` **and** `df -k /tmp_bt` free KB `>= (len(so) + 4096) // 1024 + 1024` (note: on `ILCE-7RM3` fw `3.10`, BusyBox lacks `df` — observed `ash: df: not found` / `df: applet not found` — so `M3Orchestrator` falls back to validating `tmpfs` + `/proc/mounts` `size=` >= `tmpbtNeedKb` and records a free-space-unverified warning, matching upstream `deploy_ram.py`).
3. **Verify `im.elf` & maps:** Dynamic `pidof im.elf` (single numeric PID in `10..2000`, `/proc/<pid>/comm == "im.elf"`, `/proc/<pid>/exe` ends with `/im.elf`; log note if `!= 158`). Confirm all 6 `REQUIRED_IM_LIBS` exist as `r-xp` entries in `/proc/<pid>/maps`.
4. **Upload I/O helpers:** `sdk_show_hex` (`source = /proc/<pid>/mem`, `max_bytes = 256`) and `sdk_mem_writer` (`pid`), `chmod 700`.
5. **Markers & slot selection:**
   - `rm -f /tmp_bt/addon_quit /tmp_bt/addon_off; : > /tmp_bt/addon_arm` (and `: > /tmp_bt/addon_open` only if `openNow == true`, else `rm -f /tmp_bt/addon_open`).
   - Pick first candidate absent from `/proc/<pid>/maps`: `/tmp_bt/addon_ram.so`, then `/tmp_bt/addon_ram_2.so` .. `/tmp_bt/addon_ram_31.so`. Abort if all 31 slots are mapped (reboot required).
   - Upload payload to selected slot (`chmod 700`).
6. **Remote `mmap2` (64 KB RWX):** Upload & run `sdk_mmap` for `syscall 192` `(0, 0x10000, 7, 0x22, 0xFFFFFFFF, 0)` (shell timeout `15 s`). Require `SVC_RC_0`, `alloc_base != 0`, `(alloc_base & 0xFFF) == 0`, `alloc_base < 0xBF000000`, and not `-errno` (`>= 0xFFFFF001`).
7. **Write stub & `cacheflush`:** Build `0x210`-byte stub, upload `/tmp_bt/sdk_stub.bin`, run `sdk_mem_writer 0x<alloc_base> /tmp_bt/sdk_stub.bin; echo WR_$?` (require `WR_0`), then upload & run `sdk_cflush` for `0xF0002` `(alloc_base, alloc_base + 0x1000, 0)` (require `SVC_RC_0`, shell timeout `15 s`).
8. **Remote `dlopen`:** Upload & run `sdk_dlopen` (`stub_addr = alloc_base`, `stack_top = alloc_base + 0xF800`, `trap_addr`), shell timeout **`20 s`**. Require `DL_RC_0`. Read 8 bytes at `alloc_base + 0x200` via `sdk_show_hex`; abort if `handle == 0` (optionally reading bounded bytes at `dlerror_ptr` for logging if non-zero).
9. **Cleanup (`finally` — conditional on no ptrace timeout!):** Only if no prior `ptrace` helper timed out, upload & run `sdk_munmap` for `syscall 91` `(alloc_base, 0x10000)`.
10. **Log tail & USB teardown:** Read `/bin/busybox tail -n 30 /tmp_bt/addon.log 2>/dev/null || echo '(no log)'`. Release Interface 0 **without** calling `conn.close()` so `StopSenser` stays usable.

---

## 5. Failure Handling & Recovery Semantics

### Critical Hazard: Do NOT `munmap` After a `ptrace` Timeout
Both `build_remote_svc_elf` and `build_remote_dlopen_elf` intentionally call `kill(getpid(), SIGSTOP)` (`recovery_failed`) if register restore/readback, `wait4` polling, or `PTRACE_DETACH` fails—freezing the helper and `im.elf` instead of resuming a corrupted thread.

- **Rule:** If Android's shell command times out (or drops output without a clean `SVC_RC_*` / `DL_RC_*` marker) during `sdk_mmap`, `sdk_cflush`, or `sdk_dlopen`, set a session-poisoned flag, **skip `sdk_munmap` completely**, release Interface 0 (keep `activeConnection` intact if still responsive), and instruct the user to **power-cycle the camera**.

### Truthful Recovery Controls
| Action | Actual Effect |
| :--- | :--- |
| `: > /tmp_bt/addon_quit` | Politely asks the running add-on loop to exit. Does **not** `dlclose()` or unmap `addon_ram*.so`. |
| `StopSenser` (`0x43, 1, 0xC800, 0x2855`) | Switches USB back from `0x0336` to `0x0BFF` so you can unplug and open `MENU -> 7th tab`. Does **not** unload RAM code. |
| **Camera power-cycle (battery pull if frozen)** | Only full reset: wipes `/tmp_bt`, clears all `addon_ram*.so` mappings from `im.elf`, resets slot counter to 1, and releases `/sys/power/wake_lock`. |

---

## 6. Architecture, State Machine & Licensing

### Android Kotlin Layer (`com.example.myapplication.camera`)
- **`M3Orchestrator.kt`** (separate from `M2SessionManager.kt`; shares the single-thread USB executor and enforces mutual exclusion with M1/`StopSenser` and M2).
- **`SenserFileTransfer.kt`**: Pure-Kotlin `SONY_PFUNC_FileControl` (`0xFF01`) encoder/decoder using M2's active `sendSenserPacket` / `sequence` counter.
- **`M3Validation.kt`**: Pure-Kotlin validators & parsers (`validateTmpbtPath`, `validateTmpbtData`, `validateArm32SharedElf`, `selectAddonSlot`, `parseSyscallResult`, `parseDlopenResult`, `tmpbtNeedKb`).
- **`Arm32ElfBuilder.kt`**: Pure-Kotlin static emitter for `wrapArmElf`, `sdk_show_hex`, `sdk_mem_writer`, `remote_svc`, `dlopen_stub`, and `remote_dlopen` (verified byte-for-byte against Python/Keystone golden vectors).
- **Explicit states (`M3State`):** `IDLE`, `AWAITING_CONFIRMATION`, `VALIDATING_LOCAL_SO`, `PREPARING_TMPBT`, `VERIFYING_TARGET_PROCESS`, `UPLOADING_HELPERS`, `UPLOADING_PAYLOAD`, `ALLOCATING_STUB_PAGE`, `WRITING_STUB`, `FLUSHING_ICACHE`, `CALLING_DLOPEN`, `VERIFYING_HANDLE`, `CLEANING_STUB_PAGE`, `READING_LOG`, `M3_LOADED`, `FAILED`, `POISONED_REBOOT_REQUIRED`, `CANCELLED`.
- **UI/Dart:** Keep `NotImplementedInjectionService` unchanged until physical M3 validation passes. Persist diagnostic logs only in app-private storage (`filesDir` / `cacheDir`).

### Licensing Hygiene
**Resolved (2026-12-21):** `sony-ilce-toolkit` is licensed under **GPL-3.0** (top-level [`LICENSE`](../LICENSE)), aligning with upstream `Kevin2651486613/a7r3-ram-extension-menu` and its maintained fork (`https://github.com/HumamKhelili/a7r3-ram-extension-menu/`). Verbatim MIT attribution for `ma1co/Sony-PMCA-RE` (`tools/vendor/pmca/LICENSE-MIT.txt`, `Copyright (c) 2015 ma1co`) and corresponding-source details for the bundled `demo_native_tab7_ram_en.so` (`14108e6af05f4d2362d2b538cb6fdc114e3b24c3`) are recorded in [`THIRD_PARTY_NOTICES.md`](../THIRD_PARTY_NOTICES.md). M3 ports of `deploy_ram.py`, `tools/ram_loader/*`, and derived golden vectors are covered under GPL-3.0.

---

## 7. Pre-Implementation Gates & Verification Matrix

1. **Golden test vectors (required before `Arm32ElfBuilder.kt`):** Run a local Python script against the upstream repo to capture exact SHA-256 + hex fixtures for:
   - `wrap_arm_elf` (also confirming exact `struct.pack_into` format string at offset `16`).
   - `build_show_hex_elf("/proc/158/mem", 256)`.
   - `build_mem_writer_elf(158)`.
   - `build_remote_svc_elf` (`mmap2`, `cacheflush`, `munmap`) for fixed sample inputs.
   - `build_dlopen_stub_bytes` and `build_remote_dlopen_elf` for fixed sample inputs.
   - One complete `SenserFileTransfer` `writeFile` wire frame (including 4-byte-multiple filename padding).
2. **Deterministic Android JVM unit tests** (zero `Thread.sleep`, zero live hardware):
   - Path regex & `..` rejection, size bounds, ELF32 LE `ET_DYN`/`EM_ARM` validation, SHA-256 mismatch rejection.
   - `tmpbtNeedKb` math (`469,500` -> `1,486 KB`), non-`tmpfs` abort, unmounted-without-dir abort.
   - Slot selection (`addon_ram.so`, `addon_ram_2.so`, ..., slot-31 exhaustion).
   - `parseSyscallResult` (`SVC_RC_0`, bad alignment, `>= 0xBF000000`, `-errno >= 0xFFFFF001`, malformed stdout).
   - Byte-for-byte golden comparison for `SenserFileTransfer` and all 4 helper ELFs + `dlopen` stub.
   - State-machine failure test proving `sdk_munmap` is **skipped** and state enters `POISONED_REBOOT_REQUIRED` on any `ptrace` helper shell timeout, and proving `activeConnection` is never closed.
3. **Separate reporting tiers:** Report (a) JVM tests, (b) Flutter tests/analyze, (c) Android device smoke check (`RMX5555`), and (d) physical `ILCE-7RM3` fw `3.10` validation separately. Never mark M3 physically validated until tested on camera (`MENU -> 7th tab` + clean power-cycle reset check).
