# AnyChat native migration

This standalone Android module is an early Kotlin/Jetpack Compose migration milestone. The existing Flutter app remains the production app.

## Preview features

- Material 3 Expressive theme, system/dark/light appearance and Android dynamic colors.
- English, Russian and Ukrainian resources.
- Local chat history preview from AnyChat gzip backups (versions 1 and 2), with branch selection, usage, reasoning and attachment names.
- Atomic imports into a separate Room database, deduplicated by the decoded archive checksum.
- Bounded compressed/decoded input and attachment checksums. Individual message previews are limited to 128 Ki UTF-16 code units. The original backup is kept by the user and is needed for the future full migration.

The preview is read-only with respect to the imported chat history. Provider credentials, model requests, full attachment contents and agent actions belong to later migration stages. The preview debug application ID is `com.anychat.app.nativepreview`, allowing it to coexist with the Flutter app.

## Build and validation

The Native Preview workflow runs JVM tests, Android lint and a debug APK build on GitHub Actions. Download the `AnyChat-native-preview` artifact to install it on a physical Android device. Android 7.0/API 24 and later are supported.

Native toolchain: JDK 21 for Gradle, JVM 17 target, Gradle 9.6.0, Android SDK 37.0. The project uses the repository's MIT license. See [the migration parity matrix](../docs/kotlin-migration-parity.md). Rust is planned for pure computation where its cost and benefits are demonstrated.
