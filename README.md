# Reanime

Clean-room Rust-powered Android rebuild scaffold replacing `OneNime.apk` (`com.onenime.app` v1.1.1, Flutter) with a lean **Rust core (`rusqlite` + `reqwest` + UniFFI) + thin native Kotlin/Jetpack Compose shell**.

## Included Files
- `docs/SPEC.md` — Clean-room architecture & behavioral specification derived from APK metadata/manifest/dependency audit.
- `docs/BUGS_AND_IMPROVEMENTS.md` — Verified packaging, permission, dependency, and performance defects found in `OneNime.apk` v1.1.1 with concrete fixes.
- `Cargo.toml` & `core/` — Idiomatic Rust core library with typed models, SQLite persistence (`rusqlite`), unified HTTP client (`reqwest` with timeouts/retry), and UniFFI interface (`reanime.udl`).
- `android/` — Minimal least-privilege `AndroidManifest.xml` and R8/ABI-split `build.gradle.kts` (`minSdk = 24`, `targetSdk = 36`).
- `.github/workflows/build-release.yml` — GitHub Actions CI pipeline to cross-compile Rust via `cargo-ndk`, generate UniFFI Kotlin bindings, and build the release APK.

## Build (Local or CI)
```bash
cargo test --workspace
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo install cargo-ndk
cargo ndk -t arm64-v8a -o android/app/src/main/jniLibs build --release -p reanime-core
```
