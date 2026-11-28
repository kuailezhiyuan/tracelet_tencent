import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

/// Configures the Android Tencent location adapter used by Tracelet.
///
/// Adding this plugin selects Tencent for all Tracelet location requests in the
/// app process. Configure it before Tracelet.ready(). The app handles consent;
/// this adapter passes true to Tencent's SDK agreement flag at initialization.
abstract final class TraceletTencent {
  static const MethodChannel _channel = MethodChannel('tracelet_tencent');

  static void _requireAndroid() {
    if (kIsWeb || defaultTargetPlatform != TargetPlatform.android) {
      throw UnsupportedError(
        'tracelet_tencent currently supports Android only.',
      );
    }
  }

  /// Persists the Android SDK key for foreground and background requests.
  ///
  /// SDK initialization is deferred until the first location request. Once
  /// initialization has been attempted, changing the key requires a process
  /// restart. Repeated calls with the same key are supported.
  static Future<void> configure({required String androidApiKey}) async {
    _requireAndroid();
    if (androidApiKey.trim().isEmpty) {
      throw ArgumentError.value(
        androidApiKey,
        'androidApiKey',
        'Must not be empty',
      );
    }
    await _channel.invokeMethod<void>('configure', <String, Object>{
      'androidApiKey': androidApiKey.trim(),
    });
  }

  /// Returns configuration and registration state without exposing the API key.
  static Future<TraceletTencentStatus> getStatus() async {
    _requireAndroid();
    final map = await _channel.invokeMapMethod<String, Object?>('getStatus');
    if (map == null) {
      throw StateError('The native adapter returned no status');
    }
    return TraceletTencentStatus(
      registered: map['registered'] as bool,
      configured: map['configured'] as bool,
      initialized: map['initialized'] as bool,
      continuousSubscriptions: map['continuousSubscriptions'] as int,
      singleRequests: map['singleRequests'] as int,
    );
  }
}

/// Current native adapter state. No credentials or location data are included.
@immutable
final class TraceletTencentStatus {
  const TraceletTencentStatus({
    required this.registered,
    required this.configured,
    required this.initialized,
    required this.continuousSubscriptions,
    required this.singleRequests,
  });

  final bool registered;
  final bool configured;
  final bool initialized;
  final int continuousSubscriptions;
  final int singleRequests;
}
