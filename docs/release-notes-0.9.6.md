AA Mazda Monitor 0.9.6

**Русский**

- Исправлено отсутствие данных на приборной панели после обновления: настройки версий 0.9.0–0.9.2 хранят идентификатор датчика с индексом Torque (`torque_0c,0`), из-за чего датчик не находился, значения оставались нулевыми, а на экране висело «Соединение с ECU». Теперь старый формат читается корректно.
- Исправлен предпросмотр приборов в настройках: выбранная тема снова применяется, раньше все темы отображались одинаково.
- Версия 0.9.6 — ставится поверх 0.9.5 без удаления.

**English**

- Fixed missing dashboard data after updating: settings from versions 0.9.0–0.9.2 store the sensor ID with the Torque index (`torque_0c,0`), so the sensor was not found, values stayed at zero and the screen showed “Connecting to ECU”. The old format is now handled.
- Fixed the gauge preview in settings: the selected theme is applied again; previously all themes rendered identically.
- Version 0.9.6 — installs over 0.9.5 without uninstalling.
