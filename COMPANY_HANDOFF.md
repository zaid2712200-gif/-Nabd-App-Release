# Nabd — Company handoff checklist

## Included in this delivery
- Android source project (Kotlin + Jetpack Compose).
- Muted, looping Nabd intro video integrated into the home screen.
- Arabic speech input, local phone commands and Claude/Gemini intent parsing.
- ElevenLabs Arabic male voice (editable Voice ID), with Android TextToSpeech fallback.
- API keys encrypted at rest with Android Keystore.
- GitHub Actions workflow for a debug APK artifact.

## Before a customer / production release
1. **Move company API credentials behind a backend.** Do not distribute shared Claude, Gemini or ElevenLabs keys in the APK. The on-device encrypted fields are intended for user-provided test keys, not a multi-user company secret store.
2. **Set up a release signing key** owned by the company and configure it as protected CI secrets. Never commit the keystore or passwords.
3. **Validate permissions and policy** for microphone, speech recognition, foreground microphone service and draw-over-other-apps behavior on target Android versions. The floating bubble should be opt-in.
4. **Publish a privacy policy and terms** that explain microphone use, cloud AI providers, voice synthesis, data retention and support contacts.
5. **Run device tests** on the company's supported Android models and versions, including offline mode, denied permissions, no API keys, network errors and interrupted playback.
6. **Complete a signed release build** and security / legal review. The included CI artifact is a debug APK, not a store-ready release.

## Build
Use JDK 17 and Android SDK 35. From the project root:

```bash
gradle :app:assembleDebug --no-daemon
```

The included GitHub Actions workflow builds the debug APK and stores it as an artifact named `nabd-apk` for 30 days.
