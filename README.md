# AEGIS — personal AI assistant for Android

Red-and-black HUD assistant powered by Claude. Voice "calls", spoken replies that call you "sir",
daily routine with reminders, notification relay, and an authorization system for anything it changes.

## Get the APK
Push this folder to a GitHub repo. The included workflow (`.github/workflows/build-apk.yml`) builds
`AEGIS.apk` and publishes it under the repo's **Releases**. Open that page on your phone and tap the APK.

Or build locally with Android Studio / the Android SDK: `gradle assembleRelease`.

## First run
1. Allow microphone + notifications when asked.
2. SYSTEM tab → paste an Anthropic API key (console.anthropic.com → API Keys).
3. COMMS tab → Grant → switch on "AEGIS Comms Relay" so it can read your notifications.
4. Optional: SYSTEM → Exact alarms, for on-the-dot routine reminders.

Signing: without repo secrets, each build makes a fresh key, so uninstall the old version before installing a newer build. To keep one key, add repo secrets `AEGIS_KEYSTORE_B64` (base64 of a keystore with alias `aegis`) and `AEGIS_KEY_PASS`.
