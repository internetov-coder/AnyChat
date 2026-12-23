# AnyChat native migration

AnyChat's native preview uses Kotlin, Jetpack Compose, Room and a Rust math kernel. The Flutter app is still the production release. The preview application ID is `com.anychat.app.nativepreview`, so both apps can coexist on the same device.

## Preview features

- Material 3 Expressive, system, light, dark, monochrome and dynamic colors. English, Russian and Ukrainian resources.
- OpenAI Chat Completions and Responses, Anthropic Messages and Gemini GenerateContent with streaming, provider catalog capability metadata, native tool calls, reasoning and usage. Provider-issued continuation data is scoped to the originating provider and model.
- OpenAI-compatible image generation and editing, Gemini image generation and editing, separate chat and image model selection, encrypted credentials.
- Searchable activity-ordered conversations, archive and trash with restore, bulk actions by long press, and JSON or Markdown export. Restoring a chat from the trash returns it to its original section. Projects support default models and project documents, and chats support drafts, edited-message forks, alternative answers, retry and cancellation. Long requests retain recent complete turns within an estimated context budget while keeping the complete local history.
- Personal assistant profiles with a full-page editor, customizable animated AnyChat badges, duplication, a separate default for new chats, provider/model preferences, generation options, tool permissions and opt-in scoped memory.
- Persistent chat attachments and a searchable file library for chat and project attachments, with media/document filters, system sharing and reuse in the composer. Also supports incoming Android share and text-processing intents and image saving.
- Markdown, LaTeX, code copy/export, Mermaid, SVG, charts, heatmaps, mathematical plots, interactive declarative components and offline maps with zoom and marker details.
- Android push-to-talk voice conversation with transcript review and response playback.
- Multi-step agent tool calls, Brave/Exa web search, Markdown skills, remote HTTP/SSE and local stdio MCP, and access to a user-selected workspace. File changes and external tool execution use explicit approvals.
- ARM64 PRoot and optional Chroot support. Environment availability depends on the physical device.
- Scheduled text prompts with cancellation from their running notifications, opt-in notifications for regular responses completed in the background, and provider-reported usage statistics by model and date. Private sessions with temporary attachments and native workspace backup/restore. Workspace archives exclude provider credentials and connection configuration.
- Transactional import of Flutter gzip backups (versions 1 and 2), including editable chats, branches, alternative answers, projects and attachments. Imports are deduplicated by archive checksum.

## Build and validation

The [Native Preview workflow](https://github.com/internetov-coder/AnyChat/actions/workflows/native-preview.yml) runs JVM tests, Android lint, Rust tests and compilation for three Android ABIs, and a signed debug APK build. Download the `AnyChat-native-preview` artifact for physical-device testing. Android 7.0/API 24 and later are supported.

The current migration maintains CI-validated preview builds. End-to-end verification of the complete feature set on physical devices, production data migration and the release cutover are pending.

Native toolchain: JDK 21 for Gradle, JVM 17 target, Gradle 9.6.0, Android SDK 37.0. The project uses the repository's MIT license. See [the migration parity matrix](../docs/kotlin-migration-parity.md).
