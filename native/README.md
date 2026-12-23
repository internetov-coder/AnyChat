# AnyChat native migration

This standalone Android module is a Kotlin/Jetpack Compose migration preview with a native conversation engine. The existing Flutter app remains the production app.

## Preview features

- Material 3 Expressive theme, system/dark/light appearance and Android dynamic colors.
- English, Russian and Ukrainian resources.
- Provider and model management, OpenAI Chat Completions and Responses, Anthropic, and Gemini text streaming, and OpenAI-compatible image generation.
- Encrypted provider credentials, local native conversations, cancellation, retry, and usage display.
- Chat projects, searchable history, persistent drafts, edited-message forks, and personal assistant profiles with opt-in scoped memory notes.
- Separate image model configuration, including the provider default, and original AnyChat assistant mark.
- Persistent chat attachments and project documents, UTF-8/UTF-16 text and supported media parts.
- Native Markdown, tables, code copy/export, diagrams, charts, fixed-bound mathematical plots, declarative interactive widgets, offline maps, and SVG.
- Android speech recognition and on-demand response playback.
- Agent mode with multi-step tool calls, Brave/Exa, Markdown skills, remote MCP tools, and explicitly selected workspace files. File modifications and MCP calls require approval.
- Local chat history preview from AnyChat gzip backups (versions 1 and 2), with branch selection, usage, reasoning and attachment names.
- Atomic imports into a separate Room database, deduplicated by the decoded archive checksum.
- Bounded compressed/decoded input and attachment checksums. Individual message previews are limited to 128 Ki UTF-16 code units. The original backup is kept by the user and is needed for the future full migration.

Imported Flutter history stays read-only in the preview. Newly created native chats support text and image generation. The preview includes embedded ARM64 PRoot, optional Chroot, local stdio MCP and explicitly confirmed Linux or root commands. Full legacy attachment restoration and background agent workflows remain migration work. The preview debug application ID is `com.anychat.app.nativepreview`, allowing it to coexist with the Flutter app.

## Build and validation

The Native Preview workflow runs JVM tests, Android lint and a debug APK build on GitHub Actions. Download the `AnyChat-native-preview` artifact to install it on a physical Android device. Android 7.0/API 24 and later are supported.

Native toolchain: JDK 21 for Gradle, JVM 17 target, Gradle 9.6.0, Android SDK 37.0. The project uses the repository's MIT license. See [the migration parity matrix](../docs/kotlin-migration-parity.md). The Rust math kernel is built for three Android ABIs by CI and evaluates bounded declarative expressions locally.
