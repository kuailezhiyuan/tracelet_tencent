# tracelet_tencent

An independent Tencent location adapter for **Tracelet on Android**. The app adds this Flutter plugin; a native startup component installs the adapter through Tracelet's existing `TraceletServices.setProvider()` API. No Tencent-specific changes to Tracelet are required.

[中文说明](README.zh-CN.md)

## Install

Use the MemoLanes Tracelet fork release pinned in the [example](example/pubspec.yaml). Its Android AAR provides `StationaryLocationIntervalProvider`, which the adapter uses to request a 10-second interval during stationary continuous recording. The host's `tracelet_android` supplies the AAR.

Current scope: Android API 26+, Java 17, compile SDK 36. The standalone verification build uses AGP 9.5.1 / Kotlin 2.4.21. iOS is not implemented: Tracelet iOS currently creates `CLLocationManager` directly and has no equivalent public provider-injection API. Calls to this plugin on iOS, web or desktop throw `UnsupportedError`.

## Configure and use

The app handles consent before reaching this adapter. Tencent's SDK agreement flag is set to true during initialization.

```dart
import 'package:tracelet/tracelet.dart' as tl;
import 'package:tracelet_tencent/tracelet_tencent.dart';

await TraceletTencent.configure(
  androidApiKey: yourTencentAndroidKey,
);

await tl.Tracelet.ready(yourTraceletConfig);
// Request the appropriate runtime permissions through your existing app flow.
await tl.Tracelet.start();
```

Obtain an Android location key from Tencent Location Service and configure its application/signing restrictions there. `configure()` persists the key in app-private Android preferences; it does not initialize Tencent or validate the key with Tencent's servers.

The first location request loads the saved key, sets Tencent's agreement flag to true and applies the key, creates the native SDK manager, and selects **WGS84**. All SDK access is serialized on the Android main thread. A key change after SDK initialization has been attempted requires stopping Tracelet, restarting the app process, then configuring the new key before acquisition.

```dart
final status = await TraceletTencent.getStatus();
// registered, configured, initialized,
// continuousSubscriptions, singleRequests. No API key is returned.

await tl.Tracelet.stop();
```

Flutter-engine detach does not stop native background recording.

## How injection works

1. Android merges this plugin's manifest into the app.
2. `TencentStartupProvider` runs at `initOrder=200`, before Tracelet's current startup provider (`100`).
3. It captures the original GMS/AOSP provider, then installs `TencentServicesProvider`. No Tencent SDK instance is created at startup.
4. `getLocationClient()` returns the process-wide Tencent broker. Motion recognition, native geofences and event decoding delegate to the original provider.
5. Tracelet retains responsibility for recording lifecycle, foreground service, motion decisions, filtering, persistence and event delivery.

Registration happens on **every app-process start**, including a background start without a Flutter engine. The saved key is read natively. This does not remove Android's permission, foreground-service or force-stop restrictions.

Tracelet caches location clients. Replacing the global provider after an engine has acquired a client does not replace that existing client. Other custom startup components must not initialize Tracelet before this adapter, and must not replace the provider afterward.

The Tracelet Flutter packages and Android AAR must come from the same release. Use Kotlin Gradle Plugin 2.4.21 with `android.builtInKotlin=false`, or a built-in Kotlin compiler that supports Kotlin 2.4 metadata.

## Acquisition behavior

- Continuous recording and watchers share one Tencent continuous request. The most accurate requested priority and fastest required cadence determine native acquisition. Every active callback receives SDK fixes without adapter-level time, distance or duplicate filtering. `minUpdateIntervalMillis` and `minUpdateDistanceMeters` are not emulated; filtering belongs to Tracelet.
- Removing one callback never stops another. Updating a callback preserves queued fixes. Replacing a request is transactional; registration failures attempt to restore the prior request.
- Single requests use **separate listeners**, with cancellation and late-callback suppression. The adapter adds no timeout timer or first-fix timeout override; completion follows SDK results/errors or caller cancellation. Tencent 7.6.1.9 itself defaults the first-fix timeout to 15 seconds; removing the adapter timer does not disable the SDK timeout. Single requests keep the SDK default interval because Tracelet supplies only a priority. Completing a single request cannot unregister the continuous listener.
- Cached locations retain their timestamps. Tencent elapsed time is milliseconds; the mapper only converts it to Android nanoseconds, without reconciling clocks or synthesizing missing timestamps. Freshness decisions belong to Tracelet.
- Non-WGS84 results are rejected to preserve the coordinate contract. Location quality is left to Tracelet. GNSS speed, including a measured zero, is retained. Network default zero speed is left unavailable rather than marked measured. SDK-reported mock status and source metadata are preserved.
- High accuracy uses Tencent GPS-only mode. Balanced and low power use GPS/network fusion without waiting for GPS first. The same mapping applies to continuous and single requests. The requested interval is passed to Tencent without an adapter-imposed floor. The adapter updates cadence in place when the mode stays the same and replaces the native request when the mode changes.
- **Passive requests are explicitly unsupported.** Do not select Tracelet `veryLow`/`passive` accuracy with this adapter. Batched delivery is unavailable; a nonzero `maxUpdateDelayMillis` emits a warning and fixes are delivered without batching.
- SDK errors are logged with operation context and stack traces. Synchronous registration failures propagate. The existing one-shot API has no failure callback, so asynchronous one-shot errors are logged and complete with `null`.
- Tencent SDK configuration is process-wide. Avoid another Tencent consumer changing coordinates or acquisition settings while this adapter records.

The plugin does not start a second foreground service. Configure Tracelet's foreground notification and permissions as usual.

## Example and verification

The `example/` app lets a user enter a key, request foreground permission and obtain a single location. No working key is included.

Verify the adapter in the Prop Android build and use the app's key when testing on a device. To run native tests separately, pass `-PtraceletSdkJar=/absolute/path/to/classes.jar` from the same Tracelet AAR and `-PflutterSdk=/absolute/path/to/flutter`.

## License and references

Adapter code: Apache-2.0. Tencent's binary SDK remains subject to Tencent's terms.

- [Tracelet](https://github.com/Ikolvi/Tracelet)
- [Tencent Flutter plugin used as an API reference](https://github.com/kuailezhiyuan/tencent_location_flutter_plugin)
