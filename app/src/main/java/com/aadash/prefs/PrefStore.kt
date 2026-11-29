package com.aadash.prefs

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.Serializer
import androidx.datastore.dataStore
import androidx.datastore.preferences.protobuf.InvalidProtocolBufferException
import com.aadash.datastore.Display
import com.aadash.datastore.Screen
import com.aadash.datastore.UserPreference
import com.google.protobuf.TextFormat
import timber.log.Timber
import java.io.InputStream
import java.io.OutputStream


const val DEFAULT_SETTINGS = """
screens {
  gauges {
    pid: "torque_0c"
    showLabel: true
    label: "RPM"
    icon: "ic_cylinder"
    maxValue: 6000
    unit: "rpm"
    wholeNumbers: true
    ticksActive: true
    chartColor: -12734743
    disabled: false
  }
  gauges {
    pid: "torque_0d"
    showLabel: true
    label: "Speed"
    icon: "ic_barometer"
    maxValue: 220
    unit: "km/h"
    highVisActive: true
    ticksActive: true
    chartColor: -5314243
    disabled: false
  }
  gauges {
    pid: "torque_05"
    showLabel: true
    label: "Coolant"
    icon: "ic_coolant"
    minValue: 40
    maxValue: 120
    unit: "°C"
    ticksActive: true
    chartColor: -1476547
    disabled: false
  }
  displays {}
  displays {}
  displays {}
  displays {}
}
selectedTheme: "Electro Vehicle"
selectedFont: "ev"
selectedBackground: "background_incar_ev"
centerGaugeLarge: true
"""

object UserPreferenceSerializer : Serializer<UserPreference> {
    val defaultGauge = Display.newBuilder()
        .setShowLabel(true)
    val defaultDisplay = Display.newBuilder()
    val defaultScreen = Screen.newBuilder()
        .addGauges(defaultGauge)
        .addGauges(defaultGauge)
        .addGauges(defaultGauge)
        .addDisplays(defaultDisplay)
        .addDisplays(defaultDisplay)
        .addDisplays(defaultDisplay)
        .addDisplays(defaultDisplay)

    override var defaultValue: UserPreference

    init {
        defaultValue = try {
            TextFormat.parse(
                DEFAULT_SETTINGS,
                UserPreference::class.java
            )
        } catch (e: Exception) {
            Timber.e("Failed to load defaults", e)
            UserPreference.newBuilder().addScreens(defaultScreen).build()
        }
    }

    override suspend fun readFrom(input: InputStream): UserPreference {
        try {
            return UserPreference.parseFrom(input)
        } catch (exception: InvalidProtocolBufferException) {
            throw CorruptionException("Cannot read proto.", exception)
        } catch (e: java.io.IOException) {
            e.printStackTrace()
            throw e
        }
    }

    override suspend fun writeTo(t: UserPreference, output: OutputStream) = t.writeTo(output)

}


val Context.dataStore: DataStore<UserPreference> by dataStore(
    fileName = "user_prefs.pb",
    serializer = UserPreferenceSerializer
)

