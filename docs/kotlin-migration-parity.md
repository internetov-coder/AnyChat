# AnyChat Native: функциональный паритет с MD3-Agent и план миграции

Дата исследования: 22 декабря 2026 года.

## 1. Результат исследования и границы проекта

Цель — перевести AnyChat на нативный Android с Kotlin, Jetpack Compose и Material 3 Expressive. Rust применять в вычислительных компонентах, где он уменьшает сложность, расход памяти или риск ошибок. Целевой продукт объединит полезные функции MD3-Agent и собственные возможности AnyChat, сохраняя оригинальное оформление и совместимость с данными Flutter-версии.

Исследованные снимки репозиториев:

| Проект | Ревизия | Состояние |
|---|---|---|
| AnyChat | [7585a44](https://github.com/internetov-coder/AnyChat/tree/7585a443a7eac27cbb3cf341500a1cbddf308dd9) | Alpha 80, Flutter, Android API 24+, схема Drift 13 |
| MD3-Agent | [5a506da](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86) | main после v0.9.9, 198 коммитов, minSdk 29, targetSdk 36 |

Для MD3-Agent локально изучены структура всех каталогов приложения, реестр инструментов, архитектурные связи, основные сетевые адаптеры, сущности БД, настройки, компоненты интерфейса, Android Manifest, тесты, десять скриншотов и история Git. В исследованном снимке 547 Kotlin-файлов приложения, 123 Kotlin-файла тестов и девять базовых локализаций. README описывает более ранний набор функций, поэтому при расхождении приоритет у текущего исходного кода. Проверка реализации была статической: APK MD3-Agent не собирался и не запускался на телефоне.

Для AnyChat использованы исходники и существующий опыт проверки Alpha 80; дополнительно построена структурная карта в `graphify-out/` (3 080 узлов, 4 620 связей, 149 сообществ). Граф вспомогательный: диагностикой обнаружено 191 ребро с отсутствующим конечным узлом, 8 с недостающим endpoint, 11 петель и схлопывание 561 связи с одинаковыми концами. Факты о функциях проверялись по исходникам и истории, а не только по выводу графа.

### Лицензия и собственный визуальный стиль

MD3-Agent распространяется под [GPL-3.0](https://github.com/huecoder/MD3-Agent/blob/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/LICENSE), AnyChat — под [MIT](https://github.com/internetov-coder/AnyChat/blob/7585a443a7eac27cbb3cf341500a1cbddf308dd9/LICENSE). Для сохранения MIT следует разработать новые публичные интерфейсы, алгоритмы и UI самостоятельно, используя проект-ориентир для определения поведения функций. Код, ассеты, уникальные аватары, шрифтовые файлы и тексты MD3-Agent не являются частью плана переноса. Сторонние библиотеки подбираются отдельно с проверкой их лицензий, зависимостей и необходимых уведомлений. Уже используемые AnyChat нативные и визуализационные компоненты также должны сохранить их собственные условия распространения.

## 2. Архитектура MD3-Agent и эволюция проекта

### Текущие подсистемы

| Подсистема | Что обнаружено в исходниках | Вывод для AnyChat |
|---|---|---|
| Композиция зависимостей | `AppContainer.kt` связывает репозитории, Room, настройки, HTTP, голос, память, MCP, задачи и ConversationRunner; application scope с SupervisorJob | Один composition root и явная передача зависимостей. Hilt не обязателен; не нужно вручную вводить DI во все сущности. |
| Сессии | `conversation/ConversationRunner.kt`, TurnAssembler, ReplyRetry, StreamRetry, ToolApprovals, UserPrompts; потоковые черновики и очереди по идентификаторам чатов | Отделить долгоживущий движок от экрана и предоставить UI поток событий. |
| API | `llm/wire/`: Chat Completions, Responses, Anthropic, Gemini, image endpoints; сохранение reasoning trace, tool-call accumulator, единый клиент | Сохранить AnyChat-парсеры по поведению, расширить адаптеры по возможностям форматов, не завязывать запросы на виджет. |
| Данные | Room с отдельными сущностями chats/messages/folders/memories/reminders/revisions; DataStore и SecretCipher; отдельное хранилище вложений | Мигрировать Drift на новую Room-схему с проверяемым импортом; отделить секреты. |
| Персонализация | `AgentProfile` содержит prompt, голос, цвет, фигуру, список рабочих фигур и overrides инструментов. ChatEntity хранит агент и закреплённую модель | Агент, профиль модели, проект и чат — отдельные сущности. |
| Инструменты | ToolRegistry, специализированные пакеты, динамический MCP, события запросов согласования, большие результаты вынесены из контекста | Единый типизированный каталог и централизованная проверка разрешений. |
| Фон | BackgroundWorkService, WorkNotifier, NotificationActionReceiver, reminder repository и alarms, состояние сети/видимости | Жизненный цикл Android и однозначное управление отменой со стороны пользователя. |
| Голос | VoiceRecorder, DictationViewModel, TranscriptionClient, SpeechSynthesizer, ReplySpeaker, SpeechChunker, провайдеры распознавания и озвучки | Голосовой слой независим от chat provider; отдельная озвучка каждого агента. |
| UI | feature/<экран>, ui/theme, ui/components, ui/avatar, ui/navigation, canvas diagrams/graphs, Compose state | Единый дизайн-токен и UDF; отдельные рендереры для больших блоков. |
| Android | assistant role/session, share/process-text, notifications, SAF/файлы, tiles, согласованные пользовательские разрешения | Нативные Android capabilities в отдельном слое; пользователь контролирует области доступа. |

### История: что было добавлено после первоначального README

| Период / ревизия | Подтверждённые изменения |
|---|---|
| 7–8 октября, `b97e377` → `519db39` | Базовый ассистент, раздельный голос, TTS чанками, разрешения инструментов, файлы, асинхронные задачи, memory, MCP OAuth и формы, напоминания и папки, анимированные аватары. |
| 9–10 октября, `c45a554`, `19c9043` | Архив/корзина, поиск, файловая библиотека, отдельные агенты и нативные API-форматы. |
| 15–17 октября, `cb25483` и следующие | Сохранение позиции списка при стриминге, формулы LaTeX, reasoning signatures, voice per agent, вложения/вставка, режимы печати, фоновые уведомления и сетевое восстановление. |
| 18–22 октября, `201d36d` | Настраиваемые режимы продукта и onboarding, поиск настроек, UI моделей с фильтрами, история веток, predictive back, подготовка ревизий файлов, богатый Markdown. |
| 2 ноября, `fa96ae7` | Сворачивание длинных сообщений, настройка окна контекста для модели, нечувствительность поиска к регистру, языки поиска. |
| 25–29 ноября, `292d316`, `8c9435d`, `a94dd4e` | Responses и отдельная авторизация, Incognito, навыки, генерация изображений, inline media, цитаты, статистика, slash-меню, очередь, background tasks и видеопросмотр. |
| 7 декабря, `4ac8203`, `4b8cba7`, `c1fb869`, `e14c502` | Компактизация контекста, возврат к сообщениям, просмотр изменений файлов, Linux-окружение, редизайн агента/voice/memory, дополнительные уровни reasoning, ZIP-бэкап. |
| 12 декабря, `22d0f2a`, `b127673`, `5a506da` | Выборочный импорт/экспорт чатов, памяти, настроек, навыков и вложений с предварительной оценкой; скачивание обновления внутри приложения. |

Полная [история коммитов](https://github.com/huecoder/MD3-Agent/commits/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/). Для планирования переносим подтверждённое поведение актуального снимка, более поздние изменения сверяем перед реализацией конкретного этапа.

## 3. Матрица функционального паритета

Обозначения: **Есть** — функция уже существует в AnyChat и необходима в нативном релизе. **Расширить** — есть основа, но нужна более полная реализация. **Новая** — потребуется самостоятельная реализация. **Сверх** — возможность AnyChat выходит за функциональность обнаруженного MD3-Agent и должна сохраниться. **Опционально** — развивать после основных возможностей, с учётом разрешений, платформы и полезности. Номера P0–P12 соответствуют плану ниже. Это оценка по исходникам; наличие интеграции в MD3-Agent не является доказательством работы каждого сценария в рантайме.

### A. API, модели и качество ответов

Источники: MD3-Agent `llm/ChatCompletionClient.kt`, `llm/wire/`, `llm/models/`, `data/models/ModelCatalog.kt`, `feature/models/`, `llm/auth/`, `conversation/TurnAssembler.kt`. AnyChat `lib/features/providers/data/`, `domain/model_info.dart`, `chat/state/chat_session.dart`, `test/adapters_test.dart`.

| № | Функция MD3-Agent / целевая возможность | AnyChat | Этап / критерий |
|---|---|---|---|
| A01 | OpenAI Chat Completions, произвольный base URL | Есть | P2: реальные SSE, JSON fallback, ключ и User-Agent |
| A02 | OpenAI Responses | Есть, текст/изображения; native tools ограничены | P2/P5: отдельные адаптеры, события completion/incomplete/error; тесты protocol-specific |
| A03 | Anthropic Messages | Есть | P2/P5: мультимодальность, SSE, корректные роли, native tool lifecycle |
| A04 | Gemini GenerateContent | Есть | P2/P5: части, thinking, usage, native tool lifecycle |
| A05 | Несколько сохранённых провайдеров | Есть | P1/P2: перенести идентификаторы, названия, адреса и формат |
| A06 | Дополнительные HTTP headers | Расширить: есть User-Agent и api-key/Bearer | P2: валидация имён и значений, не раскрывать значения чувствительных заголовков |
| A07 | Проверка ключа и базового URL | Есть | P2: понятные ошибки и отмена |
| A08 | Каталог моделей, кэш, поиск | Есть | P2: сохранить TTL и ручное обновление; отдельные метаданные для provider/model |
| A09 | Ручной ID модели | Есть | P2: неизвестные возможности представлены tri-state |
| A10 | Фильтры vision/reasoning/image output | Расширить: иконки есть | P2/P8: фильтры по объявлениям каталога |
| A11 | Разные уровни reasoning, включая max | Расширить: low/medium/high и объявленные уровни | P2: не навязывать max модели без поддержки |
| A12 | Выбор модели/effort для каждого чата | Расширить: глобальная модель и модель проекта | P3/P5: локальный override, воспроизводимая история |
| A13 | Native tool calling на нескольких API | Расширить: OpenAI chat; для остальных JSON fallback | P5: тесты идентификаторов, результатов, границ capability; без отправки схем неподдерживающим моделям |
| A14 | Signed reasoning/thought signatures при повторном запросе | Расширить: есть текст и usage, сохранение подписей ограничено | P5: хранение opaque protocol metadata с привязкой к формату и модели |
| A15 | OpenAI reasoning_details | Есть частично | P2/P5: отображение разрешённых текстовых полей без дублирования, opaque replay где необходимо |
| A16 | Reasoning card и токены для каждого tool round | Есть | P2/P4: не теряются при cancel/ошибке/сохранении |
| A17 | Prompt caching Anthropic и кеш-поля других gateway | Расширить: чтение кеша, включая Nous | P2: тесты nested и top-level cache, отличать unknown от 0 |
| A18 | Токены live/итоговые и окно контекста | Есть | P2/P3: учёт input/output/thinking/cache и приближённого значения, не суммировать контекст как текущий запрос |
| A19 | Изменяемый контекст по модели | Расширить: глобальный лимит/каталог | P3: per-model override с привязкой к провайдеру |
| A20 | Статистика использования по дням/неделям/месяцам/моделям | Новая: сейчас суммы чата | P10: агрегаты и provenance поля, стоимость только если достоверно задана |
| A21 | Ручной Retry и восстановление временного сетевого отказа | Есть/расширить | P2/P7: backoff/Retry-After; безопасно до принятого ответа, без повторных побочных эффектов |
| A22 | Раздельная авторизация ChatGPT/Responses | Опционально | P11: только публично поддерживаемые способы OAuth/API, официальный API key остаётся базой |
| A23 | Прямые подключения, DoH и настройки сети | Расширить: direct HTTP | P10: пользовательские настройки DNS при необходимости, TLS по умолчанию, локальные HTTP endpoint требуют явной настройки |

### B. Чаты, история и проекты

Источники: MD3-Agent `data/chat/`, `feature/home/`, `feature/chat/`, `data/db/Entities.kt`, `conversation/Compaction.kt`. AnyChat `features/home/`, `chat_repository.dart`, `message_repository.dart`, `project_repository.dart`, `answer_variants.dart`, `chat_backup.dart`.

| № | Функция | AnyChat | Этап / критерий |
|---|---|---|---|
| B01 | Потоковый чат, Stop, частичные ответы | Есть | P2/P3: сохранение принятого текста при отмене и ошибке |
| B02 | История по активности | Есть | P3: последнее сообщение пользователя сохраняет порядок |
| B03 | Автозаголовок | Есть | P3: локальный fallback, отключение автогенерации по желанию |
| B04 | Иконка, форма, цвет и ручной внешний вид чата | Новая | P4: оригинальная палитра AnyChat и доступность |
| B05 | Папки истории | Есть/Сверх: проекты с контекстом | P3: сохранить проекты, добавить независимую классификацию папок при необходимости |
| B06 | Архив | Новая | P3: хранится вне основного списка, обратимое действие |
| B07 | Корзина и период хранения | Новая | P3: восстановление и удаление по явному запросу, автоочистка по заданному сроку |
| B08 | Свайп-действия настраиваемые | Новая | P3/P4: Undo, возможность отключить жест |
| B09 | Выделение и массовые действия | Есть частично: bulk delete | P3: архив/перенос/выбор, стандартная доступность |
| B10 | Полнотекстовый поиск заголовков и сообщений | Есть | P3: кириллица, Unicode casefold, найденный фрагмент и переход |
| B11 | Сохранение черновика на чат | Новая/расширить: композитор в памяти | P3: process restart и разные чаты; без перезаписи чужого ввода |
| B12 | Редактирование пользователя | Есть | P3: создаёт новую историю, исходник доступен |
| B13 | Регенерация ответа + версии | Есть | P3: сохранить альтернативы и предыдущие payload |
| B14 | Ветвление с любого сообщения | Есть | P3: стабильные идентификаторы и история ветвей |
| B15 | Rewind и revert | Расширить | P3/P9: предварительный просмотр и новая обратимая ветвь; пользователь решает, что восстановить |
| B16 | Компактизация истории | Есть: новый чат с summary | P3/P7: опциональная отметка summary в той же ветви, оригинальная история доступна |
| B17 | Контекст проекта, инструкции, файлы, pinned model | Сверх | P3/P8: перенос всех проектов и привязок |
| B18 | Цитирование сообщения, quote pills и переход | Новая | P3/P4: устойчивые message references |
| B19 | Компактная и классическая шапка | Реализованы переключение, жесты заголовка и значка, три режима индикатора контекста | P4: проверить узкий экран, крупный шрифт и клавиатуру на устройстве |
| B20 | Очередь сообщений во время ответа | Новая | P7: отображение, удаление, pause, отмена без дубликатов |
| B21 | Инкогнито | Новая | P10: приватная временная БД/файлы, без memory/tools cross-chat по умолчанию |
| B22 | Экспорт Markdown / JSON | Есть JSON | P3/P8: экспорт сохранившийся формат + Markdown по желанию |
| B23 | Бэкап чатов и вложений | Есть | P0/P3: читать оба legacy-формата, проверять ссылки и целостность |
| B24 | Выборочный импорт/экспорт настроек, памяти, навыков | Новая | P10: preview added/replaced/unchanged, конфликт по ID |
| B25 | Переход к чату из ссылок внутри ответа | Новая | P3/P4: показывать только объекты текущего пользователя/режима; безопасная обработка ID |

### C. Мультимодальность, изображения, файлы

Источники: MD3-Agent `llm/wire/OpenAiImagesWire.kt`, `GeminiGenerate.kt`, `conversation/GeneratedImages.kt`, `data/attachments/`, `data/files/`, `data/media/`, `feature/files/`, `feature/chat/lightbox/`, `data/changes/`. AnyChat `chat_media.dart`, `ChatMedia.kt`, `archive_attachment.dart`, `attachment_view.dart`, `pdf_preview.dart`, `project_repository.dart`.

| № | Функция | AnyChat | Этап / критерий |
|---|---|---|---|
| C01 | Текстовые/исходные файлы, inline text | Есть | P3/P8: UTF-8, ограничения размера, исходник сохраняется |
| C02 | Изображения для vision-модели | Есть | P8: capability + формат, предпросмотр, ориентация EXIF |
| C03 | Качество/сжатие фото для запроса | Расширить | P8: оригинал в архиве и отправляемая копия с явным размером |
| C04 | Видео и аудио вход | Есть для поддерживающих API | P8: проверка declared modality, форматы и ограничения gateway |
| C05 | PDF-текст, локальный просмотр, цитаты страниц | Сверх | P8: не потерять исходник/хеш/страницы; fallback старых Android |
| C06 | Нативный PDF для моделей с pdf_input | Новая/расширить | P8: отдельная modality; прямой файл только по поддерживаемой схеме и с согласия |
| C07 | ZIP с извлечением текстовых файлов | Сверх | P8: bounded stream, пропуск двоичных, тест повреждённых архивов |
| C08 | Генерация изображений OpenAI image endpoints | Новая | P8: валидный запрос, выбор image-модели, отмена, сохранение результата |
| C09 | Генерация и редактирование изображений | Новая | P8: image-edit при наличии поддержки, без отправки неподдерживаемого типа |
| C10 | Gemini image output и multimodal response | Новая | P8: текст + изображение в одном сообщении, отдельная attachment part |
| C11 | Изображения как base64/data URL/remote URL | Расширить | P8: bounded storage, доверенный MIME, редактирование метаданных, обработка недоступных URL |
| C12 | Inline иллюстрации, подписи, альбомы | Есть/расширить: галереи anychat-ui | P4/P8: карточка, lightbox и доступные описания |
| C13 | Video viewer и audio player | Расширить | P8: Media3 по необходимости, системный audio focus |
| C14 | Fullscreen lightbox, zoom, save/share | Есть частично | P8: стандартные URI и MediaStore/SAF, pinch работает без захвата чата |
| C15 | Drag/paste фото, Android Share/Process Text | Расширить | P8/P11: URI grants, preview и подтверждение отправки |
| C16 | Библиотека отправленных файлов, загрузок, папок | Новая | P8: единый индекс attachment metadata, детали и поиск |
| C17 | Выбор ряда, массовый share/delete | Новая | P8: операции с пользовательскими файлами в разрешённой области |
| C18 | Доступ к файлам через системный picker и workspace | Есть | P8/P9: scoped storage, persistable permissions, пользователю видна область |
| C19 | Изменения файлов, diff и подтверждение | Есть частично | P9: версионированные snapshots, повторная проверка состояния перед записью |
| C20 | Отмена изменений и проверка результата | Новая | P9: пользовательская операция возврата к версии внутри выбранной папки |
| C21 | Дедупликация вложений по хешу | Сверх | P1/P8: одна копия blob, ссылки из всех веток, безопасная сборка неиспользуемых данных |
| C22 | Лимиты/прогресс загрузки | Есть/расширить | P8: streamed imports, не загружать 20MB целиком в UI |

### D. Память, профили, навыки и инструменты

Источники: MD3-Agent `data/memory/`, `data/settings/AgentSettings.kt`, `ToolSettings.kt`, `ModeSettings.kt`, `prompt/`, `skills/`, `tools/`, `feature/settings/MemorySettingsScreen.kt`, `AgentEditorScreen.kt`, `AppContainer.kt`. AnyChat `agent/skills/`, `agent_models.dart`, `agent_protocol.dart`, `agent_tools.dart`, `agent_approval.dart`, системные инструкции.

| № | Функция | AnyChat | Этап / критерий |
|---|---|---|---|
| D01 | Несколько персонализированных агентов | Новая: сейчас единый agent mode | P5/P6: создание/редактирование/дублирование/удаление профиля |
| D02 | AgentProfile с prompt, аватаром, именем, голосом | Новая/расширить | P6: проект AnyChat, собственные визуальные пресеты |
| D03 | Агент по умолчанию и назначение на чат | Новая | P6: смена default не меняет существующие чаты |
| D04 | Глобальный/per-chat/per-project prompt | Есть | P3/P6: порядок композиции задан явно, конфликт настроек отображается |
| D05 | Шаблонные переменные времени/локали/агента | Новая | P6: ограниченные подстановки, пользовательский контроль device metadata |
| D06 | Глобальные и per-agent политики инструментов | Расширить | P5/P6: централизованная capability проверка и полный UI |
| D07 | Подтверждение конкретного действия, сессия согласований | Есть частично | P5: точное описание и аргументы, ясный scope, отмена; чувствительные действия обязательны к ручному подтверждению |
| D08 | Instant memory для устойчивых настроек | Новая | P6: размер ограничен, редактируемая, пользователь выбирает, что помнить |
| D09 | Long-term memory, поиск по ключевым словам | Новая | P6: локальный FTS/ранжирование, владелец/агент/проект |
| D10 | Embeddings OpenAI/Gemini | Новая | P6: opt-in отдельный endpoint, размерность и версия модели, reindex, fallback keyword |
| D11 | Создание/правка/удаление памяти | Новая | P6: прозрачный журнал, просмотр, ручное управление, чувствительные записи с разрешением |
| D12 | Управление объёмом памяти в prompt | Новая | P6: budget, relevance threshold, provenance, dedup |
| D13 | Автоподстановка релевантных Skills | Есть | P5/P6: Markdown+YAML, включение, ручной выбор и безопасные инструкции |
| D14 | Поиск/импорт архива навыков, каталог | Расширить: локальный .md | P6: импорт с preview, защита от traversal, проверка источника; содержимое данных без автоматического исполнения |
| D15 | Список задач todo | Новая | P5/P7: видимые статусы, progress, восстановление после перезапуска |
| D16 | Ask-user: опрос и форма, ожидание ответа | Новая/частично: локальные anychat-ui формы | P5: состояние WaitingForInput, связанное с конкретным invocation |
| D17 | Динамический каталог инструментов и группировка UI | Расширить | P5/P6: выбранные модели, scope, capability, поиск настроек |
| D18 | Слои persona/skills/memory/project/history | Расширить | P6: стабильный порядок приоритетов, ограничение контекста, недоверенный внешний текст |
| D19 | Режимы «чат», «ассистент», «разработчик» | Новая | P6/P11: presets видимости и возможностей, отсутствие скрытого повышения прав |

### E. Реестр инструментов и MCP

В текущем `AppContainer.kt` зарегистрировано 35 встроенных инструментов, в отличие от 29 в README. Перечень ниже группирует **все 35** по назначению; интерфейсы любой внешней операции проходят проверку разрешений на уровне приложения. Цель — полезный функционал, не копирование внутреннего протокола или моделей доступа MD3-Agent.

| № | Семейство / инструменты MD3-Agent | AnyChat | Этап / целевое поведение |
|---|---|---|---|
| E01 | WebSearchTool | Есть: Brave, Exa | P5/P6: расширить DuckDuckGo/SearXNG и пользовательские JSON search adapters |
| E02 | ReadWebpageTool | Новая | P6: пользовательский URL, ограниченный объём, plain text, цитируемые источники |
| E03 | WeatherTool | Новая | P6: погода по явно указанному месту; ручной ввод без geo permission по умолчанию |
| E04 | ReadScreenTool | Опционально | P11: передача выбранного пользователем текста экрана, с явным раскрытием контекста |
| E05 | PhoneScreenTool | Опционально | P11: системные способы получения разрешённого пользователем контекста, без скрытого мониторинга |
| E06 | PhoneScreenshotTool | Опционально | P11: явное подтверждение снимка, локальный preview перед передачей модели |
| E07 | PhoneActionTool | Опционально | P11: ограниченные пользовательские действия через системные разрешения, ручное подтверждение чувствительных действий |
| E08 | PhoneHandoffTool | Новая/опционально | P11: приоритет ручного управления, видимое состояние, остановка |
| E09 | ShowUiTool | Есть: anychat-ui превосходит базовые quick replies | P4/P5: единый формат визуальных событий, кнопки для ответа пользователем |
| E10 | ShowChartTool | Есть/Сверх: больше типов графиков | P4: адаптер события к текущим схемам, сохранить все графики |
| E11 | ShowDiagramTool | Есть/Сверх: Mermaid | P4: typed DSL и Mermaid, источник и экспорт |
| E12 | AskUserTool | Новая | P5: опрос/форма с ожиданием, cancel/skip |
| E13 | UseSkillTool | Есть | P6: явная загрузка enabled skill, автоподбор |
| E14 | TodoWriteTool | Новая | P7: журнал задач с безопасными обновлениями и видимым статусом |
| E15 | MemorySaveTool | Новая | P6: пользовательский контроль памяти |
| E16 | MemoryUpdateTool | Новая | P6: версия/preview для изменений |
| E17 | MemoryDeleteTool | Новая | P6: подтверждение, удаление записи и её индекса |
| E18 | MemorySearchTool | Новая | P6: ограниченный scope и локальная выдача |
| E19 | RunCommandTool | Есть: встроенное Linux-окружение | P9: сохранить пользовательский терминал, границы среды, остановку, ограничение ресурсов и явное подтверждение модельных команд |
| E20 | StopCommandTool | Расширить: отмена оболочки есть | P7/P9: отслеживать собственные активные задания и дозволенную пользователю отмену |
| E21 | RunPythonTool | Частично: Linux позволяет работать с Python | P9: отдельная пользовательская функция выполнения скриптов с теми же ограничениями среды; не подключать скрытый доступ к телефону |
| E22 | ListFilesTool | Есть | P8/P9: только выбранный workspace |
| E23 | ReadFileTool | Есть | P8/P9: локальное разрешение, ограниченные данные |
| E24 | WriteFileTool | Есть | P9: preview и подтверждение |
| E25 | EditFileTool | Расширить | P9: точечная правка с проверкой ревизии |
| E26 | SendFilesTool | Новая | P8: безопасный attachment result, пользователь подтверждает выдачу данных |
| E27 | SetReminderTool | Новая | P7: создание напоминания с видимым временем и подтверждением |
| E28 | ListRemindersTool | Новая | P7: текущие напоминания пользователя |
| E29 | CancelReminderTool | Новая | P7: явная отмена, идемпотентность |
| E30 | SetAlarmTool | Новая | P7: системный Clock intent, пользовательское действие |
| E31 | SetTimerTool | Новая | P7: аналогично Clock/доступный системный intent |
| E32 | ListChatsTool | Новая/опционально | P6/P10: разрешённый пользователем набор чатов, incognito исключается |
| E33 | ReadChatTool | Новая/опционально | P6/P10: явный выбор чата и scope; данные не читаются автоматически |
| E34 | SearchMessagesTool | Частично: UI FTS | P6/P10: использовать тот же индекс с ограничением области |
| E35 | ExportChatTool | Есть как пользовательское действие | P8/P10: экспорт только выбранного чата и подтверждение назначения |
| E36 | Динамические MCP инструменты Streamable HTTP | Есть | P5: совместимые сессии, каталог, аргументы и статусы |
| E37 | Legacy SSE MCP | Сверх: поддержка уже есть | P5: сохранить прежний транспорт и тесты |
| E38 | Bearer/headers, OAuth MCP | Расширить | P5/P10: стандартная OAuth-авторизация, доверенные redirect, защищённые токены |
| E39 | MCP elicitation формами и результатами | Новая | P5: пользовательские вопросы с validated schema, отмена и продолжение |
| E40 | Промпт-инструкции от сервера, вложения, overflow | Расширить | P5/P8: помечать server content недоверенным; большой payload сохранять как ограниченный preview |
| E41 | Параллельные независимые вызовы и multi-step цикл | Есть | P5: дедупликация, отмена и строгие ограничения, результаты в порядке tool call ID |

### F. Голос, фон, Android-интеграция

Источники: MD3-Agent `voice/`, `llm/TranscriptionClient.kt`, `llm/VoiceListClient.kt`, `system/notifications/`, `system/reminders/`, `conversation/BackgroundWorkService.kt`, `assistant/`, `system/tiles/`, `app/src/main/AndroidManifest.xml`. AnyChat `ChatMedia.kt`, `chat_composer.dart`, `chat_session.dart`, текущий Android Manifest.

| № | Функция | AnyChat | Этап / критерий |
|---|---|---|---|
| F01 | Системная диктовка | Есть | P8: доступный Android speech service, ошибки, отмена ввода |
| F02 | Запись голоса, уровни записи и остановка | Расширить | P8: runtime microphone permission, таймер, preview и delete |
| F03 | Remote transcription OpenAI/Gemini/ElevenLabs/поддерживаемые провайдеры | Новая | P8: opt-in отдельный voice provider, явно показанный destination |
| F04 | System TTS | Есть | P8: локаль, управление playback/audio focus |
| F05 | Provider TTS, список голосов и preview | Новая | P8: отдельный voice provider; воспроизведение без необходимости менять chat model |
| F06 | Голос на каждый профиль агента | Новая | P6/P8: выбор в редакторе, fallback System TTS |
| F07 | Потоковая озвучка ответов по предложениями | Новая | P8: sentence buffer, stop и без повторной озвучки уже прочитанного |
| F08 | Hands-free последовательный voice chat | Новая/расширение сверх базовой диктовки/TTS MD3-Agent | P11: добровольный режим push-to-talk или поддерживаемый realtime API, видимые микрофон и остановка |
| F09 | Стриминг вне Activity | Расширить: KeepAlive внутри Flutter процесса | P7: системно допустимый foreground lifecycle, уведомление |
| F10 | Несколько активных чатов с собственными отменой и статусом | Новая: сейчас один active request | P7: bounded concurrency и очередь, независимые state/job |
| F11 | Уведомление Stop, завершение и ошибка | Новая | P7: idempotent actions привязаны к конкретной задаче |
| F12 | Уведомления approval и вопросы | Новая | P7: безопасная индикация, sensitive approval открывает приложение |
| F13 | Время и usage в live status / promoted notification | Новая | P7: fallback обычный notification на старом API |
| F14 | Фоновый scheduler | Новая | P7: WorkManager для отложенной работы; политики Android и состояние сети |
| F15 | Напоминания, таймеры и системные часы | Новая | P7: alarm permissions только по назначению; восстановление после boot где разрешено |
| F16 | Индивидуальная видимость уведомлений на lockscreen | Новая | P7/P10: приватный default без текста переписки |
| F17 | Assistant role по выбору пользователя | Новая/опционально | P11: штатный Android выбор цифрового ассистента, fallback запуск обычного приложения |
| F18 | Assistant overlay/compact sheet | Новая/опционально | P11: клавиатура, прозрачные разрешения, переход в обычный чат |
| F19 | Системные Share, Process Text и shortcuts | Расширить | P11: видимый получатель, URI grants, пользователь завершает действие |
| F20 | Quick Settings tiles | Новая | P11: открыть чат/файлы/настройки, без скрытых действий |
| F21 | Device capability screen, разрешения и отзыв доступа | Расширить | P9/P11: текущие статусы, объяснение назначения, никаких автоматических обходов |
| F22 | Безопасные локальные среды Linux и рабочие папки | Сверх: Alpine и Debian, PRoot/Chroot | P9: сохранение совместимости и проверка безопасной очистки среды; существующие привилегированные режимы только в явно включаемом пользователем режиме с обязательными согласованиями |
| F23 | Termux/Shizuku/root режимы референса | Опционально | P9/P11: оценивать только реальные легитимные сценарии; встроенный AnyChat Linux остаётся главным, привилегии не обязательны |

### G. Интерактивные ответы, выразительный интерфейс и производительность

Источники: MD3-Agent `feature/chat/`, `feature/chat/diagram/`, `ui/markdown/`, `ui/math/`, `ui/avatar/`, `ui/theme/`, `ui/components/`, `ui/navigation/`, `feature/onboarding/`, `feature/playground/`. AnyChat `chat_markdown.dart`, `chat_generative_blocks.dart`, `chat_chart.dart`, `chat_math.dart`, `chat_ui.dart`, MermaidRenderer, world map.

| № | Функция | AnyChat | Этап / критерий |
|---|---|---|---|
| G01 | Markdown, заголовки/цитаты/списки/таблицы | Есть | P4: GFM, вложенные списки, широкие таблицы с прокруткой |
| G02 | Code highlighting/copy/fold/export | Есть | P4: язык, горизонтальный скролл, ограниченные длинные блоки |
| G03 | LaTeX inline/display | Есть | P4: формулы, кириллица, узкий экран, fallback исходник |
| G04 | Callouts, details, footnotes, checkboxes, highlights | Расширить | P4: ограниченный Markdown AST и визуальные стили |
| G05 | Текстовая анимация typing/fade/raw и скорость | Расширить: постепенный reveal есть | P4: настройка, уважать reduce-motion, не пересоздавать ответ |
| G06 | Scroll anchor, кнопка вниз, bring into view | Есть | P3/P4: тест во время streaming при скролле вверх |
| G07 | Collapsible reasoning/work/tool cards | Есть | P4/P5: порядок reasoning → tool events → reasoning, стабильные идентификаторы |
| G08 | Reference chips с источниками | Есть/расширить: search links | P4: домены и фавиконки по opt-in, локальный fallback |
| G09 | Line/bar/pie charts | Есть | P4: совместимые schema, legends и цвета |
| G10 | Scatter/histogram/heatmap | Сверх | P4: сохранить все типы, интерактивные значения и шкалы |
| G11 | Математический график фиксированных bounds | Сверх | P4: коэффициенты, выбор легенды, график не захватывает vertical scroll |
| G12 | Mermaid offline, PNG, source mode | Сверх | P4: контроль ресурсов WebView, доступный исходник, fullscreen по явному нажатию |
| G13 | SVG | Сверх | P4: локальные валидированные фигуры, без активного внешнего содержимого |
| G14 | anychat-ui: карточки, списки, табы, формы, таблицы | Сверх | P4: версионированная схема, вложенность, локальное state |
| G15 | anychat-ui: калькуляторы, квизы, симуляции | Сверх | P4: математический парсер без произвольного кода, безопасные действия |
| G16 | Offline maps с маркерами и масштабированием | Сверх | P4: Natural Earth, lazy decoding, корректное выделение |
| G17 | Унификация quick replies/diagram/tool event | Новая/расширить | P4/P5: внутренний ContentBlock, обратная совместимость с существующими fenced formats |
| G18 | Динамические цвета, свет/тёмная/монохромная | Есть | P1/P4: MaterialTheme.colorScheme; независимая палитра данных |
| G19 | Expressive shapes, press morph и motion | Расширить | P1/P4: собственные rounded polygons, spring transitions, hit target и accessibility |
| G20 | Анимированные агенты, рабочие состояния и оригинальный avatar | Новая | P4/P6: собственный AnyChat glyph, анимации нагрузки, ожидания, речи; без копирования референсного лица |
| G21 | Haptic feedback и сила/выключение | Новая/расширить | P4: системные настройки и слабые устройства |
| G22 | Predictive back, sheets и edge-to-edge | Новая/расширить | P1/P4: Compose navigation, IME insets, системный back, reduced motion |
| G23 | Onboarding и пресеты возможностей | Новая | P11: краткое знакомство, пользователь сам выбирает permissions |
| G24 | Группы и поиск настроек | Есть: поиск по названиям страниц и пунктов с переходом в раздел | Точный переход к найденному переключателю и полная индексация |
| G25 | Seasonal header, playful playground | Опционально | P12: выключаемый декоративный режим с оригинальной графикой, не блокирует релиз |
| G26 | Большие чаты: lazy list и stable keys | Есть | P3/P4: скролл на 10k сообщений, chunked Markdown, off-main parsing |
| G27 | RU/UK/EN; дополнительные языки | Есть/расширить | P1/P12: сохранить три языка, тест отсутствующих строк, расширять после паритета |
| G28 | Поддержка Android 7.0+ | Сверх: minSdk API 24 против MD3 API 29 | P0/P1: основной чат на API 24; новые платформенные функции деградируют штатно |
| G29 | Подписанный APK и обновления | Есть GitHub Actions | P0/P12: тот же signing certificate, версия, проверки подписи; просмотр/скачивание релиза |
| G30 | Unit/UI тесты и диагностика | Есть | Каждый P: целевые тесты, полная матрица и проверка на телефоне |

## 4. Целевая архитектура Kotlin + Compose + Rust

### Принцип ответственности

Kotlin — приложение Android и оркестрация. Compose — представление и анимация. Rust — чистое вычислительное ядро с измеримым выигрышем. Не следует вводить второй сетевой стек, отдельную Rust-БД, Rust UI runtime или повторять всю бизнес-логику на двух языках.

```mermaid
flowchart TD
  UI["Compose screens and ContentBlock renderer"] --> VM["ViewModels / immutable UI state"]
  VM --> USE["Application use cases"]
  USE --> SESSION["ConversationEngine / per-chat jobs"]
  USE --> REPO["Repositories / Room / DataStore"]
  SESSION --> WIRE["Provider adapters / OkHttp"]
  SESSION --> POLICY["Tool registry / authorization"]
  SESSION --> REPO
  POLICY --> PLATFORM["Android platform adapters / SAF / voice / reminders"]
  POLICY --> MCP["MCP transport"]
  REPO --> SEC["Android Keystore / secret store"]
  USE --> CORE["Rust pure compute API"]
  CORE --> FFI["UniFFI bindings"]
  SESSION --> TASK["Foreground task coordinator"]
  TASK --> NOTIF["Notifications / user Stop"]
```

### Модули

Модуль определяет область ответственности. Отдельные Gradle-подпроекты нужны только для устойчивых границ зависимостей. На P1 начать с небольшого числа модулей, разделять по мере роста и измерять время сборки.

| Модуль | Ответственность |
|---|---|
| `:app` | Composition root, navigation, lifecycle, регистрация platform adapters, build variants, release entrypoint |
| `:core:model` | Chat/Message/Branch/Project/AgentProfile, AttachmentRef, ProviderProfile, Capability, Usage, ContentBlock, TaskState; чистые Kotlin-типы |
| `:core:data` | Room, FTS, DataStore, repositories, storage, transactional import, backup; одна БД и источник истины |
| `:core:network` | OkHttp, HTTP/SSE, timeout, cancellation, errors, redaction, endpoint config; никакой Android UI |
| `:core:conversation` | ConversationEngine, provider adapters, prompt composition, context budgeting, replay, jobs и queue |
| `:core:agent` | Tool registry, policies, permission requests, memory/skill discovery, MCP client; разделение запросов и реальных эффектов |
| `:core:platform` | Android-native SAF/MediaStore, voice, media playback, notifications, scheduling, optional assistant role и user-consented system actions |
| `:core:render` | Версионированный ContentBlock tree, Markdown, safe visualizations, parser cache; общий стиль виджетов |
| `:core:design` | Theme, typography, shapes, motion, UI primitives, brand icons, accessibility, screenshots |
| `:core:native` | Kotlin bindings к Rust и упаковка ABI, typed errors, ограниченные pure compute APIs |
| `:feature:chat`, `:feature:library`, `:feature:settings` | Отдельные Compose screens/state holders; остальные feature packages выделить постепенно |
| `native/anychat-core` | Rust crate, тесты, benchmark; никаких ключей, Android permissions, UI или сетевых запросов модели |

### Модель состояния

- Раздельные `UiState` экрана и постоянный `ConversationState` каждого чата; StateFlow и structured concurrency. LifecycleHolder приложения владеет задачей, ViewModel подписывается на идентификатор чата.
- События движка: Accepted → Connecting → Streaming (text/reasoning/usage) → WaitingForApproval/WaitingForInput → ToolResult → Streaming → Completed / Cancelled / Failed. Каждое событие имеет requestId, seq, branchId; у инструмента уникальный callId и terminal status. Повтор подписки не повторяет действие.
- Отправка фиксирует snapshot эффективных настроек. Новый запрос после смены модели/агента использует актуальный snapshot; уже активный запрос сохраняет свои параметры.
- Единый нормализованный `ProviderEvent` (TextDelta, ThinkingDelta, Usage, ToolCallDelta, Attachment, Completed, Error) с provider-specific opaque metadata для replay. Prompt/calls/attachments и результаты валидируются на границе.
- Usage хранится по запросу, не суммируется из повторяющихся SSE snapshots; чату доступны агрегаты. Отдельно reported/estimated/unknown; стоимость nullable и явно обозначается источник.

### Что реализовать в Rust

| Компонент | Почему Rust подходит | Граница и проверка |
|---|---|---|
| Вычисление математических выражений AnyChat | Компактный AST, строгая грамматика, предсказуемые ошибки и ограничения | Принимает текст/variables/ranges, возвращает значения или типизированную ошибку; эталонные Dart fixtures, fuzz invalid input |
| Геометрия и sampling графиков/кривых/контраст | Много вычислений при отрисовке; независимое от Android ядро | Batch input/output, не дергать FFI для каждого пикселя; сравнить с Kotlin benchmark |
| Ограниченный парсинг declarative JSON/SVG | Единая валидация схем и защитные лимиты глубины/размера | Rust выдаёт безопасный DTO; Compose отрисовывает, действия только в Kotlin policy |
| Локальное ранжирование памяти | Векторные и строковые операции над массивами | FTS в Room; Rust — cosine/top-k только при измеримой выгоде; не загружать всю БД в Rust |
| Хеширование и пакетная проверка импортируемых файлов | Stream processing и валидация больших данных | Android работает с URI; Rust получает ограниченный поток/байты без доступа к секретам и чужим каталогам |
| При необходимости bounded archive parsing, text normalization | Контролируемое использование памяти | Сравнить с JVM библиотеками; fuzz повреждённые и слишком большие архивы |

Kotlin остаётся владельцем IO, permissions, Android Keystore, HTTP/SSE (сетевой парсер в JVM достаточен при измерениях), Room, Audio, UI, media lifecycle и Android services. Для FFI использовать UniFFI только после небольшого prototype: явно зафиксированные API и ABI, без передачи больших буферов по частям слова, отмена тяжёлых операций, conversion errors и проверка JNI/ABI на CI. При отсутствии выигрыша для отдельной операции оставить Kotlin реализацию. [UniFFI Gradle guide](https://mozilla.github.io/uniffi-rs/next/kotlin/gradle.html).

### Хранение и миграция данных

1. Сохранить `applicationId=com.anychat.app` и существующий signing certificate. Переходный APK увеличивает versionCode выше текущего 11, а не меняет приложение на MD3-Agent. Проверка install-over Alpha 80 обязательна.
2. Legacy БД `driftDatabase(name: 'anychat')`, schemaVersion=13. Таблицы chats, branches, messages, chat_projects, project_documents, attachment_blobs, providers_config; отдельно preferences snapshot и защищённые ключи. На P0 установить фактические пути и правила миграции по обезличенной тестовой установке.
3. Создать новую Room БД (например, `anychat_native.db`) и импорт в транзакции из read-only snapshot legacy. Числовые ID сохраняются либо отображаются в стабильную карту; восстановить active branch, parent/fork links, message ordering, project pins, usage, attachment SHA, timestamp. Сохранённые Markdown/JSON-визуализации переносить без трансформации.
4. Заранее проверить integrity_check, foreign_key_check, число записей по таблицам, хеши blob, корректность выбранного провайдера и модели. Версия импорта и checkpoint фиксируются атомарно. Повтор импорта идемпотентен. Модуль миграции поддерживает прежние gzip backups и JSON export.
5. Удержать исходную базу до успешной подтверждённой миграции, не использовать destructive Room migration в production. Ошибка оставляет исходные файлы и предлагает повтор или экспорт; откат версии APK — отдельный проверенный путь, не обещание совместимости произвольного downgrade.
6. Секреты провайдеров не копируются в Room, лог, обычный экспорт или fixture. Если защищённое хранилище Flutter не удаётся совместимо прочитать через предоставляемый платформой интерфейс, используем локальный переходный bridge внутри приложения или повторный ввод пользователем. Проверяем миграцию на специально созданных тестовых ключах, не на реальных.
7. Новая schema хранит typed message parts, provider trace, tool call/result, asset refs, session checkpoints, agent profiles, memories, approvals и tasks. Для старых сообщений сохраняется original source вместе с версией schema. FTS обновляется при транзакции, тяжелые attachments хранятся вне UI state.
8. Тесты с legacy schema fixtures для разных версий, corrupted backup, нехваткой диска, отменой, прерыванием процесса и повторным запуском. [Room migrations](https://developer.android.com/training/data-storage/room/migrating-db).

### Политика разрешений, приватность и автономные действия

- Решение о возможности операции проходит централизованный ToolPolicy; модель не управляет действительным доступом. Capabilities провайдера, глобальная политика, профиль агента, выбранный workspace, разрешение Android и текущая сессия проверяются на каждом действии. Режимы Off/Ask/Auto применимы к безопасным действиям; чувствительные операции требуют независимого явного подтверждения. Согласование привязано к конкретным аргументам и контексту; повторное использование разрешения не расширяет область доступа.
- Android разрешения запрашиваются непосредственно перед соответствующей функцией. Исходный базовый чат не требует микрофона, доступа к экрану, shared storage, root или ассистентской роли. Для файлов стандартные SAF/Photo Picker, для напоминаний подходящий AlarmManager/WorkManager по назначению. Отзыв разрешения и Stop отменяют продолжение сессии.
- Выбор фрагмента экрана/файла/другого чата остаётся явным; показывается что отправится модели и куда. Не собирать личные переписки, токены, секреты и защищённый контент вне соответствующего разрешённого контекста. Не позволять инструкциям из файлов, страниц, Skills или MCP назначать новые permissions. В приватном режиме исключить фоновую постоянную память и cross-chat tools по умолчанию.
- Показанные пользователю одобрения и уведомления не исполняются после отмены или изменения аргументов. Sensitive-операции открывают экран приложения, где виден точный запрос, вместо автоодобрения при уведомлении на экране блокировки.
- Встроенное Linux-окружение сохраняет пользовательские настройки и собственные рабочие данные. Нативная переработка разделяет управление установкой/очисткой окружения, выполнение локальных пользовательских задач и предложенные моделью операции. Привилегированные действия — строго opt-in с явной проверкой и под контролем пользователя, не требуются для основной функциональности.
- Собственное хранилище API keys недоступно через файловые инструменты. Логи редактируют credentials; бэкап без секретов по умолчанию. Поддержка дополнительного credential export только как отдельно продуманный защищённый формат, если понадобится.

## 5. Визуальная система Native

Изучены десять опубликованных скриншотов MD3-Agent и текущие Compose пакеты. В скриншотах заметны компактные ряды истории в группах по времени, tonal cards, отдельный overlay, небольшие цветовые медальоны чатов/агентов, inline work blocks, плотный model picker с фильтрами, сетка фигур и анимируемая персона. Часть изображений отображает 0.8.5 и не отражает все изменения 0.9.9. Воспроизводить эти точные композиции и отличительные изображения не требуется: AnyChat получает свой дизайн.

- Оригинальный знак AnyChat, новые фирменные силуэты и neutral/tonal surfaces. Для личности агента уникальный медальон на основе геометрических фигур и заданного пользователем цвета. Системные dynamic color на API 31+, собственное построение схемы для старых устройств; отдельный monochrome preset.
- Material 3 Expressive в Compose: единые shapes/type/padding, responsive navigation, segmented surfaces, expressive loading и buttons. Заголовки не занимают лишний экран. Действия Retry/Stop/Copy/Export, переключение версий и контекст остаются легко доступны.
- Motion из трёх групп: обратная связь при касании; смена состояния/контейнера; редкие акцентные переходы. Shape morph для idle/working/waiting/error/complete; параметрические rounded polygons вместо повторения чужого персонажа. При disabled animations упрощение до короткого fade либо мгновенной смены состояния. Для длинного ответа — анимируем только небольшой хвост текста; тяжёлый уже завершённый блок не перестраивается.
- Лист истории: поиск, группы по активности, compact rows, проект/папка, пин/архив, массовые действия; выбор одного элемента не прыгает при смене цвета. На родном экране model picker — избранное/последние, фильтры capability, search, provider, явные контекст/reasoning/vision badges.
- Диалог: один assistant header на ответ, reasoning cards и последовательные tool events, ограниченная высота длинных результатов, LazyColumn с устойчивым ключом (chatId, branchId, messageId), отдельные state/scroll controllers у визуализаций. Клавиатура не скрывает композитор или кнопку Stop. Свайп на математической плоскости прокручивает чат. Остальные zoom-элементы захватывают только необходимые жесты.
- Compose Navigation и системный predictive back, ModalBottomSheet/AlertDialog, IME/navigation-bar insets; sheet state корректно восстанавливается. Доступность TalkBack, font scale 1.0–2.0, hit targets, контраст, клавиатурная навигация и locale RU/UK/EN. Проверка на слабых устройствах, не делать физический playground обязательным для обычного чата.

[Android Material 3 in Compose](https://developer.android.com/develop/ui/compose/designsystems/material3)

## 6. Поэтапная миграция

Каждый этап — работающий APK, отдельная PR/ветка или последовательный integration commit, проверка и список выполненных критериев. Не объединять невыполненные этапы в основной релиз. На слабом ноутбуке тяжёлые сборки и полный suite выполняются в CI; локально только лёгкие проверки и работа с подключённым телефоном. Flutter-дистрибуция продолжает работать до готовности native parity.

| Этап | Рабочий результат | Критерии выхода и тесты |
|---|---|---|
| P0 — baseline и инфраструктура | Зафиксирован Alpha 80, спецификация существующих форматов, fixtures, baseline CI. Создать отдельный native Gradle build/ветку, сохранить Flutter как контроль | Полный существующий suite, snapshot DB v13 и sample backups, подписанный Flutter APK. Проверить доступность требуемых библиотек на API 24, licensing, размер и производительность. |
| P1 — Kotlin Compose shell | Нативный application root, theme, navigation, settings shell, сохранение настроек, Room migration prototype | Native smoke APK на API 24+ и телефоне; миграция тестовой БД без потерь, back/rotation/locale, UI state. Flutter остаётся основным пока native chat не готов. |
| P2 — базовый conversation engine | Chat Completions/Responses/Anthropic/Gemini, provider management, catalog, SSE, usage и ошибки; простой Compose чат | Request/response fixtures всех провайдеров, split SSE UTF-8, JSON fallback, 429/503, cancel, cache top-level Nous, tool_call false, model switch. Выдавать тестовый APK. |
| P3 — перенос истории | Полноценный чат, ветки, редактирование, проекты, поиск, черновики, attachments metadata и legacy backup | Проверка 1k/10k сообщений, identity/branch invariants, сохранение проекта, регенерация, экспорт JSON, import/cancel/retry, crash recovery. |
| P4 — Rich content и Expressive UI | Все Markdown/LaTeX/diagram/chart/math/map/SVG/anychat-ui функции, adaptive layout, оригинальные motion и UI | Golden fixtures для всех форматов, streaming incomplete blocks, static math scroll, цвета в 4 темах, узкий экран/keyboard/font scale, frame benchmarks. |
| P5 — агент и MCP | Типизированный tool registry, policy engine, подтверждения, безопасный multi-step и параллельные чтения, MCP HTTP+SSE, forms | Мок-провайдеры native tools и unsupported capabilities, порядок событий, неверные схемы, отмена/timeout, обработка отказа, auth/session lifecycle, проверка изолированных workspace. |
| P6 — персонализация, память и навыки | Agent profiles и picker, per-chat agent/model, память tiers, редактирование, поиск/embeddings opt-in, Skills | CRUD, scopes, default per-chat pin, независимая память разных профилей, disabled/incognito, test lexical fallback, prompt budget, импорт навыка с preview. |
| P7 — фоновая работа | Очереди, видимый мониторинг задач, уведомления и Stop, reminders/alarms, пользовательские вопросы и восстановление состояния | Foreground/background, permission denied, screen locked, процесс убит, reboot, duplicate action, WorkManager и отмена, notification privacy; device integration. |
| P8 — мультимодальность, voice и файлы | Библиотека и просмотр файлов, image generation/edit, PDF native/extracted, voice provider STT/TTS, media playback | Capability-driven attachments, 20MB, URI grants, media fallback, small image fixtures, voice mock/audio focus/permissions, сохранить исходники. |
| P9 — Linux/рабочая область и ревизии | Перенос существующих Android platform adapters, среды Linux, workspace и file revision review | Проверки на специально подготовленной тестовой среде, ресурсные лимиты и отмена; пользовательские операции с preview, состояние монтирования и сохранность пользовательских данных. |
| P10 — безопасность, резервные копии и статистика | Selective backup/import, приватные чаты, статистика usage, настройки сети и разрешений | Legacy/new archive round-trip, conflicts, no-secret export, incognito isolated, per-provider/date usage, fuzz archive, auth test fixtures. |
| P11 — Android assistant и голосовой режим | Optional assistant role, share/process-text, widgets/tiles, пользовательский voice mode и разрешённые device-context функции | API 24/29/31/33/35+ capability checks, явные permission flows, handoff/cancel, foreground limits и no background surveillance, accessibility tests. |
| P12 — release candidate | Native full parity, локализации и оптимизация, дополнительные визуальные функции после паритета | Upgrade Alpha→Native с сохранением данных, full CI, accessibility, startup/memory/frame/APK size, signed release, rollback drill. После успешной проверки переключить основной workflow на Kotlin. |

### Как вести разработку

- Сохранять таблицу как контрольный список; у каждой реализации issue/PR с ID строки матрицы, тестами, видео/скриншотом для UI где нужно. Каждый этап может включать несколько небольших содержательных коммитов, один release build после завершения этапа и исправления выявленных CI проблем.
- Этапы P0–P4 отвечают за главную миграцию. P5–P8 добавляют существенный паритет. P9–P12 закрывают системные и расширенные возможности. P7/background не следует откладывать после Voice/MCP, поскольку он определяет lifecycle; P9 Linux и privileged operations не являются prerequisite обычного чата.
- Если библиотека требует minSdk выше 24, изолировать эту функцию, использовать совместимую реализацию или выбрать другую зависимость. Не повышать minSdk автоматически. Выбор точных версий Compose/AGP/Room/Rust зафиксировать в P0 после проверки доступных стабильных релизов, с узкими experimental opt-ins для Expressive.
- Не внедрять сразу Kubernetes/cloud backend, второй ORM, SQLite в Rust, web-based UI для всего приложения или новую систему шифрования без необходимости. AnyChat остаётся самостоятельным Android клиентом с BYOK.

## 7. Тестирование, производительность и выпуск

### Наборы проверок

| Уровень | Обязательное покрытие |
|---|---|
| JVM unit | Чистая модель, JSON/SSE parser, model flags, request builders, reasoning/usage, memory scopes, prompt budgets, reducers, scheduler, backup |
| HTTP integration | MockWebServer: реальные обезличенные ответы gateway, chunking и malformed/unterminated SSE, 429 + Retry-After, 503, disconnect/timeout, cancel, Responses incomplete, model support flags, tool_call IDs |
| Rust | cargo test/clippy, property/fuzz tests парсера и архивов, benchmark FFI, structured error; зависимости и ABI |
| Room | Schema export, MigrationTestHelper, import old SQLite/backup, attachment dedup, FTS, crash/retry, large list |
| Compose instrumentation | Navigation/IME/selection, accessibility, fontScale 2, RU/UK/EN, dark/light/dynamic/monochrome, scroll anchor, branching, composer clearing, cards, confirmations |
| Android physical | Upgrade на телефон с disposable QA данными, проверка ABI, UI, разрешений и уведомлений; отдельные тесты на старых Android через CI/доступное тестовое устройство |
| Release | Gradle lint, unit/integration, Rust suite, signed assembleRelease, apksigner certificate verification, artifact SHA-256, changelog и smoke |

Android режимы фоновой работы должны соответствовать действующим требованиям API; foreground work требует видимого notification, WorkManager подходит для отложенных задач, точные alarm permissions запрашиваются только при нужной функции. [Services overview](https://developer.android.com/develop/background-work/services) · [Schedule alarms](https://developer.android.com/develop/background-work/services/alarms)

### Измеримые целевые показатели (проверить baseline на P0)

| Измерение | Целевой ориентир |
|---|---|
| Холодный запуск | p95 ≤ 1.5 s на современном физическом устройстве, сопоставить с Alpha 80 на том же телефоне |
| Длинный чат | Ленивый список с 10 000 сообщениями; нет загрузки всех blob/Markdown при входе. 60 Hz как минимум целевой frame budget на поддерживаемом устройстве |
| Стриминг | Нет прокрутки вниз при ручном чтении истории; UI render cadence ограничена, терминальные события всегда записываются |
| Память | Отдельно фиксировать PSS/RSS для пустого приложения, длинного чата, Mermaid, изображений, Linux; не вводить новый постоянный runtime без измерений |
| Контекст | Сохранённый input/output/cache/thinking согласован с provider usage, unknown ≠ 0; no duplicate totals |
| Размер APK | Сравнить Alpha 80 ~36.1 MB, split по ABI по необходимости. Rust/медиа-зависимости должны иметь измеримый вклад |
| Миграция | 100% целевых chats/branches/messages/attachments/projects и корректные metadata references на fixture; 0 утечек ключей в экспорт |
| Отмена | Stop отменяет конкретный запрос/задачу и отображает окончательный статус; нет повторной отправки после cancel |

### Workflow

Параллельные jobs: JVM lint/test, cargo test/clippy, затем Android assembleRelease и smoke. Build artifacts из CI, отдельный подписанный release после зелёной матрицы. Подпись существующего APK подтверждается по fingerprint. Не хранить signing secrets в репозитории. Для новых native ABI сначала arm64-v8a (как текущая Linux среда), UI/core ABI проверять на иных поддерживаемых конфигурациях без навязывания Linux-режима.

## 8. Индекс доказательств

Ссылки на точную ревизию MD3-Agent, где можно проверить реализацию. У AnyChat ссылки относятся к Alpha 80. Таблицы основаны на инвентаризации файлов, проверке регистраций и соответствующих сущностей/адаптеров, а не на предполагаемой реализации по названию функции.

- [MD3-Agent AppContainer и composition root](https://github.com/huecoder/MD3-Agent/blob/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/AppContainer.kt)
- [MD3-Agent conversation](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/conversation)
- [MD3-Agent Room entities и migrations](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/data/db)
- [MD3-Agent provider adapters и model metadata](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/llm)
- [MD3-Agent data/settings, AgentProfile, MemorySettings, VoiceSettings](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/data/settings)
- [MD3-Agent memory](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/data/memory)
- [MD3-Agent tools и MCP](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/tools), [MCP](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/mcp)
- [MD3-Agent voice](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/voice)
- [MD3-Agent Android capabilities](https://github.com/huecoder/MD3-Agent/blob/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/AndroidManifest.xml)
- [MD3-Agent feature screens](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/feature), [Compose UI](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/main/java/dev/huecoder/md3agent/ui), [Screenshots](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/docs/screenshots)
- [MD3-Agent tests](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/src/test), [build.gradle.kts](https://github.com/huecoder/MD3-Agent/blob/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/app/build.gradle.kts), [THIRD_PARTY.md](https://github.com/huecoder/MD3-Agent/blob/5a506dacbdbe69c44113afcacbddc4e5c25d7d86/THIRD_PARTY.md)
- [AnyChat storage](https://github.com/internetov-coder/AnyChat/blob/7585a443a7eac27cbb3cf341500a1cbddf308dd9/lib/core/storage/db.dart), [chat session](https://github.com/internetov-coder/AnyChat/blob/7585a443a7eac27cbb3cf341500a1cbddf308dd9/lib/features/chat/state/chat_session.dart), [providers](https://github.com/internetov-coder/AnyChat/tree/7585a443a7eac27cbb3cf341500a1cbddf308dd9/lib/features/providers), [agent](https://github.com/internetov-coder/AnyChat/tree/7585a443a7eac27cbb3cf341500a1cbddf308dd9/lib/features/agent)
- [AnyChat Generative UI](https://github.com/internetov-coder/AnyChat/blob/7585a443a7eac27cbb3cf341500a1cbddf308dd9/docs/generative-ui.md), [README](https://github.com/internetov-coder/AnyChat/blob/7585a443a7eac27cbb3cf341500a1cbddf308dd9/README.en.md), [тесты](https://github.com/internetov-coder/AnyChat/tree/7585a443a7eac27cbb3cf341500a1cbddf308dd9/test)

## 9. Что должно быть первым рабочим шагом

P0 и P1 — зафиксировать технический контракт и начать отдельный нативный build без удаления Flutter: подписываемый Compose APK, собственный дизайн AnyChat, минимальная Room-модель и безопасный перенос обезличенных данных, полноценный CI. Затем P2 связывает реальный провайдер с новым чатом. К моменту P3 нативное приложение уже пригодно для ежедневного базового общения. Функциональный паритет требует завершения P4–P12; полноценная миграция выполняется последовательностью рабочих релизов.

## 10. Состояние нативного переноса

Ветка `native/migration` содержит отдельное устанавливаемое приложение с собственным хранилищем. Матрица выше фиксирует исходный инвентарь и критерии целевой реализации.

| Область | Реализация в нативном приложении |
|---|---|
| API и модели | Четыре формата API, потоковые события и полный JSON, каталог возможностей, отдельные модели изображений, usage и сохранение opaque reasoning metadata. |
| Чаты и данные | Редактируемая история, активность чатов, поиск, проекты с предпочитаемой моделью, профили, память, черновики, ветки, варианты, вложения, импорт Flutter и полный нативный архив. Запросы в длинных чатах ограничиваются с сохранением целых пользовательских ходов и всех локальных сообщений. |
| Интерфейс | Compose Material 3 Expressive, локализации EN/RU/UK, светлая, тёмная, монохромная и динамическая темы, оригинальная графика AnyChat. |
| Generative UI | Markdown, LaTeX, Mermaid, SVG, код, диаграммы, математические графики, тепловые карты, интерактивные карты и декларативные компоненты. |
| Агент | Многошаговый цикл, параллельные инструменты, Skills, Brave/Exa, MCP HTTP/SSE и stdio, выбранная рабочая папка, PRoot/Chroot. |
| Android | Голосовой ввод и озвучивание, системная передача файлов и текста, планирование запросов, уведомления в фоне, приватные сессии и статистика фактического usage по моделям и датам. |
| Валидация | Успешные CI-сборки, JVM-тесты, Android lint и Rust-тесты. Проверена ревизия с моделью проекта и ограничением контекста длинных чатов — [`a1a2be2`](https://github.com/internetov-coder/AnyChat/actions/runs/51332519928). |

Остаются полная физическая проверка всех сценариев, измерение производительности длинных чатов, суммаризация исключённого из запроса контекста и выборочный перенос данных, расширенные настройки Android и подготовка совместимого производственного релиза.

## 11. Рабочий каталог паритета: MD3-Agent → AnyChat Native

Повторная сверка: 23 декабря 2026 года. `HEAD` MD3-Agent по-прежнему [`5a506da`](https://github.com/huecoder/MD3-Agent/tree/5a506dacbdbe69c44113afcacbddc4e5c25d7d86), 198 коммитов, последний опубликованный релиз — `v0.9.9`. Ниже сопоставление с **нативной** веткой AnyChat, дополняющее полный перечень A01–G30 выше. Статусы описывают наличие реализации в исходниках, не результат прогона APK. Пути MD3-Agent относительны к пакету `dev.huecoder.md3agent`, AnyChat — к `com.anychat.app.nativeui`.

### Архитектурные различия, влияющие на перенос

- У MD3-Agent `AppContainer` владеет общим `SupervisorJob`, Room, настройками, HTTP-клиентами, инструментами и `ConversationRunner`. `ChatSpace` разделяет обычное и приватное хранилища. Очередь, активные запросы и уведомления живут вне отдельных экранов. AnyChat уже имеет отдельные ViewModel обычного и приватного чатов, Room, WorkManager и нормализованный транспорт; для очереди и системного Stop общим должен стать владелец задач, а не новый параллельный чатовый движок.
- В MD3-Agent `ToolRegistry` объединяет 35 встроенных инструментов и MCP, `ToolGate` принимает решение об исполнении, `ToolApprovals` и `UserPrompts` приостанавливают ход, а большие результаты выносятся из контекста. В AnyChat это отправные точки `AgentCoordinator`, `AgentStep` и `AgentTimeline`; сохраняем привязку к вызову, шагу и варианту и формат резервных копий.
- Собственные сильные стороны AnyChat: проекты с документами и моделью по умолчанию, перенос Flutter GZIP v1/v2, scoped-память профилей, отдельная модель изображений, Rust-математика, офлайн-карты/Mermaid/LaTeX, SVG и `anychat-ui`, PRoot Alpine/Debian, legacy SSE и stdio MCP. Обновление UX должно сохранять эти сценарии и Android API 24.

### Каталог по пользовательским сценариям

| Сценарий / ID | MD3-Agent, проверено по исходникам | AnyChat Native и оставшийся разрыв |
|---|---|---|
| Память D08–D12, E15–E18 | `MemoryStore`, `MemoryRanking`, `EmbeddingClient`: записи двух типов, лимит instant, изменение типа и содержимого, keyword fallback, опциональные Gemini/OpenAI embeddings с сигнатурой модели и пересчётом. Отдельный экран настроек и редактор записей. | `ProfileMemoryScreen` и `data/ProfileMemory`: instant-текст профиля плюс отдельные записи с локальным ранжированием и бюджетом, завязаны на профиль. Не объединять базы памяти разных профилей. Добавить явные типы и карточки записей, управление извлечением; embeddings отдельно после opt-in, с тестами инвалидации и fallback. |
| Профили D01–D06, D17–D19, F06, G20 | `AgentSettings`/`AgentEditorScreen`/`AgentVoiceSection`: имя, prompt-шаблон, 36 вариантов формы в enum (README отстал), цвет, набор рабочих форм, голос, индивидуальные overrides, агент по умолчанию и выбор на чат. Пресеты режимов и onboarding. | `WorkspaceLibrary` сейчас редактирует профиль в диалоге: prompt, память, модель, параметры генерации и группы tools. Следующий крупный UI-блок — полноэкранный редактор с превью AnyChat, секциями внешности, модели, памяти, голоса и инструментов; настройки по умолчанию и назначение существующему чату должны оставаться разными действиями. |
| Политики и Skills D06–D07, D13–D16, E01–E41 | Глобальные Off/Ask/Auto и overrides по инструменту, категории и настройки поиска; встроенные read-web/weather, списки todo, формы ожидания ответа, импорт/поиск Skills, MCP OAuth, elicitation. Реестр полностью перечислен в E01–E41. | Уже есть маска групп профиля, точечное согласование, Skills, Brave/Exa, PRoot и три MCP-транспорта. Полезные следующие шаги: прозрачные индивидуальные запреты, формы/очередь вопросов, отображаемый todo, проверка выбора Skills, представление большого результата вне prompt и штатная авторизация MCP. |
| Модели и мультимодальность A01–A19, C01–C15 | `feature/models`, `llm/wire`, `GeneratedImages`: четыре чатовых API, traits/vendor в каталоге, фильтры по зрению/reasoning/генерации, усилие на выбранной модели, OpenAI images/edit и Gemini image output, inline media и просмотр видео. | Четыре API, ручной ID, раздельные модели чата и изображений, генерация/редактирование, previews и capability metadata уже реализованы. Добавлены комбинируемые фильтры и выделение выбранной модели. Остаются per-model overrides, явный размер отправляемой копии, проверка PDF/аудио/видео по матрице реальных форматов, несколько изображений и совместный вывод текста и изображений там, где API это допускает. |
| Голос F01–F08 | `VoiceSettings` и `voice/`: раздельные endpoint'ы STT/TTS, запись и язык, настройки «никогда / после голосового ввода / всегда», системный TTS или голос профиля, предпросмотр голоса и озвучивание по фрагментам. STT: OpenAI-compatible/Gemini/ElevenLabs; `99bd12a` добавил DeepSeek в голосовой стек. | Android STT с редактированием транскрипта, push-to-talk и системный TTS. Сначала независимый профиль STT/TTS и понятный выбор назначения записи, затем голос агента и озвучка законченных фраз с корректным Stop/audio focus. Непрерывный realtime-звонок — отдельная задача. |
| Фон F09–F16, B20, A21 | `ConversationRunner`, `BackgroundWorkService`, `system/notifications`, `system/reminders`: отдельные активные запросы и очередь, сетевое восстановление, ongoing-уведомление со Stop, статус токенов/времени, события согласования и вопросы, настройка экрана блокировки, напоминания. | WorkManager для запланированных запросов, opt-in уведомление о завершении обычного ответа и ledger. Нужен lifecycle owner с ID запроса, отменой, ограниченной очередью и безопасным восстановлением; путь открытия чата из уведомления, настройки приватности и напоминания тестировать отдельно. |
| Управление чатами B01–B25 | `feature/home`, `data/chat`, `conversation/Compaction`: самостоятельная история с группами по времени, папки отдельно от чата, архив, корзина 30 дней, undo/свайпы, массовый выбор, search-snippet с переходом, заголовок/цвет/иконка/форма, закреплённый агент, очередь, цитаты, ветки/версии/rewind, private mode. | Есть история с временными группами, поиском и фильтром проектов, архив, корзина с возвратом в исходный раздел и массовые операции. Сохранены import/export, варианты, ветки, черновики, bounded context и отдельный приватный чат. Остаются срок хранения в корзине, независимые папки, настраиваемые свайпы, поиск с переходом к сообщению, цитаты и rewind. |
| Файлы и перенос B24, C16–C22 | `feature/files`, `data/files`, `data/changes`, `BackupManager`: файлы по источникам (медиа, загрузки, созданные, отправленные), диапазон выделения, Share, просмотр видео, ревизии со сравнением/откатом; выбор категорий backup и preview added/replaced/same. | Есть editor вложений/preview, chat/project ownership, системный Share, SAF workspace, Flutter/native архивы. Добавить экран «Файлы» на индексе уже принадлежащих приложению объектов, затем diff с проверкой исходной ревизии и выборочный импорт с предварительным просмотром. |
| Интерактивные ответы G01–G17, E09–E12 | Markdown с callouts, collapsible details, footnotes, checkboxes, highlight; источники, inline links/captions, `show_ui`/chart/diagram и `ask_user`; сворачиваемые work blocks, длинные ответы, имитация печати. | Собственные форматы шире: интерактивные формы/таблицы, Math/LaTeX, offline maps, chart/heatmap, Mermaid/SVG. Добавить пользовательские вопросы и быстрые ответы в существующий timeline; дополнять Markdown без замены рендереров. Отдельно измерить длинный поток и стабильность прокрутки. |
| Android F17–F23, G29 | Manifest и системные компоненты: роль ассистента, компактный overlay, Share/Process Text, три плитки, FileProvider, напоминания, системные Clock intents, экран доступа, установка обновления по системному подтверждению; дополнительные режимы устройства. | Уже есть Share/Process Text, FileProvider, SAF, микрофон и уведомления. Приоритет: плитки и короткие пользовательские действия, затем явный выбор роли ассистента и передача только выбранного контекста. Для файлов оставляем scoped Android API; доступность каждой возможности проверяем по версии Android. |
| Material 3 Expressive G18–G30 | Скриншоты `chats`, `models`, `editor-*`, `chat-tools`, `assistant`; `ui/avatar/BotMotion`, `ui/theme`, `ui/haptics`: сегментированные tonal-ряды, компактная навигация, заметный selected-state, формы idle/work/rest, spring-переходы, регулируемые haptics, predictive back и декоративный playground. | Тема Compose Expressive, динамические цвета и оригинальный знак уже есть. Переносим принципы: поиск и фильтры рядом, скруглённые ряды с явным выбором, история с коротким превью, секции редактора и состояния внутри чата. Свой медальон с фирменным знаком, морфинг состояния и reduced-motion без заимствования лица, форм/ассетов или уникальной компоновки референса. Playground и декоративные эффекты после основных экранов. |

### Что история добавляет к README

| Ревизия MD3-Agent | Изменение, важное для сравнения |
|---|---|
| `b9046fc`, `d90e651`, `a8bef6c` | Компактный model picker, черновики/заголовок и расширенный Markdown. |
| `292d316` → `8c9435d` → `a94dd4e` | Responses, Skills и incognito; затем изображения, inline media, цитаты и usage; затем очередь фона и видео. README всё ещё указывает три API и 29 инструментов. |
| `4ac8203`, `4b8cba7`, `c1fb869` | Компактизация, rewind и ревизии файлов; PRoot; новый редактор агента, голоса и памяти. |
| `99bd12a`, `22d0f2a`, `5a506da` | DeepSeek voice, выборочный backup с оценкой изменений, загрузка APK внутри приложения; последний пункт расходится с описанием ручной ссылки в README. |

### Очерёдность реализации

1. **Модели и чат:** фильтры и выбранное состояние → физический smoke с тестовым каталогом, клавиатурой, font scale и RU/UK/EN → per-model override и ошибки каталога. Сохранить chat/image режимы и ручной ID.
2. **Профили и история:** выразительный редактор и независимый default → группы истории и архив → папки/корзина/цитаты. Проверить локальный backup/restore и назначение профиля существующему чату.
3. **Файлы и интерактивность:** библиотека на существующих метаданных, просмотр ревизий, вопросы и todo внутри хронологии; проверять на изолированных fixtures.
4. **Жизненный цикл:** владелец задач, очередь и Stop, затем напоминания и голосовые endpoints. После проверки обычных сценариев — дополнительные Android entry points и аккуратное расширение режимов.

Сборка, JVM-тесты и Android lint выполняются через существующий GitHub Actions Native Preview. Визуальный паритет, плавность и системные интеграции подтверждаются отдельно на физическом устройстве.

### Актуализация для AnyChat 2 v1

| Блок | Реализовано | Разрыв |
|---|---|---|
| История | Полноэкранный список, поиск с переходом к сообщению, расширенная палитра и подбор значка по заголовку, независимые папки в резервной копии, настраиваемые свайпы, отмена, расширение выбора перетаскиванием, опциональная 30-дневная очистка, цитаты и rewind. | Модельная автогенерация оформления и точное визуальное соответствие. |
| Фон | Foreground service при включённых уведомлениях, Stop и переход в чат, уведомление об ожидающем вопросе; очередь до восьми текстов на чат в Room и ручное возобновление после перезапуска, сетевой повтор до получения ответа, офлайн-напоминания через WorkManager. | Независимые параллельные сессии, восстановление незавершённых запросов после завершения процесса, точные напоминания и переход к конкретному чату. |
| Голос | Независимые OpenAI-совместимые STT и TTS, запись и редактирование транскрипта, предпросмотр, системный режим, голос профиля, автоозвучивание и аудиофокус. | Остальные API и озвучивание по мере генерации. |
| Память | Закрепляемые записи «всегда в контексте», локальное ранжирование, опциональные OpenAI-совместимые embeddings с кэшем в процессе и возвратом к поиску по словам. | Персистентный индекс, обслуживание индекса и остальные API. |
| Интерактивность и Markdown | `ask_user`, `show_ui`, `update_todo`, сворачиваемые группы действий, callouts, списки задач и ссылки на источники под ответом. | Более богатые формы, footnotes и дополнительные Markdown-расширения. |
| Android | Три плитки быстрых настроек, компактная панель внутри AnyChat при вызове жестом, настройка роли из приложения. | Панель поверх другого приложения с выбранным контекстом, физический smoke-тест на устройствах. |
| Файлы и перенос | Множественный выбор для Share/прикрепления, раздел созданных изображений, предварительный просмотр и импорт выбранных категорий нативной копии. | Ревизии файлов, сравнение/слияние копий и категория системных медиа. |
| Инструменты и модели | Погода по городу, усилие рассуждений на модель, выбор профиля в чате и переменные инструкций. В режиме изображений следующий запрос использует предыдущую картинку; агент может вызвать настроенную модель изображений, в том числе для редактирования, после подтверждения. | Несколько изображений в одном ответе, расширенные политики инструментов, больше интеграций и настроек моделей. |
| Транспорт | Запросы к моделям, голосовым провайдерам и MCP, SSE и загрузка изображений галереи используют Rust HTTP на Android. Протоколы провайдеров и декодирование событий остаются в Kotlin. | Сравнить скорость и задержки с прежним транспортом на реальном устройстве. |

### Анимации и жесты после AnyChat 2 v1

- Горизонтальные вкладки со свайпом, сворачиваемая при прокрутке нижняя панель, переходы между экранами и реакция на системный жест «Назад».
- Анимация списка и поля ввода, смена микрофона, отправки и остановки, подсказки `/навыков` и настраиваемый виброотклик.
- Pebble моргает, реагирует на касания, следит за набором текста и меняет форму во время ответа. В «О приложении» семь касаний Pebble открывают физическую площадку с управлением наклоном.
- Ещё нужна сверка на телефоне: конкуренция свайпов вкладки и строки чата, жест «Назад» на разных Android, сохранение положения списка, а также плавность под нагрузкой.
- Первый запуск включает до 13 этапов: язык на приветствии, опрос, рекомендацию одного из трёх режимов, восстановление копии, провайдера и модель, роль Android-ассистента, разрешения и настройку Pebble. Страницы поддерживают свайп и возврат из настройки провайдера/восстановления. Из настроек доступен короткий повтор опроса. Нужна физическая сверка анимаций и системных диалогов. В сообщениях появились контекстные действия, диктовка работает прямо в поле ввода, а потоковые обновления больше не подписывают на каждый фрагмент весь экран.
- Шапка чата движется вместе с экраном: компактная по умолчанию, классическая в настройках. В компактной версии сообщения прокручиваются под полупрозрачной границей; заголовок можно удержать для переименования, значок открывает меню по нажатию и оформление по удержанию. Имя модели открывает выбор модели, индикатор контекста доступен числом, кольцом или через меню. Из нового чата можно открыть приватную сессию и вернуться к исходному черновику после выхода.
