# Contributing

Keep Tencent SDK details inside this package. Do not add vendor-specific state or persistence interfaces to Tracelet or the consuming app's generic recording layer.

Consent is handled by the app; the backend deliberately sets Tencent's SDK agreement flag to true. Keep startup registration independent from Flutter-engine attachment and SDK initialization and defer SDK creation until a configured request. Preserve WGS84, original fix timestamps, cancellation isolation and per-callback ownership.

Exceptions must propagate or be logged with operation context, the error and available stack trace. Retrying or continuing after an error still requires a log. Keep tests and mocks under test/ or android/src/test/.

Run Dart format, analysis and Flutter tests for Dart changes. Run the Android tests from README for native changes. Tests do not need an SDK key. Report real-device verification separately.
