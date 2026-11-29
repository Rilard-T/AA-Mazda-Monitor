package com.aadash.obd

import android.content.Context
import android.content.SharedPreferences
import com.aadash.stats.R
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import timber.log.Timber

/** Опрос блоков через ELM327: инициализация, смена заголовков, кэш, разбор ответов. */
class ObdEngine(
    private val link: ObdLink,
    private val prefs: SharedPreferences,
    private val context: Context,
) {
    val tracker = RegenTracker.get(prefs)

    private class Sample(val t: Long, val v: Double?)
    /** Кэш читается без блокировки (навигация опрашивает его каждые 30 мс), поэтому потокобезопасный. */
    private val cache = ConcurrentHashMap<String, Sample>()
    /** Последнее удачное значение медленных датчиков: при единичном промахе показываем его, а не 0. */
    private val lastGood = HashMap<String, Sample>()
    private val lastWarn = HashMap<String, Long>()
    /** Счётчик подряд идущих пустых ответов при живой связи (для авто-карантина на поездку). */
    private val missStreak = HashMap<String, Int>()
    private val quarantined = ConcurrentHashMap.newKeySet<String>()
    /** Короткий кэш сырых байтов ответа по "header:request" (например, 22F469 для egrA/egrB). */
    private val rawCache = HashMap<String, Pair<Long, IntArray>>()
    @Volatile private var lastRaw = ""
    private val HOLD_SLOW_MS = 30_000L
    /** PID режима 01, о которых заявил блок двигателя; заменяется целиком, читается без блокировки. */
    @Volatile private var supported: Set<Int> = emptySet()
    private var curHdr = ""
    /** Просьба адаптеру вернуть ответ сразу после первого сообщения (последняя hex-цифра «1» в запросе). */
    @Volatile private var useCount = prefs.getBoolean("fast_adapter", true)
    @Volatile private var fastMsVal = prefs.getString("poll_fast_ms", "100")?.toLongOrNull() ?: 100L
    @Volatile private var slowMsVal = prefs.getString("poll_slow_ms", "3000")?.toLongOrNull() ?: 3000L
    @Volatile private var disabledPids: Set<String> = disabledPids(prefs)

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        when (key) {
            "fast_adapter" -> useCount = sp.getBoolean("fast_adapter", true)
            "poll_fast_ms" -> fastMsVal = sp.getString("poll_fast_ms", "100")?.toLongOrNull() ?: 100L
            "poll_slow_ms" -> slowMsVal = sp.getString("poll_slow_ms", "3000")?.toLongOrNull() ?: 3000L
            KEY_DISABLED_PIDS -> {
                disabledPids = disabledPids(sp)
                quarantined.clear()
                synchronized(this) { missStreak.clear() }
            }
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
    }

    /** Минимальный интервал между опросами одного быстрого датчика (мс), из настроек. */
    private fun fastMs(): Long =
        if (com.aadash.nav.NavData.ecoMode) fastMsVal.coerceAtLeast(200L) else fastMsVal.coerceAtMost(30L)
    /** Интервал для медленных датчиков (сажа, АКПП, прожиги), из настроек. */
    private fun slowMs(): Long =
        if (com.aadash.nav.NavData.ecoMode) slowMsVal.coerceAtLeast(4000L) else slowMsVal
    @Volatile var universal: Boolean = false
    private var bg: Thread? = null
    private var probeThread: Thread? = null
    @Volatile private var closed = false

    /** Подряд идущие сбои связи; сервис переподключается, когда их набирается 5. */
    @Volatile var failures = 0
        private set
    private var okStreak = 0

    /** Когда блок в последний раз ответил на запрос датчика (0 — ещё ни разу). */
    @Volatile private var lastAnswerAt = 0L
    @Volatile private var lastEgt: Double? = null

    /**
     * Зажигание включено: блок отвечает на запросы. Стоит зажигание или нет, по CAN не отличить,
     * поэтому признак — свежий ответ блока; двигатель при этом может и не работать.
     */
    fun ignitionOn(now: Long = System.currentTimeMillis()): Boolean =
        lastAnswerAt > 0 && now - lastAnswerAt < IGNITION_HOLD_MS

    /** Обмен прошёл: счётчик сбоев сбрасывается только после трёх успехов подряд, иначе «мигающая» связь никогда не приведёт к переподключению. */
    private fun onOk() {
        if (failures > 0 && ++okStreak >= 3) { failures = 0; okStreak = 0 }
    }

    private fun onFail() {
        okStreak = 0
        failures++
    }

    /** Порог сажи (г/л) для расчёта процента заполнения; 0 — не задан. */
    fun dpfFullGl(): Double {
        // экспериментально: порог по наблюдениям (среднее сажи перед 3 последними прожигами)
        if (prefs.getBoolean("exp_auto_threshold", false)) {
            tracker.avgSootPeak(3)?.let { if (it > 0) return it }
        }
        val p = prefs.getFloat("dpf_full_gl", 0f).toDouble()
        return if (p > 0) p else ObdConfig.DPF_FULL_GL
    }

    @Synchronized
    fun init() {
        curHdr = ""
        Thread.sleep(400)                                   // клонам нужна пауза после соединения
        runCatching { link.command("ATZ", 3000) }
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", if (useCount) "ATAT2" else "ATAT1", "ATSP6")) link.command(c, 1500)
        var r = parse(send("7E0", "0100", 4000), "4100")
        if (r == null) {                                   // не CAN 11/500 — автопоиск протокола
            link.command("ATSP0", 1500); curHdr = ""
            r = parse(send("7E0", "0100", 8000), "4100")
        }
        if (r == null) throw IOException(context.getString(R.string.obd_engine_no_response))
        readSupported(r)
        Timber.i("Режим 01, заявлено блоком: %s", supported.sorted().joinToString(", ") { "%02X".format(it) })
        failures = 0; okStreak = 0
        lastAnswerAt = System.currentTimeMillis()   // блок ответил на 0100 — зажигание включено
        if (supported.isEmpty() || 0x33 in supported) {
            readId("33")                            // барометр нужен для расчёта наддува
        }
        bg = Thread(::backgroundLoop, "obd-regen").also { it.isDaemon = true; it.start() }
        // Torque-стиль: сразу после подключения проверяем, на какие нестандартные датчики блок отвечает.
        // Результат прошлого опроса показываем сразу, затем обновляем его.
        PidProbe.load(prefs)
        PidProbe.begin()
        probeThread = Thread(::probePids, "obd-probe").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun close() {
        closed = true
        runCatching { prefs.unregisterOnSharedPreferenceChangeListener(prefListener) }
        tracker.onLinkClosed()
        bg?.interrupt()
        probeThread?.interrupt()
        link.close()
    }

    /** Счётчик и пробег прожига читаем сами, чтобы журнал не зависел от того, что выведено на экран. */
    private fun backgroundLoop() {
        try {
            var n = 0
            while (!closed) {
                // принудительное чтение (мимо кэша): температура и сажа каждые 5 с, счётчик и пробег каждые 10 с
                if (!universal) {
                    readFresh("ff9006"); readFresh("ff9003")
                }
                readFresh("0c")   // обороты: по ним (и по молчанию блока) журнал прожигов определяет, что двигатель выключен
                if (!universal && n % 2 == 0) { readFresh("ff9001"); readFresh("ff9002") }
                if (!universal && n % 6 == 0) { stateLog(); diagLog() }   // только журнал: сырые ответы блока на 01 78 / 7A / 8B / 73
                n++
                Thread.sleep(5_000)
            }
        } catch (_: InterruptedException) { }
    }

    /** Сырой ответ блока двигателя на запрос режима 01 (только для журнала). */
    @Synchronized
    private fun diagRaw(req: String): String = try {
        // без цифры-счётчика: иначе адаптер отдаёт только первый кадр многокадрового ответа
        send("7E0", req, 2500)
    } catch (e: IOException) { onFail(); "ошибка связи: " + (e.message ?: "") }

    /** Раз в 30 с пишет в журнал строку состояния (значения берутся из кэша, запросов к блоку нет). */
    private fun stateLog() {
        val now = System.currentTimeMillis()
        fun v(id: String): Double? = cache[id]?.takeIf { now - it.t < 20_000L }?.v
        fun f(x: Double?, d: Int = 0): String = x?.let { "%.${d}f".format(java.util.Locale.US, it) } ?: "—"
        val soot = tracker.currentSoot()
        val full = dpfFullGl()
        val dpf = if (soot != null && full > 0) soot / full * 100.0 else null
        Timber.i(
            "Состояние %s: сажа %s г/л (макс %s), DPF %s%% (порог %s), статус %s, счётчик %s, пробег %s км, обороты %s, скорость %s, EGT %s, ОЖ %s, АКПП %s, масло %s",
            java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(now)),
            f(soot, 2), if (soot != null) f(tracker.currentSootPeak(), 2) else "—", f(dpf, 1), f(full, 2),
            f(v("ff9006")), f(v("ff9001")), f(v("ff9002")), f(v("0c")), f(v("0d")), f(lastEgt), f(v("05")), f(v("ff9005")), f(v("5c")),
        )
    }

    /** Раз в 30 с пишет в журнал ответы блока на параметры, которые могут пригодиться для сажевого. На экраны не выводится. */
    private fun diagLog() {
        val known = supported
        for (pid in listOf("78", "7A", "8B", "73")) {
            // Диагностические PID есть далеко не у всех блоков: не заявлен — не тратим запрос.
            val number = pid.toIntOrNull(16) ?: continue
            if (known.isNotEmpty() && number !in known) continue
            val raw = diagRaw("01$pid")
            Timber.i("Диагностика 01%s: %s", pid, raw.replace(Regex("\\s+"), " ").trim().take(160))
            if (pid == "78") parse(raw, "4178")?.takeIf { it.size >= 9 }?.let { b ->
                val temps = ElmParse.egtTemperatures(b)   // нулевой датчик отсутствует и пропускается
                val t = temps.joinToString(" ") { "%.1f".format(it) }
                lastEgt = temps.maxOrNull()
                Timber.i("Диагностика 0178: флаги %02X, температуры %s °C", b[0], t)
            }
        }
    }

    /** Опрос нестандартных датчиков: ответ есть — датчик доступен, нет — помечаем в [PidProbe]. */
    private fun probePids() {
        for (p in MazdaPids.all) {
            if (closed) return
            if (p.virtual != null || p.request == null || p.isStandard) continue
            val answered = probeOne(p) ?: continue
            PidProbe.onAnswer(p.id, answered)
            try { Thread.sleep(150) } catch (_: InterruptedException) { return }
        }
        PidProbe.finish()
        PidProbe.save(prefs)
        Timber.i("Опрос датчиков: без ответа: %s", PidProbe.missingIds().sorted().joinToString(","))
    }

    /** Один запрос мимо кэша; null — оборвалась связь, ответ неизвестен. */
    @Synchronized
    private fun probeOne(p: PidDef): Boolean? = try {
        fetch(p) != null
    } catch (e: IOException) {
        failures++
        null
    }

    /**
     * Замер адаптера для экрана проверки датчиков: версия, протокол и задержка ответа.
     * Таймауты — те же, что в обычном опросе (1500 мс на датчик): иначе замер показывал бы
     * не реальную скорость работы, а терпение бенчмарка. Занимает несколько секунд,
     * на это время опрос датчиков приостанавливается.
     */
    @Synchronized
    fun benchmark(): AdapterBenchmark {
        fun at(cmd: String, timeout: Long): String =
            try { link.command(cmd, timeout) } catch (e: IOException) { "" }

        val adapter = at("ATI", 3000).replace(">", "").trim()
        val protocol = at("ATDP", 2000).replace(">", "").trim()
            .removePrefix("AUTO,").removePrefix("auto,").trim()
        // Проверяем только тот режим адаптации, с которым работаем: чужой режим
        // оставил бы адаптер в другом состоянии после замера.
        val adaptive = at(if (useCount) "ATAT2" else "ATAT1", 1500).uppercase().contains("OK")

        val samples = ArrayList<Long>()
        for (pid in listOf("010C", "0100")) {          // обороты; если блок молчит — просто факт ответа
            if (samples.isNotEmpty()) break
            for (i in 0 until 8) {
                if (closed) break
                val t0 = System.nanoTime()
                val text = try { send("7E0", pid, 1500) } catch (e: IOException) { "" }
                val ms = (System.nanoTime() - t0) / 1_000_000
                if (looksLikeAnswer(text)) samples.add(ms.coerceAtLeast(1))
            }
        }
        val min = samples.minOrNull() ?: 0L
        val max = samples.maxOrNull() ?: 0L
        val avg = if (samples.isEmpty()) 0L else samples.sum() / samples.size
        return AdapterBenchmark(
            adapter = adapter.ifBlank { "—" },
            protocol = protocol.ifBlank { "—" },
            minMs = min,
            avgMs = avg,
            maxMs = max,
            samples = samples.size,
            adaptiveTiming = adaptive,
            supported = if (supported.isEmpty()) -1 else supported.size,
        )
    }

    /**
     * Разовая проверка пользовательского PID: принудительно запрашивает блок и возвращает
     * значение (или null, если блок не ответил) вместе с сырым ответом адаптера.
     * Используется на экране «Свои датчики», чтобы сразу увидеть, отвечает ли датчик.
     */
    @Synchronized
    fun testPid(header: String, request: String, decode: (IntArray) -> Double?): Pair<Double?, String> {
        val p = PidDef(
            id = "utest",
            min = 0.0,
            max = 0.0,
            header = header,
            request = request,
            decode = decode,
        )
        return try {
            fetch(p) to lastRaw
        } catch (e: IOException) {
            null to (e.message ?: "")
        }
    }

    /** Ответ адаптера — не ошибка и не «нет данных». */
    private fun looksLikeAnswer(text: String): Boolean {
        val t = text.replace(">", "").trim()
        if (t.isEmpty()) return false
        val upper = t.uppercase()
        if (upper.contains("NO DATA") || upper.contains("UNABLE") || upper.contains("ERROR")) return false
        if (t.contains('?')) return false
        return t.any { it.isDigit() } && Regex("^[0-9A-Fa-f\\s]+").containsMatchIn(t)
    }

    fun listIds(): Array<String> = MazdaPids.all
        .filter { !it.isStandard || supported.isEmpty() || supported.contains(it.stdPid) }
        .map { it.id }.toTypedArray()

    fun value(id: String): Double? = MazdaPids.byId(id)?.let { read(it) }
    fun readId(id: String): Double? = value(id)
    private fun readFresh(id: String): Double? = MazdaPids.byId(id)?.let { read(it, true) }

    /**
     * Значение датчика. Свежее значение отдаётся из кэша без блокировки: навигация спрашивает
     * стрелки каждые 30 мс, и ждать, пока завершится запрос к другому датчику (до 1500 мс на
     * адаптере), она не должна. Запросы к адаптеру по-прежнему сериализованы монитором объекта:
     * [send] и [fetch] работают только внутри синхронизированных методов или этого блока.
     */
    fun read(p: PidDef, force: Boolean = false): Double? {
        if (p.id in disabledPids || p.id in quarantined) return null
        // Масло (01 5C) отвечает редко — держим кэш дольше, чем у прочих быстрых датчиков.
        val ttl = when {
            p.id == "5c" -> 5_000L
            p.slow -> slowMs()
            else -> fastMs()
        }
        // Быстрый путь: без ожидания монитора, пока данные в кэше ещё годны.
        if (!force) cache[p.id]?.let { if (System.currentTimeMillis() - it.t < ttl) return it.v }
        synchronized(this) {
            // Повторная проверка: пока ждали монитор, кэш мог обновиться.
            if (!force) cache[p.id]?.let { if (System.currentTimeMillis() - it.t < ttl) return it.v }
            return readLocked(p)
        }
    }

    /** Запрос к адаптеру и обработка результата; вызывать только под монитором объекта. */
    private fun readLocked(p: PidDef): Double? {
        if (p.id in disabledPids || p.id in quarantined) return null
        if (p.isStandard && supported.isNotEmpty() && p.stdPid !in supported) return null
        var failed = false
        var v = try { fetch(p) } catch (e: IOException) { failed = true; lastRaw = e.message ?: "ошибка связи"; null }
        // Медленные датчики и блок АКПП иногда молчат: один быстрый повтор.
        if (v == null && !failed && p.virtual == null && (p.slow || p.header != "7E0")) {
            v = try { fetch(p) } catch (e: IOException) { failed = true; lastRaw = e.message ?: "ошибка связи"; null }
        }
        if (failed) onFail() else onOk()
        val t = System.currentTimeMillis()
        if (v != null && p.virtual == null) {
            lastAnswerAt = t   // блок ответил: зажигание включено
            missStreak.remove(p.id)
        } else if (!failed && p.virtual == null && p.request != null && lastAnswerAt > 0) {
            val misses = (missStreak[p.id] ?: 0) + 1
            missStreak[p.id] = misses
            if (misses >= QUARANTINE_MISSES) {
                quarantined.add(p.id)
                Timber.i("PID %s переведён в карантин на поездку (%d пустых ответа подряд)", p.id, misses)
            }
        }
        var shown: Double? = v
        if (v != null) {
            if (p.slow) lastGood[p.id] = Sample(t, v)
        } else if (p.slow && p.virtual == null) {
            warnMiss(p, t)
            val g = lastGood[p.id]
            // масло (5c) отвечает редко — показываем последнее удачное значение дольше прочих медленных датчиков
            val hold = if (p.id == "5c") 60_000L else HOLD_SLOW_MS
            if (g != null && t - g.t < hold) shown = g.v
        } else if (p.virtual == null && (p.id == "7c" || p.id == "7a")) {
            warnMiss(p, t)   // диагностика 7C/7A: сырой ответ блока
        }
        cache[p.id] = Sample(t, shown)
        if (p.id == "0c") tracker.onRpm(v)   // v == null: блок не ответил
        if (v != null) when (p.id) {
            "ff9001" -> tracker.onCount(v.toInt())
            "ff9002" -> tracker.onDist(v)
            "ff9003" -> tracker.onSoot(v)
            "ff9006" -> tracker.onStatus(v.toInt(), lastEgt, cache["0d"]?.v)
        }
        return shown
    }

    /** Пишет в журнал причину промаха (ответ адаптера), не чаще раза в 10 с на датчик. */
    private fun warnMiss(p: PidDef, now: Long) {
        if (now - (lastWarn[p.id] ?: 0L) < 10_000L) return
        lastWarn[p.id] = now
        Timber.w("Нет данных %s (блок %s): %s", p.id, p.header, lastRaw.replace(Regex("\\s+"), " ").take(120))
    }

    private fun fetch(p: PidDef): Double? {
        p.virtual?.let { return it(this) }
        val req = p.request ?: return null
        val cacheKey = "${p.header}:$req"
        val now = System.currentTimeMillis()
        rawCache[cacheKey]?.let { (ts, cachedBytes) ->
            if (now - ts < RAW_CACHE_MS) return p.decode?.invoke(cachedBytes)
        }
        val prefix = (if (req.startsWith("01")) "41" else "62") + req.substring(2)
        var text = send(p.header, if (useCount) req + "1" else req, 1500)
        if (useCount && text.contains('?')) {      // адаптер не понял сокращённую форму — работаем без неё
            useCount = false
            text = send(p.header, req, 1500)
        }
        // Адаптер иногда отвечает «CAN ERROR»/«NO DATA» на первый запрос (особенно для АКПП
        // и медленных датчиков) — один повтор, как при пустом ответе блока.
        if (text.uppercase().contains("ERROR") || text.uppercase().contains("NO DATA")) {
            text = send(p.header, if (useCount) req + "1" else req, 1500)
            if (useCount && text.contains('?')) { useCount = false; text = send(p.header, req, 1500) }
        }
        lastRaw = text
        val b = parse(text, prefix) ?: return null
        rawCache[cacheKey] = System.currentTimeMillis() to b
        return p.decode?.invoke(b)
    }

    private fun send(hdr: String, cmd: String, timeoutMs: Long): String {
        if (hdr != curHdr) { link.command("ATSH$hdr", 1000); curHdr = hdr }
        return link.command(cmd, timeoutMs)
    }

    private fun readSupported(first: IntArray) {
        // Собираем локально и публикуем готовый набор: [listIds] и [diagLog] читают его из других потоков.
        val set = HashSet<Int>()
        var bits: IntArray? = first
        var base = 0
        while (bits != null && bits.size >= 4) {
            for (i in 0 until 32) if ((bits[i shr 3] and (0x80 shr (i and 7))) != 0) set.add(base + i + 1)
            if (!set.contains(base + 32) || base >= 0xA0) break
            base += 32
            val h = "%02X".format(base)
            bits = parse(send("7E0", "01$h", 2000), "41$h")
        }
        supported = set
    }

    /** Байты ответа после префикса (например «410C» или «620434»); null, если ответа нет. */
    private fun parse(text: String?, prefix: String): IntArray? = ElmParse.bytes(text, prefix)

    companion object {
        /** Сколько терпим молчание блока, прежде чем считать зажигание выключенным (мс). */
        private const val IGNITION_HOLD_MS = 15_000L
        private const val QUARANTINE_MISSES = 3
        private const val RAW_CACHE_MS = 1_000L
        const val KEY_DISABLED_PIDS = "disabled_pids"

        fun disabledPids(prefs: SharedPreferences): Set<String> =
            prefs.getStringSet(KEY_DISABLED_PIDS, null)?.toSet() ?: emptySet()

        fun setPidDisabled(prefs: SharedPreferences, id: String, disabled: Boolean) {
            val next = disabledPids(prefs).toMutableSet()
            if (disabled) next.add(id) else next.remove(id)
            prefs.edit().putStringSet(KEY_DISABLED_PIDS, next).apply()
        }

        fun disablePids(prefs: SharedPreferences, ids: Collection<String>) {
            if (ids.isEmpty()) return
            val next = disabledPids(prefs).toMutableSet()
            next.addAll(ids)
            prefs.edit().putStringSet(KEY_DISABLED_PIDS, next).apply()
        }

        fun clearDisabledPids(prefs: SharedPreferences) {
            prefs.edit().remove(KEY_DISABLED_PIDS).apply()
        }
    }
}
