AA Mazda Monitor 0.9.4

**Русский**

- Ускорено обновление приборов на дашборде (100 мс вместо 300 мс) и добавлен переключатель **«Экономичный режим»** (возвращает 300 мс для экономии батареи).
- Исправлен опрос на бензиновых авто без режима `22`: стандартные PID вне `supported` больше не опрашиваются (без ошибок `7F0112`), а старый пик сажи не показывается при отсутствии датчика.
- Установка APK с Play-источником теперь в первую очередь вызывает штатный `PackageInstaller` для лучшей совместимости с OEM-оболочками.
- Очищены лишние зависимости и системные разрешения в `build.gradle` и `AndroidManifest.xml`, убран `runBlocking` в превью дашборда и дублирование подписки в настройках экранов.

**English**

- Increased dashboard gauge refresh rate (100 ms instead of 300 ms) and added an **"Eco mode"** toggle (switches back to 300 ms to save battery).
- Fixed polling on petrol cars without mode `22`: unsupported standard PIDs are skipped without `7F0112` errors, and stale soot peaks are no longer shown when no soot sensor is present.
- Play-source APK installation now prioritizes the stock `PackageInstaller` for better compatibility with OEM skins.
- Cleaned up unused dependencies and system permissions in `build.gradle` and `AndroidManifest.xml`, removed `runBlocking` in dashboard preview, and prevented duplicate subscriptions in screen settings.
