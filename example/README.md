# Android example

Run flutter pub get and flutter run from this directory on an Android device.
Enter an Android key configured for the example package and signing certificate,
then request a location. The app is assumed to have already completed its consent
flow, and the SDK agreement flag is fixed to true. No key is bundled.

The example exercises foreground permission and a one-shot position. Use the
consuming application's existing Tracelet configuration and background permission
flow for recording tests. The example fixes minSdk to 26 and uses the standalone
package's AGP/Kotlin/Gradle versions for reproducible integration builds.

Android package: dev.tracelet.tencent.example.tracelet_tencent_example.
Use the signing certificate reported by the example's Gradle signingReport task.
