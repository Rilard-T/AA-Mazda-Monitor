# Передача дел: AA Mazda Monitor 0.9.6 (nav)

Документ для агента, который продолжит работу. Составлен 30.11.2026 по истории чата. Локальные проверки в момент написания недоступны (Freebuff не видел компьютер), поэтому всё ниже — состояние на конец последней успешной сессии, а не свежий осмотр диска.

## 1. Что важно понять сразу: где что лежит

Раньше в чате это звучало противоречиво («проект в облаке» и одновременно «локальный worktree»). Точная картина:

| Что | Где |
|---|---|
| Код (источник правды) | GitHub `Rilard-T/AA-Mazda-Monitor`, рабочая ветка `nav`, HEAD `fe3f5e0` |
| История чата, проект в списке Desktop | облако Codebuff (проект `AA-Monitor-Beta`, `location: "cloud"`, `cloudProjectId 9969E0BA-F0D5-4BA7-880C-45BDBB9B0482`) |
| Файлы, с которыми работает агент | **локально**: worktree `C:\Users\Echo\.freebuff\worktrees\07a0661c\59da7ad4bd351aa7d486962711118ed363af0d7a32a56b44`, ветка `freebuff/beta` |
| Сборка APK | GitHub Actions, workflow `nav.yml` |

То есть: проект «облачный» в смысле истории, аккаунта и удалённого репозитория, но исполнение команд всегда идёт на этом компьютере. Облачного рантайма для файлов в сборке Desktop 0.0.206 нет: ни в одном проекте не встречался чат с `execution_mode = cloud`, только `local` и `worktree`. Не тратьте время на попытки «переключить проект в облако» — переключать нечего.

## 2. Что сделано и выпущено

- Код 0.9.6: сглаживание стрелок, повтор опроса датчиков на медленных/не-7E0 блоках, 60-секундная выдержка статуса прожига, плашка 38 dp.
- Коммиты `ede72f2` и `fe3f5e0` → ветка `nav`, запушено через сервер Freebuff (локальный `origin` в worktree не настроен, `git push` из консоли не сработает).
- CI: run #54 — success. Релиз `nav-0.9.6-54`, APK 16 850 573 байт, ассет `nav-latest` перезаписан.
- `version.properties`: 0.9.6 (`patchVersion=6`, `versionCode 9006`).
- Заметки к релизу для workflow: `docs/release-notes-nav.md` (ru/en).

## 3. Выполненные проверки кода

- `:app:compileNavDebugKotlin` — успех.
- `:app:testNavDebugUnitTest --tests '*RegenTrackerTest*'` — 12 тестов, BUILD SUCCESSFUL.

Окружение сборки:

```
export JAVA_HOME="$HOME/tools/jdk"
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="$HOME/android-sdk"
```

`local.properties` указывает `sdk.dir=/workspace/homes/70a0b7ffb03901662323082d/android-sdk`.

## 4. Не проверено (нужно устройство / Android Auto)

- Плавность стрелок после смены `tau` (`NavRenderer.kt`: 0.12f, в eco 0.14f).
- Эффект повтора опроса в `ObdEngine.readLocked()`.
- Ложные записи прожига при новой 60-секундной выдержке (`RegenTracker.STATUS_HOLD_MS = 60_000L`, `heldStatus()`, `regenStatus()`).
- Вид плашки 38 dp (`RegenBannerPainter.kt`: база 38 dp, паддинг 13, радиус 10, рамка 2, текст 17) при масштабе 200 %.

## 5. Правила работы, которые нельзя нарушать

- Отвечать по-русски, коротко.
- Без явной команды не пушить. `master` и `beta` не трогать. `artifacts/` и untracked handoff-файлы без просьбы не коммитить.
- Строки интерфейса добавлять синхронно ru/en.
- `AppTheme` и темы не менять.
- Одна задача за раз.
- Порог сажи не менять — он привязан к случаю «прошивка ЭБУ модифицирована и отключён egr».

## 6. Состояние репозитория на конец сессии

- Worktree `freebuff/beta` на `fe3f5e0`, дерево чистое: `git status` показывает только `## freebuff/beta`, untracked-файлов нет.
- Черновики удалены: `handoff_master_adb_readme.md`, `handoff_master_adb_readme.patch`, `handoff_nav.md`, `handoff_nav_0.9.6.md`, `aa_check.sh`.
- Копия `handoff_nav_0.9.6.md` лежит вне репозитория: `C:\Users\Echo\Desktop\handoff_nav_0.9.6.md`, 9876 байт, md5 `ad0c3342a8d90919392c33362672d58a`.
- Удалённые головы на тот момент: `nav = fe3f5e0`, `master = 06006ea`, `beta = 0ca4fce`. Теги `0.9.5` / `0.9.6` (канал master) не трогали.
- `git-common-dir`: `C:/Users/Echo/.config/freebuff-desktop/cloud-projects/59da7ad4.../.git`; refs `refs/freebuff/landing/07a0661c-.../{base=7c5767d, cloud=4f97350, head=fe3f5e0}`.

## 7. Диагностика «серой кнопки облака»

Проверялось в БД `.../projects/59da7ad4.../desktop-v2.db` (тред `07a0661c-1948-4d7a-8996-f3d0a942e653`), читать только в режиме `file:...?mode=ro`:

- `execution_mode = worktree`, `execution_target = cloud`, `next_execution_target = cloud`.
- `cloud_continuation_queued = 0`, `cloud_handoff_pending = 0`, `local_handoff_pending = 0`, `location_pinned = 0`, `queue_paused = 0`, `turn_state = idle`.
- 0 конфликтов, 0 handoff-баз, передач в `hosted-runtime-transfers` нет, очередь пуста (1 запись `state=done`).

Вывод: со стороны данных блокеров нет — режима «облачное исполнение» в этой сборке просто не существует. Нативный UI агент не видит и кнопку нажать не может; это не задача для инструментов.

## 8. Открытые задачи

1. Прогнать 0.9.6 на устройстве по пунктам из раздела 4 и, если что-то поедет, поправить в `nav`.
2. Ничего не пушить без команды пользователя.
3. Если пользователь захочет убрать локальные следы — удалить worktree после того, как убедится, что `fe3f5e0` есть в GitHub; эта сессия при этом завершится.
