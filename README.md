# Android Repair-Session Audit App

Native Android app in Kotlin using Jetpack Compose.

## Tech Stack
- **UI:** Jetpack Compose, MVVM, Navigation-Compose
- **Data:** Room (SQLite), DataStore (Preferences)
- **Background:** WorkManager
- **DI:** Manual DI (`AppContainer`)
- **Security:** PBKDF2 (PIN), Android Keystore (AES-GCM)

## Rules
- `main` branch must always build.
- Work on feature branches (e.g., `feature/onboarding`).
- Never commit `local.properties` or keystores.