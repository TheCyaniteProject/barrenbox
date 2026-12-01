# Barrenbox

A small Android browser for your own single-file HTML apps. Import an `.html` or `.htm` file, open it from a scrollable library, and run it offline in Android WebView. The interface uses OLED black backgrounds with white controls and monochrome app icons. The library shows icon2.png beside a BarrenBox heading above an icon grid with a **+** import button; long-press an icon for settings. The 48px toolbar appears only while an app is open and contains the app tray, the app icon (when available), document title, Back, Forward, and Refresh. Back and Forward are grayed out when unavailable. History starts fresh for each opened app; returning to the tray or refreshing starts a new history session. Each app has its own origin, cookies, browser storage, permission settings, and directory of saved files.

Linux testing uses the **actual Android APK in the Android emulator**. There is no Electron or desktop-browser implementation.

## Run on Linux

1. Install Android Studio and use its SDK Manager to install **Android SDK Platform 35**, **Build Tools 35.0.0**, **Platform Tools**, and **Android Emulator**. Use JDK 17 or 21 (Android Studio includes a suitable JDK).
2. In Android Studio, open the `android/` directory. In Device Manager, create a phone with an Android 15 / API 35 Google Play system image. Match your phone's screen size, density, font size, and Android version when comparing appearance. Enable KVM on Linux for practical emulator performance.
3. Set the SDK path and run:

   ```bash
   export ANDROID_HOME="$HOME/Android/Sdk"
   ./scripts/run-android.sh
   ```

The script starts your first configured virtual device if no device is connected, builds and installs the APK, copies `examples/scratchpad.html` into Downloads, and launches Barrenbox. Tap **+**, then select the example from Downloads. Set `BARRENBOX_AVD` to select a particular virtual device. Have only one emulator or USB device connected when using the script.

You can also run the app directly using Android Studio's Run button. Drag an HTML file onto the emulator to copy it to Downloads.

The emulator runs the same app and WebView integration as the phone, including the native file picker, system bars, and permission dialogs. Camera, microphone, location, keyboard, and device-specific behavior still need a final check on the physical phone. Use emulator Extended Controls to configure virtual camera and location input. Android 15 emulators and Android 17 devices are supported. The WebView version is independent of the Android version; older WebViews use the compatibility cleanup path described below.

## Build an APK / use a phone

```bash
cd android
./gradlew assembleDebug
```

The APK is `android/app/build/outputs/apk/debug/app-debug.apk`. Install it on your phone, then import HTML files using the Android document picker. No broad storage access is required. Imports copy the file into private app storage; editing the original does not change the imported copy. A second import creates a separate app with separate data.

The first build downloads Gradle and Maven dependencies. After installation, local apps work without a server or internet connection. The debug build supports WebView inspection through Chrome's `chrome://inspect/#devices` with USB debugging enabled.

## Author an HTML app

Put CSS in `<style>` tags and JavaScript in `<script>` tags in the same file. Inline event handlers work. Embed images as data URLs if you want a completely portable app. External scripts and stylesheets are blocked; neighboring files are not served. Network `fetch()` calls remain possible subject to the remote server's CORS policy. Apps run in a frame, so use `window` or `self` for your app window, rather than `top`.

Imported HTML can embed HTTP or HTTPS websites:

```html
<iframe src="https://example.com/" style="width:100%;height:80vh;border:0"></iframe>
```

Barren permits web frames, including HTTP content inside its local HTTPS app origins. It still honors the destination site's `X-Frame-Options` and CSP `frame-ancestors` headers, and `fetch()` still follows CORS. Those restrictions must be allowed by the destination server. The inline-code requirement applies to the imported app; a separately embedded website loads its own resources normally. `file://` and `content://` subresources are not opened directly: import the HTML with **+**, use the file picker for user-selected files, or use `barrenbox.files` for saved data. Barren serves the imported copy from a per-app local HTTPS origin rather than `file://`.

The app grid uses the HTML's site icon. Put either of these inside `<head>`:

```html
<link rel="icon" href="https://example.com/icon.png">
<!-- Or embed it for a fully self-contained app: -->
<link rel="icon" href="data:image/png;base64,...">
```

Barren downloads HTTPS icons in the background and caches them in app metadata, so the icon remains available offline. Embedded icons work without a download. `rel="shortcut icon"` and `rel="apple-touch-icon"` are also recognized; protocol-relative URLs use HTTPS, and relative URLs work with an explicit HTTPS `<base href="...">`. Neighboring local icon files are not imported. Existing apps pick up their icons after upgrading, without reimporting or losing data. Missing, invalid, unavailable or oversized icons fall back to a monochrome initial; failed downloads retry on the next launch. Remote images are limited to 256 KiB. Clearing saved app data retains the app icon; removing the app removes its cached icon too.

The host injects this promise-based API before your scripts run:

```js
await barrenbox.files.write('notes.json', JSON.stringify({ notes: ['Hello'] }));
const data = JSON.parse(await barrenbox.files.read('notes.json'));
const names = await barrenbox.files.list();
await barrenbox.files.remove('notes.json');
```

Files contain UTF-8 text. Use JSON for structured data; encode binary data yourself if needed. Filenames are plain names without directory separators. Missing files and failed operations reject their promises, so handle errors with `try/catch`. File storage uses the device's available disk space rather than cookie/localStorage limits; there is no artificial per-app quota. It is private storage, not a user-visible Downloads folder. Uninstalling Barrenbox removes all imported apps and saved data.

Standard `localStorage`, IndexedDB, and cookies are also available and persist per app. Avoid relying on `sessionStorage` across refreshes: refreshing recreates the app frame.

## Permissions and app management

To rearrange apps, **hold an icon until it highlights, then drag it** to its new position. Drag near the top or bottom to scroll through a long library. Release to save the new order; it persists across restarts. With a mouse, drag directly. Moving a finger before the hold scrolls the library. Holding and releasing without moving opens settings.

Long-press an app icon in the library (or use right-click / Shift+F10 with a mouse or keyboard) to enable or disable **camera**, **microphone**, **location**, and **clipboard**. Device permissions start disabled for every imported app. Android will also ask for camera/microphone/location permission when the feature is first used. Enabling an app's toggle cannot override a system-level denial; change Android Settings → Apps → Barrenbox → Permissions if necessary.

Use standard `getUserMedia()`, `navigator.geolocation`, and text-only `navigator.clipboard.readText()` / `writeText()`. Clipboard operations use the native host so the app's clipboard toggle is enforced. Image clipboard APIs are not implemented. Other privileged browser features are denied. Permission changes take effect the next time an app opens; returning to the tray unloads it and stops its media.

**Clear saved files & browser data** deletes that app's files, cookies, IndexedDB, localStorage, caches, and service workers. **Remove app** also deletes the imported HTML and its settings. Both require confirmation. On modern WebViews, per-site clearing uses AndroidX WebKit's `DELETE_BROWSING_DATA` feature. On older WebViews, a disposable frame clears accessible cookies, localStorage, IndexedDB, caches and service workers at the old app origin. Resetting also assigns a new origin, so old browser data cannot reappear. Any legacy storage that cannot be physically removed (such as cookies hidden at arbitrary paths or blocked databases) is queued for full per-site deletion on a future launch with a capable WebView. Removal deletes the HTML, settings and saved files without requiring that feature. Other apps' cookies and storage are preserved. See [Android's WebStorageCompat reference](https://developer.android.com/reference/androidx/webkit/WebStorageCompat).

This is intended for HTML you write and trust. The native bridge is exposed only to the host shell; imported apps request file operations through their current frame. Navigation of the host shell and popups are disabled.

## Checks

Node is optional and only used for the JavaScript checks:

```bash
npm test
npm run check
cd android && ./gradlew testDebugUnitTest
```

`npm run test:webcontent` uses local headless Chrome (set `BARRENBOX_CHROME` if necessary) to verify cross-origin web frames load under the actual host policies and external app scripts remain blocked. This is a browser policy regression test, not an Android emulator test. `npm run test:reorder` exercises real touch input in headless Chrome to check reordering, reload persistence, cancellation, settings, and edge scrolling.

Manual checks on the emulator/phone:

- Verify the tray contains only icons and **+**. Tap launches; hold opens settings; scrolling does not open settings.
- On both an older and newer WebView, remove an app and clear another; verify neither operation asks for a WebView update.
- Import Scratchpad twice; save different text in each, refresh, and load. Close/reopen Barrenbox and verify the text still loads.
- Set cookies, localStorage and IndexedDB in both apps; clear one and verify the other retains its data.
- Enable camera/microphone/location, test the example buttons, then disable the toggle and verify access is denied.
- Remove one app; restart and confirm the remaining app and its data are intact.
- Check portrait/landscape layout, scrolling, long document titles, the keyboard, and Android Back navigation.
