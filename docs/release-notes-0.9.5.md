AA Mazda Monitor 0.9.5

**Русский**

- Добавлена встроенная поддержка **Shizuku** в установщик APK: при запущенном Shizuku обновление и переустановка из приложения выполняются с реальным источником `com.android.vending` (приложение отображается в списке доступных в Shizuku; при отсутствии Shizuku используется системный установщик).
- Возвращена высокая частота опроса и обновления приборов в обычном режиме (50 мс), а **«Экономичный режим»** оставлен как опция (300 мс).
- Исправления стабильности по аудиту кода: корректные значения по умолчанию в `PrefStore`, исправленные индексы `min`/`max` в `SettingsPIDFragment`, `Double.NaN` при отсутствии данных в `ObdBridgeService`, корректный статус подключения в `GaugeRefresher`, оптимизация опроса в `ObdEngine` и однократный запрос `CAR_VENDOR_EXTENSION` в `SettingsActivity`.

**English**

- Added built-in **Shizuku** support to the APK installer: when Shizuku is running, in-app updates/reinstalls are installed with the real `com.android.vending` source (the app appears in Shizuku's app list; falls back to the system installer otherwise).
- Restored the fast polling and gauge refresh rate (50 ms) in normal mode while keeping **"Eco mode"** as an option (300 ms).
- Stability fixes from code audit: proper defaults in `PrefStore`, fixed `min`/`max` indices in `SettingsPIDFragment`, `Double.NaN` instead of `0.0` for missing values in `ObdBridgeService`, accurate connection status in `GaugeRefresher`, polling fixes in `ObdEngine`, and single `CAR_VENDOR_EXTENSION` permission prompt in `SettingsActivity`.
