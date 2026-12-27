# Reanime — Clean-Room Specification (`SPEC.md`)

Source baseline inspected (metadata, manifest, assets, and open-source `NOTICES.Z` only; no binary decompilation performed):
- **Original App:** `OneNime` (`com.onenime.app`)
- **Version:** `1.1.1` (`versionCode = 8`)
- **SDK Targets:** `minSdkVersion = 24`, `targetSdkVersion = 36`, `compileSdkVersion = 36` (Android 16)
- **Original Size:** ~28 MB compressed (~32.1 MB uncompressed across 552 files)
- **Original Stack:** Flutter (`libflutter.so` 11.3 MB, `libapp.so` 9.2 MB, `libdartjni.so`), AGP 9.1.1, Firebase (Auth, Firestore, Messaging), Google Sign-In/Credentials, `sqflite`, `dio` + `http`, `flutter_riverpod`, `go_router`, `webview_flutter_android`, `flutter_secure_storage`, `cached_network_image`, `connectivity_plus`, `open_filex`, and custom `liquid_glass.frag` shader.

## Target Reanime Identity
- **App Name:** `Reanime`
- **Package Name:** `com.reanime.app`
- **Architecture:** Rust Core (`reanime-core`) + UniFFI + Thin Kotlin/Jetpack Compose UI (Material 3)

## Functional Scope (Clean-Room Modules)
1. **Home & Discovery Feed:** Hero banner, continue-watching row, trending grid, and paginated catalog with pull-to-refresh and offline cache fallback.
2. **Search & Filtering:** Debounced search by title, genre, status, and release season backed by local SQLite FTS cache.
3. **Series Detail & Episode List:** Metadata summary, synopsis, episode progress tracking, bookmarking/watchlist toggle, and release notification subscription (channel: `reanime_episode_releases`).
4. **Watch History & Progress Sync:** Local-first SQLite storage (`watch_progress`, `watchlist`, `catalog_cache`) with optional user-configured cloud sync backend.
5. **Settings & Diagnostics:** Data source configuration (bring-your-own authorized API endpoint), cache management, notification toggle, and theme preference (with optional low-GPU mode replacing heavy fragment shaders).

## Data Contracts (Rust Core)
- `AnimeSummary`: `id`, `title`, `cover_url`, `status`, `episode_count`, `rating`, `updated_at`
- `EpisodeProgress`: `anime_id`, `episode_number`, `position_secs`, `duration_secs`, `completed`, `updated_at`
- `WatchlistEntry`: `anime_id`, `added_at`, `notify_releases`
- `CacheEntry`: `cache_key`, `payload_json`, `expires_at`

## Platform Integrations
- Notifications (`POST_NOTIFICATIONS`, Android 13+) for new episode releases.
- Connectivity awareness (`ACCESS_NETWORK_STATE`) to switch cleanly between online fetch and offline cache.
- Optional biometric app lock kept behind AndroidX BiometricPrompt (not required at install time).
