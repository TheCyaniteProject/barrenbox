# BarrenBox HTML bridge reference

Version 0.6.0. This reference describes implemented APIs, not proposed capabilities.

## App format and lifecycle

Import one `.html` or `.htm` file. Include CSS and JavaScript in the file. The host injects `window.barrenbox` before app scripts run. No SDK script import is needed. Imported apps run in an iframe at a private HTTPS origin; use `window`, not `top`. External app scripts/styles and neighboring local files are not loaded. HTTP/HTTPS iframes work when the destination permits embedding. Fetch follows normal CORS rules. Arbitrary `file://`/`content://` access is not available.

Native bridge calls return promises. Handle rejections with `try/catch`. A picker cancellation resolves to `null`. Closing/reloading the document aborts pending requests with `AbortError`. Grants belong to the imported app, not its title; importing another copy creates a separate app. Background sensor delivery pauses; leaving/reloading an app stops its streams. Do not rely on background JavaScript execution.

## Permissions

Names: `camera`, `microphone`, `location`, `clipboard`, `documents`, `sensors`.

```js
const allowed = await barrenbox.permissions.has('sensors');
const granted = await barrenbox.permissions.request('sensors');
if (!granted) {
  // The user declined, or Android did not grant the system permission.
}
```

`has(name)` resolves to a boolean; camera/microphone/location also check Android's system permission. `request(name)` prompts as needed and resolves to `true` or `false`. A user denial is a normal result here. Invalid names reject.

Using a protected feature automatically requests access if it is disabled. If declined, that operation rejects with `error.name === 'NotAllowedError'`. Requests are serialized so concurrent feature calls do not overlap system dialogs. Grants are saved and can be disabled in the app's BarrenBox settings. Android system permissions can also be changed in system Settings. App approval cannot override a system denial. The file picker grants additional access only to the selected documents/folders.

## Private saved files

Always available; no external-storage permission or picker is needed.

```js
await barrenbox.files.write('notes.json', JSON.stringify({ notes: ['Hello'] }));
const text = await barrenbox.files.read('notes.json');
const names = await barrenbox.files.list();
await barrenbox.files.remove('notes.json');
```

Files contain UTF-8 text. Filenames cannot contain folders, slashes, control characters, `.` or `..`; maximum 180 characters. Use JSON for structured data, or encode binary data as base64 yourself. Writes replace the file atomically. Missing files reject. Files persist across restarts and are private to that imported app. Space is limited by device storage. Clearing app data, removing the HTML app, or uninstalling BarrenBox deletes these files.

## Selected files and folders

`barrenbox.documents` opens Android's document picker. It supports files from local storage and installed document providers, where supported. Android restricts selection of some system directories. A handle is an opaque per-app capability, not an OS path or URI. Pass either the returned handle object or its `id` to the methods below. Guessing another app's handle does not grant access.

### Pick a document

```js
const file = await barrenbox.documents.openFile({
  mimeType: 'text/plain', // default '*/*'
  writable: false       // default; request true if the app must overwrite it
});
if (file === null) return; // picker canceled
const text = await barrenbox.documents.readText(file);

const output = await barrenbox.documents.saveFile({
  name: 'notes.txt',
  mimeType: 'text/plain'
});
if (output) await barrenbox.documents.writeText(output, 'Hello');
```

`saveFile` creates a destination through Android's Save As picker; it does not write content until `writeText` or `writeBase64` is called. Providers can adjust the filename. Handle metadata reports the actual name.

A returned handle has:

```js
{
  id: 'opaque-id',
  name: 'notes.txt',
  kind: 'file',           // 'file' or 'directory'
  mimeType: 'text/plain',
  size: 123,              // bytes, or null when unknown
  readable: true,
  writable: false,
  persistent: true
}
```

`writable` records granted write access; provider-specific limits can still cause an operation to fail. `persistent` indicates whether Android accepted a grant that can survive restarts. Documents that are moved, deleted, or revoked externally can become unavailable.

### Work inside a chosen folder

```js
const folder = await barrenbox.documents.openFolder();
if (!folder) return;
const entries = await barrenbox.documents.list(folder);
const file = await barrenbox.documents.createFile(folder, 'data.json', 'application/json');
await barrenbox.documents.writeText(file, JSON.stringify({ value: 42 }));
const subfolder = await barrenbox.documents.createDirectory(folder, 'Exports');
const more = await barrenbox.documents.list(subfolder);
```

`list` returns immediate children as handle objects. Use a returned directory handle to explore deeper. Creation uses plain names of up to 180 characters, not paths. Reading, writing, listing, creation and deletion are limited to that app's granted handles and their descendants.

### Read/write binary data

```js
const encoded = await barrenbox.documents.readBase64(file);
await barrenbox.documents.writeBase64(otherFile, encoded);
```

`readText`/`writeText` use UTF-8; `readBase64`/`writeBase64` use standard base64. Each external read/write is limited to 8 MiB of decoded bytes. Writes replace the document's contents. There is no streaming API yet.

### Manage grants

```js
const roots = await barrenbox.documents.grants();
await barrenbox.documents.revoke(folder);
await barrenbox.documents.remove(file);
```

`grants()` lists root selections previously made by this app. Unavailable grants may return `{ id, name, kind, available: false }` so they can still be revoked. Selected root handles and child handles are remembered in app metadata; reusing a stored ID still requires a valid Android grant.

`revoke(handle)` forgets access without deleting the actual file. Revoking a root folder forgets all child handles under that selection. `remove(handle)` **deletes the actual selected file or folder** if the provider permits it; deleting a folder may delete its contents. There is no automatic trash/undo layer. Use revocation to disconnect access rather than deletion.

Turning off Documents permission prevents document operations. Grants can be individually revoked in the app's settings. Clearing/removing an app revokes its document handles without deleting external files. Shared OS grants are retained while another BarrenBox app still uses the same selection.

## Phone sensors

One `sensors` permission controls access to supported phone-sensor readings. Listing capabilities does not require sensor access. No nearby-device, Bluetooth or USB bridge is implemented.

```js
const available = await barrenbox.sensors.list();
// Choose by available[i].id for an exact sensor, or by the type name below.
const sensor = available.find(item => item.type === 'gyroscope');
if (!sensor) { /* show an unsupported-device state */ }
```

Each sensor description includes `id`, `type`, `name`, `vendor`, `units`, `resolution`, `maxRange`, `minDelayUs`, and `maxRateHz` (null for on-change sensors). Hardware availability varies. IDs select an exact sensor in the current process; discover them again after restarting BarrenBox. Type names select the first available matching sensor.

Supported types, when supplied by the phone:

| Type | Values / units |
| --- | --- |
| `accelerometer` | x, y, z acceleration including gravity; m/s² |
| `linearAcceleration` | x, y, z acceleration excluding gravity; m/s² |
| `gravity` | x, y, z gravity; m/s² |
| `gyroscope` | x, y, z angular velocity; rad/s |
| `gyroscopeUncalibrated` | x, y, z uncalibrated rates followed by estimated drift; rad/s |
| `magneticField` | x, y, z magnetic field; µT |
| `magneticFieldUncalibrated` | x, y, z uncalibrated field followed by bias estimates; µT |
| `rotationVector` | Android rotation-vector components, not Euler angles |
| `gameRotationVector` | Android game rotation-vector components |
| `geomagneticRotationVector` | Android geomagnetic rotation-vector components |
| `light` | ambient light; lux |
| `pressure` | atmospheric pressure; hPa |
| `proximity` | proximity; cm (some hardware reports only near/far) |
| `ambientTemperature` | ambient temperature; °C |
| `relativeHumidity` | relative humidity; % |
| `hingeAngle` | hinge angle; degrees |

Motion axes use Android's device coordinate system, not automatic screen-rotation coordinates. On the natural-orientation display, +x points right, +y toward the top, and +z out of the screen. Rotation vectors use Android's raw ordering and may include additional values; consult Android's sensor definitions when interpreting them. Body/heart-rate, step/activity, trigger-only and vendor-private sensors are not exposed.

```js
let stream;
try {
  stream = await barrenbox.sensors.watch(
    'accelerometer',
    { rateHz: 50 },
    reading => {
      console.log(reading.timestamp, reading.values, reading.accuracy);
    },
    error => console.error(error.name, error.message)
  );
} catch (error) {
  if (error.name === 'NotAllowedError') { /* access declined */ }
  else if (error.name === 'NotFoundError') { /* sensor missing */ }
}
if (stream) await stream.stop();
await barrenbox.sensors.stopAll();
```

`watch(typeOrId, options, onReading, onError?)` resolves to `{ id, stop() }`. `options.rateHz` defaults to 50 and must be between 1 and 200. `options.onError` is also accepted. The shorter form `watch(typeOrId, onReading, onError?)` uses defaults. Requested rates are hints; the sensor may deliver slower, faster, or only on change.

Each reading is `{ timestamp, values, accuracy }`. `timestamp` is monotonic milliseconds since device boot, not a calendar time. `values` is the native sensor value array. `accuracy` follows Android: -1 unreliable/no-contact state where supplied, 0 unreliable, 1 low, 2 medium, 3 high. Sample delivery is batched approximately every 50 ms, but the callback receives each reading separately. A per-stream queue retains at most 256 recent samples; slow pages can lose older readings. Maximum 32 concurrent watches. This bridge is intended for foreground measurements, not guaranteed lossless background recording.

If sensor access is revoked, the watch stops and `onError` receives `NotAllowedError`. Without an error callback it is logged. Exceptions thrown by a reading callback are also logged. Stop streams when no longer needed. Streams pause in the background and resume while the same app document remains open. Leaving the app or reloading its document stops all streams.

## Camera, microphone and location

Use standard browser APIs, with BarrenBox requesting app/system access as needed:

```js
try {
  const camera = await navigator.mediaDevices.getUserMedia({ video: true });
  // Set video.srcObject = camera; stop later:
  camera.getTracks().forEach(track => track.stop());
  const microphone = await navigator.mediaDevices.getUserMedia({ audio: true });
  microphone.getTracks().forEach(track => track.stop());
} catch (error) {
  if (error.name === 'NotAllowedError') { /* access declined */ }
}

navigator.geolocation.getCurrentPosition(
  position => console.log(position.coords.latitude, position.coords.longitude),
  error => { if (error.code === error.PERMISSION_DENIED) { /* access declined */ } }
);
```

Camera and microphone return ordinary MediaStreams. Video/canvas and Web Audio can process them in HTML. Microphone constraints such as `echoCancellation: false` can be requested but are hardware/WebView-dependent. Audio analysis is not a separate native bridge. Speaker output uses normal browser audio APIs and may require a user gesture. Location also supports standard `watchPosition`/`clearWatch`; no raw GNSS API is implemented. Embedded third-party websites do not inherit the imported app's native grants.

## Clipboard

```js
const text = await navigator.clipboard.readText();
await navigator.clipboard.writeText('Copied text');
```

These text-only methods use the native host and the app's `clipboard` permission. Denial rejects with `NotAllowedError`. Image clipboard operations are not implemented.

## Error reporting and logs

```js
try {
  throw new Error('A useful explanation for the user');
} catch (error) {
  const entry = await barrenbox.errors.report(error, { show: true, source: 'import workflow' });
}
const entries = await barrenbox.errors.list();
await barrenbox.errors.clear();
```

`report(errorOrMessage, { show: false, source: 'app' })` logs an error and resolves to its stored entry. Set `show: true` to also display a native alert with the app name and error message. Reporting does not throw the error or crash the app. Use normal `throw` when you want JavaScript exception semantics.

Entries contain `id`, `timestamp` (Unix milliseconds), `name`, `message`, `stack`, and `source`. Each app retains its newest 200 entries. Messages are limited to 4096 characters, stacks to 8192, names to 120, sources to 1024. Logs persist across restarts and can be viewed/cleared in that app's BarrenBox settings. Clearing app data or removing the app clears its log. Logs may contain your own app data; they are stored locally.

Uncaught JavaScript errors and unhandled promise rejections in the injected app document are automatically logged without displaying alerts. Errors inside cross-origin embedded websites cannot generally be inspected by the host. An error you catch is not automatically logged; call `report` if wanted.

## Error handling contract

```js
try {
  const folder = await barrenbox.documents.openFolder();
  if (!folder) return; // picker cancellation, not an error
} catch (error) {
  switch (error.name) {
    case 'NotAllowedError': /* feature denied, read-only access, revoked OS grant, or handle not owned */ break;
    case 'AbortError': /* app document/session ended */ break;
    case 'NotFoundError': /* missing file/sensor */ break;
    case 'QuotaExceededError': /* size or concurrent-stream limit */ break;
    default: console.error(error.name, error.message);
  }
}
```

Other names include `TypeError`, `RangeError`, `DataError`, `InvalidStateError`, `TypeMismatchError`, `NotSupportedError`, `NotReadableError`, `NotWritableError`, and `Error`. Provider/hardware failures can return `Error` with a useful message; do not assume every platform failure has a more specific classification. BarrenBox preserves error names and messages across its bridge. Standard camera/location APIs retain their standard browser error shapes.

## Export this reference

Hold the BarrenBox logo above the app grid until the export prompt appears, then choose a destination for `BarrenBox-bridges.md`. Canceling either prompt leaves existing documents unchanged. This reference is bundled with the APK and can be read offline or provided to an LLM alongside your app requirements.
