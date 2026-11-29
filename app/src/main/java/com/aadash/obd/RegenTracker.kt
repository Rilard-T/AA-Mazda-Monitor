package com.aadash.obd

import android.content.SharedPreferences
import timber.log.Timber

/** Состояния записи о прожиге. */
object RegenState {
    const val RUNNING = 0      // прожиг начался (по статусу блока), ещё не завершён
    const val COMPLETE = 1     // после него вырос счётчик регенераций
    const val INTERRUPTED = 2  // прожиг прерван (двигатель выключили во время прожига или счётчик не вырос)
    const val BY_COUNTER = 3   // статус прожига недоступен, запись сделана по росту счётчика
}

/** Запись о прожиге: когда включился, сажа перед ним (г/л), пробег после прошлого прожига (км), состояние, принудительный ли. */
data class RegenEntry(val time: Long, val soot: Double, val km: Double?, val state: Int, val forced: Boolean = false)

data class RegenSummary(
    val count: Int,
    val avgKm: Double?,
    val avgSoot: Double?,
    val remainingKm: Double?,
)

/**
 * Журнал прожигов. Одна копия на процесс (служба и экраны читают одно и то же).
 * Интервал между прожигами: максимальный «пробег после прожига» к моменту роста счётчика.
 * Экспериментально: запись сажи делается в момент ВКЛЮЧЕНИЯ прожига (статус блока не 0),
 * по максимуму сажи, накопленному до этого момента.
 */
class RegenTracker internal constructor(
    private val prefs: SharedPreferences,
    /** Источник времени: в тестах подменяется, чтобы проверить выдержку статуса. */
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var lastCount: Int? = prefs.getInt("rg_count", -1).takeIf { it >= 0 }
    private var peak = prefs.getFloat("rg_peak", 0f).toDouble()
    private var lastSeen = prefs.getFloat("rg_seen", 0f).toDouble()
    private var awaitReset = false
    private val intervals = ArrayList<Double>().apply {
        prefs.getString("rg_hist", "")!!.split(",").filter { it.isNotBlank() }.mapTo(this) { it.toDouble() }
    }

    // --- экспериментальный сбор данных по саже ---
    private var sootPeak = prefs.getFloat("rg_soot_peak", 0f).toDouble()
    private var lastSoot: Double? = null
    private var skipping = false           // подключились посреди прожига: запись не ведём, ждём падения сажи
    private var skipMax = 0.0
    private var awaitDrop = false          // после записи ждём, пока сажа упадёт, и только тогда сбрасываем максимум
    private var followDown = false         // сажа упала вдвое: максимум опускается вместе с ней, пока она не пойдёт вверх
    private var recordedSoot = 0.0
    private val recent = ArrayList<Double>()
    private val log = ArrayList<RegenEntry>().apply { addAll(parseLog(prefs.getString("rg_soot_log", "") ?: "")) }

    private var lastStatus: Int? = null          // статус прожига от блока (DID 0380): 0 нет, не 0 идёт (различие 1 и 2 не подтверждено)
    private var showSince = 0L                    // с какого момента статус 1/2 держится непрерывно (для плашки)
    private var showStatus = 0                    // статус для плашки: 1/2 только после выдержки STATUS_HOLD_MS
    private var activeSince: Long = 0L            // момент, когда прожиг стал активным
    private var statusSeenAt = 0L
    private var midSession = false         // подключились, когда прожиг уже шёл: запись не ведём, но флаг ставим по выдержке
    private var active = false             // сейчас идёт прожиг (по статусу блока)
    private var engineOffSince = 0L        // блок не отвечает или оборотов нет: с какого момента
    private var engineOffHandled = false
    private var hotSince = 0L
    private var coldSince = 0L
    private var endedAt = 0L

    private fun sootLogEnabled() = prefs.getBoolean("exp_soot_log", true)
    private fun statusAvailable(now: Long) = statusSeenAt > 0 && now - statusSeenAt < 60_000

    @Synchronized fun onDist(d: Double) {
        lastSeen = d
        if (awaitReset) {
            if (d < 0.5 * (intervals.lastOrNull() ?: 0.0)) { awaitReset = false; peak = d }
        } else if (d > peak) peak = d
        save()
    }

    @Synchronized fun onSoot(v: Double) {
        if (!sootLogEnabled()) return
        if (v.isNaN() || v < 0 || v > 30) return
        lastSoot = v
        recent.add(v)
        if (recent.size > 3) recent.removeAt(0)
        val smooth = median(recent)
        if (skipping) {
            if (smooth > skipMax) skipMax = smooth
            if (smooth < 0.5 * skipMax) { skipping = false; skipMax = 0.0; sootPeak = smooth; followDown = true }
            save()
            return
        }
        if (awaitDrop && smooth < 0.5 * recordedSoot) {
            awaitDrop = false
            sootPeak = smooth
            followDown = true
        } else if (followDown) {
            // после прожига максимум опускается вместе с сажей; снова растёт, когда сажа поднялась над минимумом
            if (smooth <= sootPeak) sootPeak = smooth
            else if (smooth > sootPeak + 0.1) { followDown = false; sootPeak = smooth }
        } else if (smooth > sootPeak) sootPeak = smooth
        checkTimeout(clock())
        save()
    }

    /** Статус прожига от блока (0 нет, не 0 идёт). Включение = статус 1/2 STATUS_HOLD_MS подряд, окончание = статус 0 STATUS_END_HOLD_MS подряд. */
    @Synchronized fun onStatus(s: Int, egt: Double? = null, speed: Double? = null) {
        if (!sootLogEnabled() || s < 0 || s > 2) return
        val now = clock()
        val newSession = statusSeenAt == 0L || now - statusSeenAt > 60_000
        statusSeenAt = now
        if (lastStatus != s) Timber.i(
            "Статус прожига: %s -> %s (%s); сажа %.2f г/л, EGT %s °C, скорость %s км/ч",
            lastStatus, s,
            when (s) { 0 -> "нет"; 1 -> "активная регенерация"; 2 -> "запрос REG_REQ_A"; else -> "?" },
            lastSoot ?: 0.0,
            egt?.let { "%.0f".format(it) } ?: "—",
            speed?.let { "%.0f".format(it) } ?: "—",
        )
        lastStatus = s
        // Плашка: короткий всплеск статуса 2 прожигом не считаем — показываем 1/2 только после
        // выдержки STATUS_HOLD_MS (по логу 0.9.5 статус 2 держался 40 секунд и гас).
        if (s == 0) {
            showSince = 0L
            showStatus = 0
        } else {
            if (showSince == 0L) showSince = now
            showStatus = if (now - showSince >= STATUS_HOLD_MS) s else 0
        }
        if (!active) {
            if (s >= 1) {
                // пороги скорости/EGT: если данные переданы и ниже порогов — не начинаем прожиг
                val speedOk = speed == null || speed >= MIN_SPEED_KMH
                val egtOk = egt == null || egt >= MIN_EGT_C
                if (!speedOk || !egtOk) {
                    hotSince = 0L
                    midSession = false
                } else if (hotSince == 0L) {
                    hotSince = now
                    // подключились посреди прожига: максимум сажи неизвестен, запись не ведём
                    midSession = newSession
                } else if (now - hotSince >= STATUS_HOLD_MS) {
                    if (midSession) {
                        active = true; hotSince = 0L; coldSince = 0L; activeSince = now
                        skipping = true; skipMax = 0.0; sootPeak = 0.0
                        midSession = false
                    } else startRegen(now)
                }
            } else {
                hotSince = 0L
                midSession = false
            }
        } else {
            if (s == 0) {
                // Пороги скорости/EGT — только для старта: после настоящего прожига EGT остаётся
                // высокой, и с ними запись закрывалась бы часами. От короткого сброса защищает
                // время: первые MIN_REGEN_DURATION_MS статус 0 концом не считается, дальше нужна
                // выдержка STATUS_END_HOLD_MS.
                val shortRegen = activeSince > 0L && now - activeSince < MIN_REGEN_DURATION_MS
                if (shortRegen) {
                    coldSince = 0L
                } else if (coldSince == 0L) {
                    coldSince = now
                } else if (now - coldSince >= STATUS_END_HOLD_MS) {
                    endRegen(now)
                }
            } else coldSince = 0L
        }
        checkTimeout(now)
        save()
    }

    /** Обороты двигателя (null — блок не ответил). Двигатель выключен, если ответа или оборотов нет ENGINE_OFF_MS подряд. */
    @Synchronized fun onRpm(rpm: Double?) {
        val now = clock()
        if (rpm != null && rpm >= 100) { engineOffSince = 0L; engineOffHandled = false; return }
        if (engineOffSince == 0L) engineOffSince = now
        else if (!engineOffHandled && now - engineOffSince >= ENGINE_OFF_MS) { engineOffHandled = true; engineOff() }
    }

    /** Связь с адаптером закрыта: если блок уже не отвечал, считаем двигатель выключенным. */
    @Synchronized fun onLinkClosed() {
        val now = clock()
        if (engineOffSince != 0L && !engineOffHandled && now - engineOffSince >= 5_000L) { engineOffHandled = true; engineOff() }
    }

    /** Двигатель выключен: во время прожига запись «прерван», в пределах 10 минут после его окончания — «завершён». */
    private fun engineOff() {
        Timber.i("Двигатель выключен")
        if (active) {
            closeRecord(if ((lastStatus ?: 0) != 0) RegenState.INTERRUPTED else RegenState.COMPLETE)
            active = false; coldSince = 0L; endedAt = 0L; activeSince = 0L
        }
        hotSince = 0L
        if (skipping) { skipping = false; sootPeak = lastSoot ?: 0.0 }
        save()
    }

    private fun closeRecord(state: Int) {
        val last = log.lastOrNull() ?: return
        if (last.state != RegenState.RUNNING) return
        log[log.lastIndex] = last.copy(state = state)
        if (state == RegenState.INTERRUPTED) {      // сажа после прерванного прожига считается заново от текущего уровня
            sootPeak = lastSoot ?: sootPeak; awaitDrop = false; followDown = true
        }
        Timber.i("Прожиг: запись закрыта, %s", if (state == RegenState.COMPLETE) "завершён" else "прерван")
    }

    private fun endRegen(now: Long) {
        active = false; coldSince = 0L; endedAt = now; activeSince = 0L
        Timber.i("Прожиг: окончание")
        if (skipping) { skipping = false; sootPeak = lastSoot ?: 0.0 }
    }

    private fun startRegen(now: Long) {
        active = true; hotSince = 0L; coldSince = 0L; endedAt = 0L; activeSince = now
        val last = log.lastOrNull()
        if (last != null && last.state == RegenState.RUNNING) {
            if (now - last.time < 30 * 60_000L) {
                // статус пропадал и вернулся: это тот же прожиг, новую запись не создаём, берём наибольшую сажу
                if (sootPeak > last.soot) { log[log.lastIndex] = last.copy(soot = sootPeak); recordedSoot = sootPeak }
                Timber.i("Прожиг: продолжение прежней записи")
                return
            }
            log[log.lastIndex] = last.copy(state = RegenState.INTERRUPTED)
        }
        if (sootPeak > 0.3) {
            log.add(RegenEntry(now, sootPeak, lastSeen.takeIf { it > 0 }, RegenState.RUNNING))
            while (log.size > 30) log.removeAt(0)
            recordedSoot = sootPeak
            awaitDrop = true
            followDown = false
            Timber.i("Прожиг: новая запись, сажа %.2f г/л", sootPeak)
        }
    }

    private fun checkTimeout(now: Long) {
        // старые записи «ждём счётчик», за которыми уже есть более поздняя, дальше ждать нечего
        for (i in 0 until log.lastIndex) if (log[i].state == RegenState.RUNNING) log[i] = log[i].copy(state = RegenState.INTERRUPTED)
        val last = log.lastOrNull() ?: return
        if (last.state != RegenState.RUNNING) return
        val noCounter = endedAt > 0 && now - endedAt > 180_000          // прожиг закончился, счётчик не вырос
        val stale = !active && now - last.time > 30 * 60_000L            // давно, и прожига уже нет
        if (noCounter || stale) {
            log[log.lastIndex] = last.copy(state = RegenState.INTERRUPTED)
            endedAt = 0L
            Timber.i("Прожиг: запись помечена прерванной (%s); счётчик не вырос за %d с после окончания",
                if (noCounter) "счётчик" else "устарела", if (noCounter) 180 else 0)
        }
    }

    @Synchronized fun onCount(c: Int) {
        val prev = lastCount
        lastCount = c
        if (prev != null && c != prev) Timber.i("Счётчик регенераций: %s -> %s (статус %s)", prev, c, lastStatus)
        if (prev != null && c > prev) {
            val now = clock()
            var km: Double? = null
            if (peak > 1.0) {
                intervals.add(peak)
                while (intervals.size > 50) intervals.removeAt(0)
                km = peak
                awaitReset = lastSeen > 0.5 * peak
                peak = if (awaitReset) 0.0 else lastSeen
            }
            val last = log.lastOrNull()
            if (last != null && last.state == RegenState.RUNNING) {
                log[log.lastIndex] = last.copy(state = RegenState.COMPLETE)
                endedAt = 0L
            } else if (sootLogEnabled() && sootPeak > 0.3 && (statusSeenAt == 0L || now - statusSeenAt > 120_000)) {
                // статус прожига недоступен — записываем по росту счётчика
                log.add(RegenEntry(now, sootPeak, km, RegenState.BY_COUNTER))
                while (log.size > 30) log.removeAt(0)
                recordedSoot = sootPeak
                awaitDrop = true
            }
        }
        save()
    }

    @Synchronized fun lastInterval(): Double? = intervals.lastOrNull()
    @Synchronized fun avgInterval(n: Int): Double? = intervals.takeLast(n).takeIf { it.isNotEmpty() }?.average()

    private fun valid() = log.filter { it.state == RegenState.COMPLETE || it.state == RegenState.BY_COUNTER }

    @Synchronized fun lastSootPeak(): Double? = valid().lastOrNull()?.soot
    @Synchronized fun avgSootPeak(n: Int): Double? = valid().takeLast(n).map { it.soot }.takeIf { it.isNotEmpty() }?.average()
    @Synchronized fun currentSootPeak(): Double? = if (lastSoot != null) sootPeak.takeIf { it > 0 } else null
    @Synchronized fun currentSoot(): Double? = lastSoot
    @Synchronized fun regenActive(): Boolean = active

    /** Статус прожига от блока: 0 — нет, 1/2 — идёт. Доступен, только если блок отвечал недавно. */
    @Synchronized fun regenStatus(): Int = lastStatus ?: 0

    /** Статус для плашки: 1/2 — только после выдержки STATUS_HOLD_MS, иначе 0. */
    @Synchronized fun heldStatus(): Int = if (statusAvailable(clock())) showStatus else 0

    @Synchronized fun regenStatusAvailable(): Boolean = statusAvailable(clock())
    /** Статус от блока (0/1/2), если он сейчас приходит, иначе null. */
    @Synchronized fun liveStatus(): Int? = if (statusAvailable(clock())) lastStatus else null
    @Synchronized fun history(): List<RegenEntry> = ArrayList(log)

    @Synchronized fun summary(): RegenSummary {
        val avgKm = intervals.takeIf { it.isNotEmpty() }?.average()
        val validEntries = valid()
        val avgSoot = validEntries.takeIf { it.isNotEmpty() }?.map { it.soot }?.average()
        val rem = if (avgKm != null && lastSeen >= 0.0) (avgKm - lastSeen).coerceAtLeast(0.0) else null
        return RegenSummary(log.size, avgKm, avgSoot, rem)
    }

    /** Журнал прожигов и интервалы в текстовом виде: одна запись — одна строка, поля через «;». */
    @Synchronized fun exportText(): String = RegenLogParser.format(log, intervals)

    /**
     * Заменяет журнал и интервалы данными из текста (формат [exportText]). Возвращает число записей.
     * Неверные строки пропускаются: файл мог быть отредактирован руками.
     */
    @Synchronized fun importText(text: String): Int {
        val parsed = RegenLogParser.parse(text)
        val entries = ArrayList(parsed.entries)
        val ivs = ArrayList(parsed.intervals)
        entries.sortBy { it.time }
        log.clear(); log.addAll(entries.takeLast(30))
        intervals.clear(); intervals.addAll(ivs.takeLast(50))
        sootPeak = log.lastOrNull()?.soot ?: 0.0
        awaitDrop = false; followDown = false; skipping = false; recent.clear()
        save()
        Timber.i("Журнал прожигов: импортировано %d записей, %d интервалов", log.size, intervals.size)
        return log.size
    }
    @Synchronized fun clearSootLog() {
        log.clear(); sootPeak = 0.0; awaitDrop = false; followDown = false; recent.clear()
        save()
    }

    private fun median(l: List<Double>): Double {
        val s = l.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    private fun parseLog(text: String): List<RegenEntry> =
        text.split(";").filter { it.isNotBlank() }.mapNotNull { rec ->
            val p = rec.split("|")
            val t = p.getOrNull(0)?.toLongOrNull()
            val s = p.getOrNull(1)?.toDoubleOrNull()
            val st = p.getOrNull(3)?.toIntOrNull() ?: RegenState.BY_COUNTER   // старые записи были по счётчику
            val forced = false   // метка «принудительный» больше не используется
            if (t == null || s == null) null else RegenEntry(t, s, p.getOrNull(2)?.toDoubleOrNull(), st, forced)
        }

    private fun save() {
        prefs.edit()
            .putInt("rg_count", lastCount ?: -1)
            .putFloat("rg_peak", peak.toFloat())
            .putFloat("rg_seen", lastSeen.toFloat())
            .putString("rg_hist", intervals.joinToString(","))
            .putFloat("rg_soot_peak", sootPeak.toFloat())
            .putString("rg_soot_log", log.joinToString(";") { "${it.time}|${it.soot}|${it.km ?: ""}|${it.state}|${if (it.forced) 1 else 0}" })
            .apply()
    }

    companion object {
        private const val ENGINE_OFF_MS = 10_000L    // блок не отвечает или оборотов нет
        private const val STATUS_HOLD_MS = 60_000L   // статус блока 1/2: держится столько, прежде чем считать прожигом
        private const val STATUS_END_HOLD_MS = 600_000L   // статус блока 0: прожиг закончился через 10 минут
        private const val MIN_REGEN_DURATION_MS = 120_000L  // первые 2 минуты статус 0 — ещё не конец прожига
        private const val MIN_SPEED_KMH = 30.0              // порог скорости для прожига
        private const val MIN_EGT_C = 300.0                 // порог EGT для прожига
        private val instances = java.util.concurrent.ConcurrentHashMap<SharedPreferences, RegenTracker>()
        fun get(prefs: SharedPreferences): RegenTracker =
            instances.getOrPut(prefs) { RegenTracker(prefs) }
    }
}
