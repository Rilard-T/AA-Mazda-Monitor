package com.aadash.stats

import android.icu.math.BigDecimal
import android.icu.text.NumberFormat
import androidx.lifecycle.MutableLiveData
import com.aadash.datastore.Coloring
import com.aadash.datastore.Display
import com.aadash.datastore.Operation
import com.ezylang.evalex.BaseException
import com.ezylang.evalex.Expression
import com.ezylang.evalex.data.EvaluationValue
import timber.log.Timber
import java.util.concurrent.ScheduledFuture

class GaugeData(var display: Display) {
    companion object {
        const val PREFIX = "torque_"
        val drawableRegex = Regex("res/drawable/(?<name>.+)\\.[a-z]+")
    }

    // NumberFormat не потокобезопасен, а значения приходят из потока опроса: у каждого элемента
    // свои экземпляры, иначе параллельное форматирование даёт битые числа.
    private val twoPlaces: NumberFormat = NumberFormat.getNumberInstance().apply {
        maximumFractionDigits = 2
        minimumFractionDigits = 0
        isGroupingUsed = true
        roundingMode = BigDecimal.ROUND_HALF_UP
    }
    private val intPlaces: NumberFormat = NumberFormat.getIntegerInstance().apply {
        isGroupingUsed = true
    }

    var pid: String? = null
        get() {
            return if (display.disabled) null else field
        }
    @Volatile var minValue: Double = Double.POSITIVE_INFINITY
    @Volatile var maxValue: Double = Double.NEGATIVE_INFINITY
    private var expression: Expression? = null
    @Volatile var lastDataStr: String = "-"
    var refreshTimer: ScheduledFuture<*>? = null
    @Volatile var hasReceivedNonZero = false
    var currentAlarm = MutableLiveData<Coloring?>()

    var notifyUpdate: ((GaugeData) -> Unit)? = null
        set(value) {
            field = value
            value?.let { it(this) }
        }

    @Volatile var lastData: Double = 0.0
        set(value) {
            val converted = convertValue(value)
            field = converted.first
            lastDataStr = converted.second
            if (field > maxValue) {
                maxValue = field
            }
            if (field < minValue) {
                minValue = field
            }
            updateAlarm(field)
        }

    private fun updateAlarm(field: Double) {
        if (!hasReceivedNonZero) {
            return
        }
        val newValue = display.alarmsList.firstOrNull {
            when (it.operation) {
                Operation.GT -> field > it.value
                Operation.GTE -> field >= it.value
                Operation.EQ -> field == it.value
                Operation.LT -> field < it.value
                Operation.LTE -> field <= it.value
                else -> false
            }
        }
        if (currentAlarm.value?.color != newValue?.color) {
            currentAlarm.postValue(newValue)
        }
    }


    init {
        val value = display.pid
        if (value.startsWith(PREFIX)) {
            // В настройках 0.9.0–0.9.2 PID сохранён с индексом Torque («torque_0c,0»).
            // Без обрезки хвоста id не находится, и прибор навсегда остаётся с нулём.
            pid = value.substring(PREFIX.length).substringBefore(',')
        }
    }

    private fun convertValue(value: Double): Pair<Double, String> {
        val numberFormatter = if (display.wholeNumbers) intPlaces else twoPlaces
        if (!display.enableScript || display.customScript == "") {
            return Pair(value, try{
                numberFormatter.format(value)
            } catch (ex: IllegalArgumentException) {
                Timber.e("Exception formatting unconverted value $value", ex)
                value.toString()
            })
        }
        if (expression == null) {
            val strExp = display.customScript.replace("[x×]".toRegex(), "*")
            Timber.i("Attempting to make expression: $strExp")
            expression = Expression(strExp)
        }
        return try {
            val result = expression!!.with("a", value).evaluate()
            val asString = if (result.dataType == EvaluationValue.DataType.STRING) {
                result.stringValue
            } else {
                numberFormatter.format(result.numberValue)
            }
            Pair(result.numberValue.toDouble(), asString)
        } catch (ex: Exception) {
            when(ex) {
                is BaseException, is NoSuchElementException, is NumberFormatException -> {
                    Timber.e("Unable to parse", ex)
                    ex.printStackTrace()
                    Pair(0.0, "Error")
                }
                else -> throw ex
            }
        }
    }

    fun getDrawableName(): String? {
        val match = drawableRegex.matchEntire(display.icon)
        if (match != null) {
            return match.groups["name"]!!.value
        }
        return display.icon
    }

    fun sendNotifyUpdate() {
        if (notifyUpdate == null) {
            Timber.e("Cannot update, notifyUpdate is null")
        } else {
            notifyUpdate?.let {
                it(this)
            }
        }
    }

    fun stopRefreshing(isDestroying: Boolean = false) {
        refreshTimer?.cancel(true)
        refreshTimer = null
        if (isDestroying) {
            notifyUpdate = null
        }
    }

}