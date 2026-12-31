# MoodFlow

A minimalist, gesture-based emotional awareness app built around observation without judgment—where *Fine* is glassy calm, not a 5/10 failure state.

Use it in your browser at [moodflow.cloud.run](https://moodflow.cloud.run), or get the Android app from [Releases](https://github.com/schulzad/moodflow/releases).

- **Spec:** [`mood_flow.smdl`](mood_flow.smdl) (SMDL 2.3 — 2D Pond Weather model, 1-beat gesture grammar, browser-first memory with optional cloud sync, non-judgment invariants, and native Android Slice 1–3 architecture)
- **Web App:** [`app/`](app/) (React 19 + TypeScript + Vite + HTML5 Pond Canvas, browser `localStorage` by default with optional Firebase Auth & Firestore Cloud Sync, served on Cloud Run via `app/server.js`)
- **Android App:** [`android/`](android/) (Native Kotlin + Jetpack Compose + Room SQLite local-first storage, 2D Pond Canvas & 1-beat tactile compass with Android detent haptics, 4 Pond themes, and native Share Sheet JSON/CSV export)

## Local Development (Web)

```bash
cd app
npm install   # or: bun install
npm run dev
```

## Production Build & Server (Web)

```bash
cd app
npm run build
npm start     # runs node server.js on http://localhost:8080 (or $PORT)
```

## Native Android Build & Tests

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

## Android Releases

Push a version tag to build a signed APK and publish it to GitHub Releases. The app's version comes from the tag:

```bash
git tag android-v1.1.0
git push origin android-v1.1.0
```

Signing uses the `ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD` repository secrets. Keep a backup of the key: Android only installs an update if it's signed with the same key.

## Using Your Own Firebase Project

Cloud sync is optional, and the Firebase config in this repo points to the live MoodFlow project. To run your own version, replace `app/firebase-applet-config.json` and `android/app/google-services.json`, create a Firestore database named `moodflow-db`, and deploy the rules in `app/firestore.rules` to it.

## License

MoodFlow is source available under the [PolyForm Shield License 1.0.0](LICENSE.md). You can read, use, change and share the code, but you can't use it to offer a product that competes with MoodFlow, even a free one.
