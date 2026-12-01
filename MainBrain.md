# MainBrain.md — ClipGuard

## App Overview
- **Name**: ClipGuard
- **Purpose**: Toggle clipboard access (`AppOps READ_CLIPBOARD`) for installed apps on MIUI/HyperOS (e.g., Redmi Note 12 Pro, Android 12, MIUI 14.0.4) via Shizuku.
- **Target Permission**: `READ_CLIPBOARD` AppOp (MIUI permission screen modes: Deny / Decide for me / While using the app / Always allow).

## AppOps & Shizuku Requirements
- **UID-level & User-scoped Command**: Set mode at UID level using `cmd appops set --uid <package> READ_CLIPBOARD <mode>` (and `--user 0` / fallback testing).
- **Supported Modes**: `allow`, `foreground`, `ignore`, and `default`.
- **Read-Back Verification**: After every `set`, read the value back with `cmd appops get <package> READ_CLIPBOARD`, parse the result, and compare with the requested mode.
- **Truthful UI State**: Show the real parsed state from the device in the UI, never an assumed/optimistic toggle state.
- **Command Diagnostics**: Capture exit code, stdout, and stderr from every command. Show an error message if `set` fails or if the read-back value differs from what was requested.
- **Lifecycle Refresh**: Re-read actual state from the device each time the screen opens or resumes so the UI never relies on stale cached values.
- **Shizuku Error Handling**: Handle Shizuku not running, permission not granted, and binder death with clear, actionable messages.
- **Input Validation**: Validate package names and mode values before building commands so nothing malformed can be executed.
- **MIUI Reset Detection & Verify Actions**:
  - Provide a "Verify" action per app that re-checks state after a few seconds and after force-stopping and reopening the target app to detect whether MIUI Security Center resets the value; if reset is detected, inform the user and suggest a fallback.
  - Provide a "Verify All" button alongside "Allow All" and "Block All" buttons to inspect and display the real clipboard permission state across apps.

## App List & Sorting Persistence
- **Default Sort Order**: Show the list of apps sorted by recently installed by default.
- **Settings & Persistence**: Allow changing the sort order in settings (e.g., recently updated) and persist the user's selected sort customization across app exits and restarts.

## Build & Output Requirements
- **APK Export**: Output a compiled APK named `<AppName>.apk` (i.e., `ClipGuard.apk`) in the workspace root directory (no `app-debug.apk` duplicate in root).
- **Verification**: Confirm the project builds (`assembleDebug` once after all changes; do not run `gradle testDebugUnitTest`).

## Coding Structure
- `app/src/main/java/com/example/MainActivity.kt`: Entry point; configures edge-to-edge, HiddenApiBypass, and triggers `viewModel.onResumeCheck()` on `onResume()`.
- `app/src/main/java/com/example/model/AppEntry.kt`: Defines `ClipboardPermissionState` (`foreground`, `allow`, `default`, `ignore`), `AppSortOption` (defaults to `RECENTLY_INSTALLED`), `ShizukuStatus` (including `BinderDead`), `CommandExecutionResult`, `AppOpsReadResult`, `AppOpsSetResult`, `VerifyAppReport`, `VerifyAllSummary`, `BatchOperationType`, and `ClipGuardUiState`.
- `app/src/main/java/com/example/shizuku/ShizukuAppOpsManager.kt`: Validates package names and modes, executes Shizuku shell commands with stdout/stderr/exitCode capture and binder death handling, sets UID-level `cmd appops set --uid` (with `--user 0` retry), reads back via `cmd appops get <package> READ_CLIPBOARD`, and supports `am force-stop` + package relaunch.
- `app/src/main/java/com/example/viewmodel/ClipGuardViewModel.kt`: Persists sort order in `SharedPreferences` (`clipguard_prefs`), refreshes real device states on launch and resume, drives truthful state updates, per-app MIUI reset verification, and batch Allow/Block/Verify All operations.
- `app/src/main/java/com/example/ui/ClipGuardScreen.kt`: Miuix Jetpack Compose UI with Shizuku/error diagnostic banners, `Allow all`/`Block all`/`Verify all` controls, 4-mode picker dialog, per-app `Verify` action & report dialog, and persistent `Settings — Sort Apps` dialog.
