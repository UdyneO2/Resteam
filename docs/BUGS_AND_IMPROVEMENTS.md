# Functional, Packaging & Performance Audit (`BUGS_AND_IMPROVEMENTS.md`)

All findings below are verified strictly from `OneNime.apk` v1.1.1 metadata, zip layout, SHA-256 asset hashes, `FontManifest.json`, `NOTICES.Z`, and `AndroidManifest.xml`.

## 1. Incomplete Multi-ABI Native Libraries — **Critical**
- **Evidence:** `lib/arm64-v8a/` ships `libflutter.so` (11.3 MB) and `libapp.so` (9.2 MB), whereas `lib/armeabi-v7a/` (0.08 MB, 3 files) and `lib/x86_64/` (0.12 MB, 3 files) only ship stray helper libraries (`libdartjni.so`, `libandroidx.graphics.path.so`, `libdatastore_shared_counter.so`) with no `libflutter.so` or `libapp.so`.
- **Impact:** Runtime/install failures on 32-bit ARM or x86_64 devices/emulators and unnecessary dead bytes in universal APKs.
- **Reanime Fix:** Explicit `splits { abi { ... } }` configuration in `android/app/build.gradle.kts` paired with matching `cargo-ndk` targets (`arm64-v8a`, optionally `armeabi-v7a`).

## 2. Overly Broad Android Permissions — **High**
- **Evidence:** `AndroidManifest.xml` declares `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`, `REQUEST_INSTALL_PACKAGES`, `USE_BIOMETRIC`, `USE_FINGERPRINT`, and `POST_PROMOTED_NOTIFICATIONS`.
- **Impact:** Poor privacy posture, unnecessary runtime prompts, and Play Store policy friction.
- **Reanime Fix:** Least-privilege manifest keeping only `INTERNET`, `ACCESS_NETWORK_STATE`, and `POST_NOTIFICATIONS`.

## 3. Heavy Runtime & DEX Footprint — **High**
- **Evidence:** `libflutter.so` (11.3 MB) + `libapp.so` (9.2 MB) + `classes.dex` (7.89 MB) account for ~28.4 MB uncompressed before assets.
- **Impact:** Larger download, slower cold start, and higher baseline RAM on budget ARM64 devices.
- **Reanime Fix:** Replace Flutter/Dart runtime with a stripped Rust core (`opt-level = "z"`, `lto = true`, `strip = true`, `panic = "abort"`) and thin native Kotlin/Compose UI with R8 full mode shrinking.

## 4. Duplicate Bundled Static Images — **Medium**
- **Evidence:** 20 images (2.97 MB) are hardcoded inside `assets/flutter_assets/assets/images/`, including two exact SHA-256 duplicates:
  - `collage/c_5.jpg` == `home/trending_2.jpg` (157,696 bytes duplicated)
  - `home/continue_thumb.jpg` == `home/trending_0.jpg` (146,066 bytes duplicated)
- **Impact:** ~303.7 KB wasted strictly on duplicate bytes, plus 2.67 MB of static catalog imagery baked into the APK.
- **Reanime Fix:** Zero hardcoded catalog images in the APK; fetch and cache images dynamically on disk with bounded LRU eviction.

## 5. Dual HTTP Client Libraries — **Medium**
- **Evidence:** `NOTICES.Z` includes both `dio` and `http` Dart packages simultaneously.
- **Impact:** Bloated binary and inconsistent timeout/retry/error-handling behavior across features.
- **Reanime Fix:** Single unified `reqwest` client inside `core/src/network.rs` with enforced connect/read timeouts, bounded retries with exponential backoff, and typed `ReanimeError` enum.

## 6. Three Bundled Icon Font Families — **Low–Medium**
- **Evidence:** `FontManifest.json` ships `MaterialIcons-Regular.otf`, `lucide.ttf`, and `CupertinoIcons.ttf` simultaneously.
- **Impact:** Redundant font assets and inconsistent visual language across screens.
- **Reanime Fix:** Use vector icons from a single Material Symbols / Material Icons Extended subset stripped by R8.

## 7. Fragment Shader GPU Overhead — **Low–Medium**
- **Evidence:** `assets/flutter_assets/shaders/liquid_glass.frag` (85.4 KB) is bundled alongside Flutter's default shaders.
- **Impact:** Risk of frame drops on budget GPUs when real-time glass/blur shaders run continuously during scrolling.
- **Reanime Fix:** Native Compose translucency with automatic static-surface fallback on low-RAM/low-end devices.

## 8. Debug Metadata Shipped in Release APK — **Low**
- **Evidence:** `DebugProbesKt.bin` (1,728 bytes) is packaged inside the APK root.
- **Impact:** Minor release packaging hygiene gap.
- **Reanime Fix:** Exclude `DebugProbesKt.bin` and unused `META-INF/*.version` bloat via Gradle `packaging.resources.excludes`.
