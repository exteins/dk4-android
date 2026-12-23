# dk4-android

Lightweight Android NDK C++ Win32 HLE runner for classic **Uncharted Waters IV: Power-Up Kit (`DH4PK.exe`, 32-bit Win32 x86)** — runs directly from user-supplied game files without bundling Wine or QEMU.

## Architecture

- **`core/`**: Portable C++17 HLE engine shared between the Linux x86_64 test harness and Android NDK (`libdk4core.so`).
  - Custom 32-bit IA-32 + x87 FPU interpreter (`x86_cpu.cpp`) with EIP hook support
  - PE32 loader (`pe_loader.cpp`) supporting `DH4PK.exe` + relocatable guest DLLs (`World0.dll`, `World1.dll`)
  - Minimal Win32 HLE (`KERNEL32`, `USER32`, `GDI32`, `DDRAW`, `DINPUT`, `OLE32`, `VERSION`, `IMM32`)
  - Direct Koei DLL HLE (`koeicda.dll`, `Koeidsnd.dll`, `DH4REG32.dll`, `_INMM.dll`)
- **`tools/`**: Linux x86_64 headless test harness (`dk4_harness`) for Milestone verification and frame PNG capture.
- **`app/`**: Thin Kotlin + Android NDK shell (`SurfaceView` + `JNI` + `AAudio`).

## Building the Linux Test Harness

```bash
cmake -S core -B build -DCMAKE_BUILD_TYPE=Release
cmake --build build -j
./build/dk4_harness --game-dir /path/to/DH4PK --dump-png out_title.png
```
