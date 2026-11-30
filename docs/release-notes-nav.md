## Что изменилось / What's changed

**Русский**

- Возвращена плавность стрелок приборов в обычном режиме: показания больше не дёргаются при каждом обновлении, экономичный режим по-прежнему сглаживает сильнее.
- Медленные датчики и блок АКПП при пропуске ответа опрашиваются повторно один раз — меньше «провалов» и «Нет ответа» на ровном месте.
- Прожиг засчитывается и показывается на плашке только после минуты непрерывного статуса 1 или 2: короткие всплески статуса 2 из лога больше не дают ложной записи в журнале и мигания плашки.
- Плашка прожига стала крупнее: увеличены высота, отступы, рамка и текст (кегль 17 dp). Пользовательский масштаб 60–200 % в редакторе работает от новой базы.

**English**

- Restored smooth gauge needles in normal mode: readings no longer jitter on every refresh; Eco mode still smooths more.
- Slow sensors and the transmission module are polled one extra time when a reply is missed — fewer dropouts and false "No response" readings.
- A regeneration is counted and shown on the banner only after a full minute of continuous status 1 or 2: short status-2 spikes no longer create phantom log entries or flicker the banner.
- The regeneration banner is larger: height, padding, border and text (17 dp) increased. The 60–200% scale in the layout editor works from the new base.
