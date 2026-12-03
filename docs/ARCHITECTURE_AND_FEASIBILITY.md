# Nexus Switch — Architecture, Legal Constraints, Dependencies & Feasibility

## 1. Repository & Environment Inspection

Inspection of the workspace and container toolchain reveals the following verified facts:

- **Android Project Template**: Gradle Kotlin DSL (`AGP 9.1.1`, `Kotlin 2.4.21`, `compileSdk = 36`, `minSdk = 24`, `targetSdk = 36`), Jetpack Compose Material 3, Room `2.7.0` (KSP), Coroutines `1.10.2`, Robolectric `4.16.1`.
- **Host Build Container**: `x86_64` Linux, `ANDROID_SDK_ROOT=/opt/android/sdk`.
- **Installed SDK Components**: `build-tools/36.0.0`, `platforms/android-36`, `platforms/android-36.1`, `cmdline-tools/latest`, `platform-tools`.
- **Missing Native Toolchain**: **Android NDK (`ndk/`), CMake (`cmake/`), and `clang`/`clang++` are NOT installed in this build environment**, and no physical ARM64 device, ADB daemon, or Vulkan GPU ICD is attached.
- **Implication for Build Verification**: Adding an active `externalNativeBuild` CMake block to `app/build.gradle.kts` in this environment would cause Gradle configuration to fail. Therefore, the active Android APK builds and runs a pure Kotlin/JVM + Android SDK emulation core, while the optional NDK/Vulkan/Dynarmic C++ native bridge sources live under `native/` with full `CMakeLists.txt` ready to be enabled when built in an NDK-equipped toolchain.

---

## 2. Clean-Room Legal Constraints

Nexus Switch follows strict clean-room engineering rules:

1. **Zero Proprietary Assets**: No Nintendo Switch firmware, `prod.keys`, `title.keys`, bootloaders, system fonts, copyrighted game ROMs, or proprietary SDK headers are bundled or downloaded.
2. **User-Supplied Legitimate Setup**: Decryption keys (`prod.keys`) and legally dumped game images (`.nro`, `.nso`, `.nsp`, `.xci`, `.nca`) must be imported locally by the user via the zero-permission Android Storage Access Framework (`ActivityResultContracts.OpenDocument`).
3. **Zero ARM64EC Dependencies**: Target execution is strictly ARM64 guest on ARM64 Android host (`arm64-v8a`), with no Windows/ARM64EC translation layers.
4. **Google Play Policy Compliance**:
   - No `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`.
   - No runtime dynamic code loading (`.dex`, `.jar`, `.so` downloads).
   - Fully offline operation after user file import.

---

## 3. Modular Subsystem Architecture

```
com.example.nexus
├── core
│   ├── cpu        # ARM64 (AArch64) state, decoder, decoded basic-block cache, execution engine
│   ├── memory     # 4 KiB sparse page-table MMU, R/W/X permissions, exclusive atomic monitor
│   ├── kernel     # Horizon OS handle table, KThread cooperative/core scheduler, KMutex/KEvent, SVC dispatcher
│   ├── hle        # CMIF/HIPC IPC message parser, Service Manager (sm:), fsp-srv, vi:u, nvdrv, hid, audout:u, am
│   ├── loader     # NRO0 (+ ASET/NACP), NSO0 (+ LZ4), PFS0 (NSP), HFS0 (XCI), NCA3 header + AES-128-XTS key manager
│   ├── gpu        # Tegra X1 GPFIFO/pushbuffer parser, Maxwell shader -> SPIR-V translator, disk shader cache, Vulkan probe & framebuffer presenter
│   ├── audio      # Android AudioTrack 48 kHz PCM stereo ring-buffer engine
│   └── input      # Android KeyEvent/MotionEvent controller mapper + multi-touch Joy-Con/Pro overlay
├── data           # Room DB (games, per-game settings, diagnostic logs), key/save/shader cache storage
├── platform       # MediaTek/Mali/Adreno hardware probe, thermal-aware performance manager, micro-benchmarks
└── ui             # Material 3 Jetpack Compose UI (Library, Emulation Viewport, Hardware & Thermal, Diagnostics, Settings)
```

---

## 4. Build Dependencies

- **Jetpack Compose & Material 3**: UI, adaptive layouts (`WindowSizeClass`), canvas/bitmap framebuffer presentation.
- **Navigation Compose + `kotlinx-serialization` (or typed state backstack)**: Screen routing with `BackHandler`.
- **Room + KSP**: Persistent local database for imported games, play history, and per-game optimization profiles.
- **AndroidX DocumentFile / SAF**: Zero-permission access to user-chosen `.nro`, `.nsp`, `.xci`, `.keys`, and save exports.
- **JCA (`javax.crypto.Cipher`)**: Standard `AES/ECB/NoPadding` primitive used for clean-room AES-128-XTS NCA header decryption.
- **Robolectric + JUnit4 + Coroutines Test**: Automated JVM/Android verification of CPU execution, memory protection, container parsing, shader translation, Room persistence, and UI flows.

---

## 5. Technical Feasibility & Honest Subsystem Status Matrix

| Subsystem | Implementation in Active APK | Hardware / NDK Boundary |
| :--- | :--- | :--- |
| **AArch64 CPU Core** | Real 64-bit register file, PSTATE, SIMD register state, AArch64 decoder, decoded basic-block cache & interpreter | Native ARM64-to-ARM64 JIT (`mmap` `PROT_EXEC` emitter) requires NDK C++ + physical `arm64-v8a` device testing |
| **Guest MMU** | Real 4 KiB 2-level sparse page table, `R/W/X` permission traps, exclusive monitor | Host `SIGSEGV` fastmem guard pages require NDK C++ `sigaction` |
| **Horizon Kernel & SVCs** | Real HandleTable, KThread scheduler, KEvent/KMutex, 20+ SVCs, CMIF/HIPC IPC parser | Full commercial title boot requires dozens more Horizon IPC services & kernel edge cases |
| **Binary & Container Loaders** | Real `NRO0` (incl. `ASET`/`NACP`), `NSO0` (+ LZ4), `PFS0`, `HFS0`, `NCA3` header & `prod.keys` AES-XTS | Full RomFS / encrypted NCA section extraction requires complete key derivation chain |
| **GPU & Shaders** | Real GPFIFO/pushbuffer parser, Maxwell SPH/shader -> SPIR-V word emitter, disk shader cache, Block-Linear de-swizzler, Compose/Bitmap FB presenter | Hardware Vulkan (`VkDevice`, `VK_KHR_pipeline_library`, Mali/Adreno driver workarounds) provided as `native/` C++ blueprint; cannot compile/run Vulkan ICD in this NDK-less container |
| **Audio & Input** | Real `AudioTrack` 48 kHz stereo PCM output, physical controller axis/key mapper, touch overlay | Real hardware latency tuning requires physical Android device testing |
| **Thermal & Hardware Probe** | Real Android `PowerManager` thermal listener, CPU core/SoC/Mali/Adreno detection, adaptive resolution scaler | MediaTek/Mali real-world thermal throttling curves require physical device telemetry |
| **Compatibility & FPS Claims** | **None claimed.** Only real measured micro-benchmarks and self-hosted clean-room AArch64 `.nro` execution are reported | Commercial Switch game compatibility is explicitly **untested** and **not claimed** without physical ARM64 hardware verification |
