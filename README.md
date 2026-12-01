# BarrenBox

A minimalist micro Android browser for single-file local HTML apps, with separate storage and permissions for each app.
I basically wanted an Electron-esque app launcher for android, so I made one. c:

Requires Android 8.0 or newer.

<img width="622" height="1244" alt="image" src="https://github.com/user-attachments/assets/1dcb0adc-a507-4831-aab2-da09dec78e64" />
<img width="622" height="1247" alt="image" src="https://github.com/user-attachments/assets/bcb3ea19-f5f4-4fba-8980-3490550150ff" />



## Build

Install JDK 17 or 21 and Android SDK Platform 35 / Build Tools 35.0.0, then run:

```bash
cd android
./gradlew assembleDebug
```

APK: `android/app/build/outputs/apk/debug/app-debug.apk`.

You can also open `android/` in Android Studio and build or run from there.

## Test on Linux

Create a virtual phone in Android Studio's Device Manager, then run from the project root:

```bash
export ANDROID_HOME="$HOME/Android/Sdk"
./scripts/run-android.sh
```

The script builds, installs, and launches the app, and copies `examples/scratchpad.html` to Downloads. Set `BARRENBOX_AVD` to choose a virtual device. Connect only one emulator or phone at a time.

## Usage

- Tap **+** to import `.html` or `.htm` files. Imports are independent copies of the originals.
- Hold and drag an icon to rearrange apps. Order is saved automatically.
- Hold and release without moving to manage permissions, clear data, or remove an app.
- Camera, microphone, location, clipboard, files/folders, and phone sensors can request per-app access when needed. Denials are returned to the HTML app. Android may also request system permission.

## Writing apps

Include CSS and JavaScript inside the HTML file. External scripts, stylesheets, and neighboring local files are not loaded. HTTP/HTTPS iframes work when the destination permits embedding; `fetch()` follows normal CORS rules.

Set an app icon inside `<head>`:

```html
<link rel="icon" href="https://example.com/icon.png">
<!-- Or embed the image: -->
<link rel="icon" href="data:image/png;base64,...">
```

HTTPS icons are cached for offline use. Remote icons are limited to 256 KiB.

### Saved files

The injected `barrenbox.files` API stores UTF-8 text in each app's private directory:

```js
await barrenbox.files.write('notes.json', JSON.stringify({ notes: ['Hello'] }));
const data = JSON.parse(await barrenbox.files.read('notes.json'));
const names = await barrenbox.files.list();
await barrenbox.files.remove('notes.json');
```

Use plain filenames without folders. Operations return promises and reject on errors. Storage is limited by available device space. Cookies, localStorage, and IndexedDB also persist separately per app. Uninstalling BarrenBox removes all apps and data.

## Development checks

From the project root:

```bash
npm test
npm run check
(cd android && ./gradlew testDebugUnitTest lintDebug)
```

Browser checks: `npm run test:webcontent` and `npm run test:reorder`. Set `BARRENBOX_CHROME` to your Chrome/Chromium executable if needed.

Inspect debug WebViews through Chrome's `chrome://inspect/#devices` with USB debugging enabled.

## Native bridges

See [BRIDGES.md](BRIDGES.md) for the file/folder picker, sensor streaming, permission requests, error reporting, and existing APIs. Hold the BarrenBox logo to export this reference as `.md` from the app. Use `examples/bridge-lab.html` to exercise the new bridges. Each app's settings includes document-grant revocation and an error log.
