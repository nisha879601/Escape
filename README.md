# Escape

An Android arcade game about flying out of the universe.

You pilot **Wisp**, a tiny ship of light, upward through six layers of space. Each layer
has its own look and its own dangers, and the ship keeps getting faster. Cross the edge
of the universe and you reach **Beyond**, an endless region where stardust and distance
count double.

| Layer | What's waiting |
| --- | --- |
| Home Orbit | Drifting asteroids, a gentle start |
| Asteroid Sea | Denser rocks and the first comets |
| Crimson Nebula | Pulsing plasma mines that sway side to side |
| Galactic Core | Black holes whose gravity drags your ship off course |
| The Great Void | Near-darkness and fast comet storms |
| The Edge | Reality rifts: walls with a moving gap you must thread |
| Beyond | Everything at once, getting faster forever |

## How to play

- **Drag anywhere** on the screen to steer. The ship follows your finger's movement, so
  your thumb never covers it.
- **Double-tap** (or tap with a second finger) to **phase-dash**: a short burst of speed
  during which nothing can touch you. It recharges in 5 seconds.
- Collect **stardust** (gold diamonds) for points.
- Grab **blue cores** for a shield charge (up to 3). A shield absorbs one hit.
- Red dashed lines warn you where a comet is about to fall.
- Your best score and the number of times you escaped are saved on the phone.

Score = light-years travelled + 20 per stardust (both doubled once you're Beyond).

## Install the APK

1. Copy `escape-debug.apk` to your Android phone (Android 7.0 or newer).
2. Open it from your Files or Downloads app.
3. If Android asks, allow installs from this source ("Install unknown apps"), then tap
   **Install**.

The APK is signed with a debug key, which is fine for installing on your own devices but
not for the Play Store.

## Build it yourself

### With Android Studio or Gradle

Open the folder in Android Studio and press Run, or from a terminal:

```
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. Requires JDK 17 and the
Android SDK (platform 34). GitHub Actions builds the same APK on every push; download it
from the run's **Artifacts** section.

### Without Gradle

`tools/build-apk.sh` builds a debug-signed APK with just the command-line build tools
(`aapt`, `d8` or `dx`, `zipalign`, `apksigner`):

```
ANDROID_JAR=$ANDROID_HOME/platforms/android-34/android.jar tools/build-apk.sh
```

The result is `build/apk/escape-debug.apk`.

## Code layout

- `app/src/main/java/.../MainActivity.java`: full-screen activity, pause and back handling
- `app/src/main/java/.../GameView.java`: game loop, simulation, input and all drawing
- `app/src/main/java/.../Layer.java`: the layers of space, their colours, speed and hazards

All graphics are drawn in code on a `SurfaceView` (hardware-accelerated on Android 8+),
so the game has no image assets apart from the launcher icon and no third-party libraries.
