# Pill ’Em All — инструкции для агентов

## Проект

Android-приложение для учёта лекарств и напоминаний. Kotlin, Jetpack Compose Material 3,
Room, AlarmManager. Package: `com.palixander.pillemall`.

- `CONTEXT.md` — глоссарий предметной области; термины не переименовывать.
- `docs/adr/` — принятые архитектурные решения.
- `docs/localization.md` — правила переводов.
- `plans/` — утверждённые планы; не редактировать и не коммитить без просьбы.

## Сборка и проверки

Windows PowerShell, JDK 17, Android SDK 36:

```powershell
# быстрая проверка среза
.\gradlew.bat :app:testDebugUnitTest --console=plain

# полная проверка перед APK
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --console=plain
```

- APK: `app\build\outputs\apk\debug\app-debug.apk`.
- Тесты: `app\build\test-results\testDebugUnitTest\*.xml`.
- Lint: `app\build\reports\lint-results-debug.txt`.
- Полный вывод Gradle направляй в `build\agent-check.log`; в контекст читай только
  хвост (≤ 40 строк) или отчёты. Не вставляй простыни логов.

## Код

- Следуй стилю окружающего кода; не делай попутных рефакторингов.
- Новые строки — во все 6 локалей: `values`, `values-ru`, `values-be`, `values-uk`,
  `values-es`, `values-pt-rBR`.
- Не менять package, signing и версии зависимостей без прямого указания плана.
- Не трогать чужие незакоммиченные изменения.
- Не коммитить `build/`, `.gradle/`, APK, `local.properties`, `plans/`.

## Коммиты

- Английский императив, как в `git log`.
- Тело коммита: `Step N/M`, `Why`, `Checks`.
- Стейджить только явные пути, не `git add -A` и не `git add .`.
- Один срез — 1–3 логических коммита. Не amend, не push.

## Работа по плану

- Для выполнения утверждённого плана используй primary-агента `plan-executor`.
- Он режет план на срезы и запускает свежего `plan-step` на каждый срез,
  затем `plan-validator` для полной проверки и debug APK.
- Подагент читает только свой бриф, а не весь план и не весь проект.
- Ответ подагента — компактный handoff (≤ 12 строк), без диффов и полных логов.
- Критерий готовности: тесты проходят, lint без ошибок, APK собран,
  в diff нет посторонних файлов.
