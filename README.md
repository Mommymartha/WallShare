# 🎨 WallShare

WallShare is a social Android application (v2.0) that lets friends share and apply wallpapers to each other's Home and Lock screens automatically in the background, with optional password-protected **Forced Wallpaper Lock**, **Device Admin**, and **Settings Tamper Guard** controls. Built with Jetpack Compose, Supabase, Ktor OkHttp, Firebase Cloud Messaging, and WorkManager.

---

## ✨ Features

### 🔐 Authentication & Identity
* **Google Sign-In:** One-tap sign-in using Android's Credential Manager API.
* **Username & Password:** Create an account or sign in with username & password (`AuthRepository`).
* **Unique Handles:** Claim a unique `@username` handle with live availability & conflict handling.
* **Resilient Sessions:** Persistent auth via `SettingsSessionManager` with direct storage recovery in background workers and a confirmation dialog on sign-out.
* **Sign-Out Lock:** Signing out is blocked in `MainActivity` while **Forced Wallpaper Lock** is active.

### 👥 Social & Friends System
* **Live Search:** Instant username lookup.
* **Friend Requests:** Send, accept, reject, or cancel pending requests (with atomic mutual-request handling).
* **Friend Management:** View friends and unfriend at any time.

### 🚀 Multi-Friend Wallpaper Dispatch
* **Visual Picker:** Full-bleed image preview before sending.
* **Multi-Recipient Dispatch:** Send to one friend, multiple selected friends, or **Select All** concurrently with shared batch tracking.
* **Target Screen Selection:** Send specifically to the **Home Screen**, **Lock Screen**, or **Both**.

### ⚡ Reliable Background Delivery
* **Multi-Channel Wakeup:**
  1. **FCM High-Priority Data Push:** Dispatched via the `send-wallpaper-push` Deno Edge Function (both database webhook and direct client trigger in `WallpaperRepository.sendWallpaper`) to wake `WallShareMessagingService` for immediate execution (with an expedited `WallpaperWorker` fallback).
  2. **Supabase Realtime Broadcast & Polling (`WallpaperLockService`):** Live OkHttp WebSocket channel (`wallpaper_inbox_<userId>`) plus `postgres_changes` fallback, 8s foreground-service background check, and screen-wake (`SCREEN_ON` / `USER_PRESENT`) checks.
  3. **Periodic Reconciler (`WallpaperPollWorker`):** 15-minute WorkManager fallback that catches any missed updates after offline periods or deep Doze.
* **Reboot & Wake Resilience:** `BootReceiver` reschedules periodic polling; partial `WakeLock`s guard downloads and `WallpaperManager.setBitmap()` calls.
* **Smart Notifications:** Displays deduplicated per-request notifications showing who updated which screen (or if updates are paused).

### 🛡️ Wallpaper Lock & Anti-Tamper Protection (All Optional & Composable)
* **Password-Protected Forced Wallpaper Lock (`WallpaperLockService` + `WallpaperLockVault`):**
  * Uses a salted SHA-256 **security password** (minimum 4 characters, stored in `EncryptedSharedPreferences`).
  * Auto-applies the latest friend-sent Home & Lock wallpapers when activated (`WallpaperCatchupHelper.applyLatestFriendWallpapersForLock`) and backs them up in an encrypted-metadata local vault.
  * Detects manual wallpaper changes across 3 layers (`OnColorsChangedListener`, `ACTION_WALLPAPER_CHANGED`, and 1s `WallpaperManager` ID polling) and reverts unauthorized edits while seamlessly allowing incoming WallShare wallpapers (`runWithIncomingWallpaperLock`).
  * Resilient self-revival via `WallpaperLockReviverReceiver` (`USER_PRESENT`, `AlarmManager`, and `WorkManager` fallback).
* **Device Admin Protection (`WallShareDeviceAdminReceiver` & `DeviceAdminHelper`):**
  * Optional and independent of Wallpaper Lock — prevents app uninstallation and force-stopping from Android Settings.
* **Settings Tamper Guard (`WallShareSettingsGuardService` & `SettingsGuardHelper`):**
  * Optional parental-control `AccessibilityService` (+ optional `SYSTEM_ALERT_WINDOW` overlay) that intercepts Android Settings / Package Installer attempts to deactivate an active Device Admin, open WallShare App Info (Force Stop / Uninstall / Clear Data), uninstall WallShare, or disable the Accessibility guard — immediately closes Settings via `HOME` and shows a password overlay to either disable that setting directly or open WallShare.
* **One-Tap All Protections Toggle:** Enable or disable Wallpaper Lock, Device Admin, and Settings Tamper Guard together with a single password entry inside `WallpaperSettingsSheet`.

### 🖼️ Wallpaper History (Received & Sent)
* **Received & Sent Tabs:**
  * **Received:** Browse your latest **16** received wallpapers, cached locally for instant offline loading.
  * **Sent:** Browse all unpruned wallpapers you sent, grouped per send batch so multi-friend dispatches appear as a single card (`To @friend1, @friend2, ...`) with combined status badges (`Applied`, `2/3 Applied`, `Sent`, `Applying...`, `Failed`, `Expired`) and a per-recipient breakdown in the full-screen preview.
* **Download & Re-Apply:** Export any wallpaper to your gallery (`Pictures/WallShare`) via `MediaStore`, or re-apply it to Home, Lock, or Both screens.

### ⚙️ User Preferences & Storage Pruning
* **Selective Auto-Apply:** Toggle incoming updates independently for Home Screen and Lock Screen.
* **Auto-Pruning (`WallpaperRepository.pruneOldWallpapers`):** Keeps at most `16` received rows & Storage objects per receiver to avoid Supabase Storage bloat.
* **Battery Optimization Prompt:** Quick prompt on launch to exempt WallShare from aggressive vendor battery optimizations.

---

## 🏗️ Architecture & Delivery Flow

```mermaid
sequenceDiagram
    autonumber
    actor Alice as Sender (Alice)
    participant ClientA as Alice's WallShare App
    participant Supabase as Supabase (Storage, DB, Realtime)
    participant EdgeFunc as Edge Function (send-wallpaper-push)
    participant FCM as Firebase Cloud Messaging
    participant ClientB as Bob's WallShare App
    actor Bob as Receiver (Bob)

    Alice->>ClientA: Pick image & select recipients
    ClientA->>Supabase: 1. Upload image to private bucket & cache locally
    ClientA->>Supabase: 2. RPC send_wallpaper() -> PENDING row
    par Redundant Instant Triggers
        ClientA->>EdgeFunc: 3a. Invoke send-wallpaper-push
        Supabase->>EdgeFunc: 3b. DB webhook trigger
        ClientA->>Supabase: 3c. Realtime Broadcast (wallpaper_inbox_bob)
    end
    EdgeFunc->>FCM: 4. High-priority data message (request_id)
    FCM->>ClientB: 5. Wake device via WallShareMessagingService
    ClientB->>Supabase: 6. Verify session, fetch active request & download bytes
    ClientB->>ClientB: 7. Update Lock Vault & apply via WallpaperManager
    ClientB->>Supabase: 8. Mark COMPLETED & batch-prune 17th+ old wallpapers
    ClientB->>Bob: 9. Show notification ("New wallpaper from @alice!")
```

---

## 🛠️ Tech Stack

| Layer | Technology |
| :--- | :--- |
| **Language** | Kotlin `2.0.21` (Coroutines, Flow, Kotlinx Serialization) |
| **UI Framework** | Jetpack Compose + Material 3 (Dark Theme) |
| **Architecture** | MVVM + Repository Pattern + `AppContainer` DI |
| **Backend & Realtime** | [Supabase](https://supabase.com/) (`supabase-kt 3.0.3`: Auth, Postgrest, Storage, Realtime) + Deno Edge Functions |
| **Networking** | Ktor `3.0.2` (`ktor-client-okhttp` for WebSockets & HTTP) |
| **Push Notifications** | Firebase Cloud Messaging (FCM HTTP v1 API) |
| **Background Execution** | Android WorkManager (Expedited + 15m Periodic Sync) + Foreground Service + Accessibility Service |
| **Security** | `EncryptedSharedPreferences` (`security-crypto`), salted SHA-256 passwords, `DevicePolicyManager` |
| **Image Loading & Export** | Coil Compose + Android `MediaStore` |
| **Authentication** | Android Credential Manager (Google ID Token) + Username/Password Auth |

---

## 📁 Project Structure

```text
WallShare/
├── app/
│   ├── build.gradle.kts                             # App config (versionCode 2 / 2.0, BuildConfig, optional signing)
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/wallshare/app/
│       │   ├── MainActivity.kt                      # Compose root, auth routing, sign-out lock, foreground catch-up
│       │   ├── AppContainer.kt                      # Dependency injection container
│       │   ├── WallShareApplication.kt              # App startup, WorkManager schedule, Lock Service restore
│       │   ├── auth/                                # AuthRepository & AuthViewModel
│       │   ├── data/                                # SupabaseClientProvider & shared models
│       │   ├── friends/                             # FriendsRepository, FriendsViewModel
│       │   ├── notifications/                       # WallShareMessagingService, DeviceRepository, BootReceiver
│       │   ├── ui/
│       │   │   ├── components/                      # WallpaperSettingsSheet, FriendListItem, RequestItems
│       │   │   ├── screens/                         # Login, Username, Friends, SendWallpaper, WallpaperHistory
│       │   │   └── theme/                           # Dark theme colors & typography
│       │   └── wallpaper/
│       │       ├── WallpaperModels.kt               # Request rows, history & SentRecipientStatus models
│       │       ├── WallpaperRepository.kt           # RPCs, push/broadcast notify, Received/Sent history, batching
│       │       ├── WallpaperViewModel.kt            # Multi-friend send & batch ID dispatch
│       │       ├── WallpaperWorker.kt               # Background wallpaper executor & session recovery
│       │       ├── WallpaperPollWorker.kt           # 15-minute periodic reconciler
│       │       ├── WallpaperCatchupHelper.kt        # Startup/lock-activation catch-up applier
│       │       ├── WallpaperHistoryViewModel.kt     # Received/Sent tabs, gallery export, re-apply, cache sync
│       │       ├── WallpaperStorageHelper.kt        # MediaStore export, disk cache, SHA-256 deduplication
│       │       ├── WallpaperPreferences.kt          # Auto-apply & last-applied wallpaper preferences
│       │       └── lock/
│       │           ├── WallpaperLockService.kt      # 3-layer wallpaper lock FGS + Realtime Broadcast
│       │           ├── WallpaperLockVault.kt        # Encrypted vault, password hashing, backed-up wallpapers
│       │           ├── WallpaperLockReviverReceiver.kt # Service resurrection & WorkManager fallback
│       │           ├── DeviceAdminHelper.kt         # DevicePolicyManager helpers
│       │           ├── WallShareDeviceAdminReceiver.kt # Anti-uninstall / force-stop admin receiver
│       │           ├── SettingsGuardHelper.kt       # Accessibility & overlay permission checks/intents
│       │           ├── WallShareSettingsGuardService.kt # Optional AccessibilitySettings tamper guard & overlay
│       │           └── ui/WallpaperLockDialogs.kt   # Password create & verify dialogs
│       └── res/xml/
│           ├── device_admin.xml                     # Device Admin policy metadata
│           └── settings_guard_accessibility.xml     # Accessibility service configuration
├── gradle/libs.versions.toml                        # Centralized dependency versions
├── supabase/functions/send-wallpaper-push/          # Deno Edge Function for FCM HTTP v1 pushes
└── README.md
```

---

## 🚀 Getting Started

### 1. Prerequisites
* **Android Studio:** Ladybug (2024.2.1) or newer.
* **JDK:** 17+.
* **Supabase Project:** Auth, PostgreSQL (with RLS), private `wallpapers` Storage bucket, and Edge Functions.
* **Firebase Project:** Firebase Cloud Messaging (FCM) enabled.

### 2. Configuration (`local.properties`)
Edit `local.properties` in the project root (gitignored — never commit secrets):

```properties
sdk.dir=C\:\\AndroidSDK
SUPABASE_URL=https://your-project.supabase.co
SUPABASE_ANON_KEY=your_supabase_anon_key
GOOGLE_WEB_CLIENT_ID=your_google_web_client_id.apps.googleusercontent.com

# Optional: enables one-command ./gradlew assembleRelease signing
RELEASE_STORE_FILE=path/to/your/release-keystore
RELEASE_STORE_PASSWORD=your_store_password
RELEASE_KEY_ALIAS=key0
RELEASE_KEY_PASSWORD=your_key_password
```

### 3. Add Firebase Configuration
Place your Firebase `google-services.json` in `app/google-services.json`.

### 4. Supabase Setup
1. **Tables:** `profiles`, `devices`, `friend_requests`, `friendships`, `wallpaper_requests`.
2. **Storage:** Private bucket named **`wallpapers`** (allowing sender/receiver access).
3. **Edge Function:** Deploy `supabase/functions/send-wallpaper-push/` and set secret:
   ```bash
   supabase secrets set FIREBASE_SERVICE_ACCOUNT_JSON='{"type":"service_account",...}'
   ```

### 5. Build and Run
```bash
# Compile Kotlin
./gradlew compileDebugKotlin

# Build Debug APK
./gradlew assembleDebug

# Build Signed Release APK (once RELEASE_* properties are configured, or via Android Studio)
./gradlew assembleRelease
```
