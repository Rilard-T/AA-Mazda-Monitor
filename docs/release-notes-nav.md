## Что изменилось / What's changed

**Русский**

- Английский интерфейс AA Dash Nav больше не содержит русских надписей: экраны Android Auto, редактор раскладки, шаблоны, настройки, темы и всплывающие сообщения переводятся на язык телефона.
- Стандартная раскладка и шаблоны («Трасса», «Минимализм», «Универсальный OBD-II») сразу создаются на языке телефона. Старая сохранённая раскладка с русскими подписями по умолчанию переводится при запуске; ваши собственные подписи не меняются.
- Новое в настройках, раздел «AA NAV dashboards»: «Экспорт раскладки (файл JSON)» и «Импорт раскладки (файл JSON)». Раскладку можно сохранить в файл, поправить на ПК и загрузить обратно; формат описан в `docs/NAV_LAYOUT_FORMAT.md`. Импорт проверяет файл: битый файл не заменит текущую раскладку.
- Несколько раскладок приборов: в редакторе, группа «Форма» → кнопка «Раскладка: …». Можно добавить раскладку (копия текущей), переключиться между ними, переименовать и удалить дополнительную (основную удалить нельзя). Каждая раскладка — отдельный экран на магнитоле, перед экранами-графиками.

**English**

- The English AA Dash Nav interface no longer shows Russian text: Android Auto screens, the layout editor, templates, settings, themes and pop-up messages now follow the phone language.
- The default layout and templates ("Highway", "Minimal", "Universal OBD-II") are created in the phone language. An existing saved layout with the old Russian default labels is translated on startup; your own labels stay unchanged.
- New in settings, "AA NAV dashboards" section: "Export layout (JSON file)" and "Import layout (JSON file)". You can save the layout to a file, edit it on a PC and load it back; the format is described in `docs/NAV_LAYOUT_FORMAT.md`. Import checks the file: a broken file will not replace the current layout.
- Multiple gauge layouts: in the editor, "Shape" group → "Layout: …" button. You can add a layout (a copy of the current one), switch between them, rename and delete an extra one (the main layout cannot be deleted). Each layout is a separate screen on the head unit, before the graph screens.
