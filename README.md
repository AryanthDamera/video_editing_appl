# AryaEditor

An original Android video editor focused on fast meme creation and object-following overlays.

## Stage 1 implementation

- Kotlin, Jetpack Compose Material 3, MVVM and StateFlow
- Immutable serializable editor project model with a single reducer
- Bounded undo/redo history
- Multi-video Photo Picker import
- Sequential multi-clip Media3 ExoPlayer preview
- Trimmed clip playback, drag-to-reorder, split, duplicate and delete
- Per-clip original-audio mute and volume
- Scrollable timeline, time ruler, fixed center playhead and zoom control
- Background video thumbnail extraction with disk cache
- Unit tests for timeline/source-time mapping

## Build

Open the repository in Android Studio with JDK 17 and Android SDK Platform 36 installed. Allow Gradle sync to finish, then run the app configuration on a device running Android 10 or later.

Run unit tests from the project root:

```powershell
.\gradlew.bat testDebugUnitTest
```

Build a debug APK:

```powershell
.\gradlew.bat assembleDebug
```

APK output: app/build/outputs/apk/debug/app-debug.apk

## Stage boundaries

Stage 1 is the main multi-clip video editing foundation. Overlay editing and tracking are Stage 2 and Stage 3; Media3 Transformer export is Stage 4; autosave and project management are Stage 5.

The current GitHub branch has not yet been verified by a successful Android Studio build on the target iQOO device. Treat the first local build as the compile check before testing the editor workflow.
