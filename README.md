# Pond Weather

**A private mood log, one gesture at a time.** *Every kind of weather belongs.*

What if checking your mood was as easy as checking the weather? Tap **Cloudy**, **Fine** or **Bright** to log how you feel, or hold and drag across the pond to adjust mood and energy—where *Fine* is glassy calm, not a 5/10 failure state. No scores, no streaks, nothing to achieve. Entries stay on your device unless you sign in with Google to sync them.

- **Website:** [schulzad.github.io/moodflow](https://schulzad.github.io/moodflow/)
- **Web App:** [moodflow.cloud.run](https://moodflow.cloud.run)
- **Android APK:** [GitHub Releases](https://github.com/schulzad/moodflow/releases)

- **Spec:** [`mood_flow.smdl`](mood_flow.smdl) (SMDL 2.3) describes the Pond Weather mood model, gestures, sync, non-judgment rules and Android design.
- **Feature board:** [`FeatureBoard.smdl`](FeatureBoard.smdl) lists what comes next and the known issues.
- **Web App:** [`app/`](app/) uses React 19, TypeScript and Vite. It saves to browser `localStorage`, optionally syncs through Firebase Auth and Firestore, and runs on Cloud Run via `app/server.js`.
- **Android App:** [`android/`](android/) uses Kotlin, Jetpack Compose and Room. It has the same optional sync, plus a home screen widget, a Quick Settings tile and haptics.
- **Landing Page:** [`docs/`](docs/) hosts the static GitHub Pages site.

Both apps have three pond themes plus an Auto mode, and can import and export entries as JSON or CSV.

## Local Development (Web)

Use Node.js 22.13 or later; CI and Cloud Run use Node 22. On Node 22, npm warns that Firebase wants 24.12 or later, but the build still works.

```bash
cd app
npm install
npm run dev
```

## Production Build & Server (Web)

```bash
cd app
npm run build
npm start     # runs node server.js on http://localhost:8080 (or $PORT)
```

## Native Android Build & Tests

Requires JDK 21 and the Android SDK (API 36). Point `JAVA_HOME` and `ANDROID_HOME` to them.

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

## Android Releases

Push a version tag to build a signed APK and publish it to [GitHub Releases](https://github.com/schulzad/moodflow/releases). The app's version comes from the tag, so replace `X.Y.Z` with a higher version than the last release:

```bash
git tag android-vX.Y.Z
git push origin android-vX.Y.Z
```

Signing uses the `ANDROID_KEYSTORE_BASE64` and `ANDROID_KEYSTORE_PASSWORD` repository secrets. Keep a backup of the key: Android only installs an update if it's signed with the same key.

## Using Your Own Firebase Project

Cloud sync is optional, and the Firebase config in this repo points to the live Pond Weather (MoodFlow) project. To run your own version, replace `app/firebase-applet-config.json` and `android/app/google-services.json`, create a Firestore database named `moodflow-db`, and deploy the rules in `app/firestore.rules` to it.

## License

Pond Weather is source available under the [PolyForm Shield License 1.0.0](LICENSE.md). You can read, use, change and share the code, but you can't use it to offer a product that competes with Pond Weather, even a free one.
