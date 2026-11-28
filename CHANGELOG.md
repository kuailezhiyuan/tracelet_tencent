## Unreleased

- Leave single-request cadence at the SDK default, simplify subscription rollback, and report conversion errors only once.

- Keep the Android bridge focused on request/result mapping: remove adapter-level interval, distance and duplicate filtering, clock reconciliation, numeric quality gates and extra single-request timeout policy.
- Preserve queued fixes when updating an existing subscription; cancellation and listener ownership remain isolated.
- Forward SDK timestamps unchanged apart from elapsed-time unit conversion. WGS84 and supported-priority contracts remain enforced.

## 0.1.0

- Add an Android-only Tencent location adapter for Tracelet.
- Register the provider at native process startup and persist API Key configuration.
- Support continuous subscriptions, isolated single requests, cached positions, cancellation and late-callback suppression.
