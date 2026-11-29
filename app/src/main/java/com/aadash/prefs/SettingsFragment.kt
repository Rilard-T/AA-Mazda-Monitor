package com.aadash.prefs

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import androidx.lifecycle.lifecycleScope
import androidx.preference.SwitchPreferenceCompat
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SeekBarPreference
import com.aadash.datastore.UserPreference
import com.aadash.stats.NotiService
import com.aadash.stats.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Collections

class SettingsFragment : PreferenceFragmentCompat() {
    lateinit var numScreensPref: EditTextPreference
    lateinit var dashboardsCat: PreferenceCategory
    lateinit var backgroundPref: ImageListPreference
    lateinit var themePref: ImageListPreference
    lateinit var fontPref: ImageListPreference
    lateinit var centerGaugeLargePref: SwitchPreferenceCompat
    lateinit var minMaxBelowPref: SwitchPreferenceCompat
    lateinit var mediaBgPref: SwitchPreferenceCompat
    lateinit var opacityPref: SeekBarPreference
    lateinit var darkenArtPref: SeekBarPreference
    lateinit var blurArtPref: SeekBarPreference
    lateinit var showMusicPref: SwitchPreferenceCompat
    lateinit var gaugeScalePref: SeekBarPreference
    lateinit var valueScalePref: SeekBarPreference
    lateinit var labelScalePref: SeekBarPreference
    lateinit var showObdIndicatorPref: SwitchPreferenceCompat
    lateinit var ecoModePref: SwitchPreferenceCompat
    lateinit var hideHeaderPref: SwitchPreferenceCompat

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferenceManager.sharedPreferencesName = null
        dashboardsCat = findPreference("dashboardsCat")!!
        numScreensPref = findPreference("dashboardCount")!!
        backgroundPref = findPreference("selectedBackground")!!
        themePref = findPreference("selectedTheme")!!
        fontPref = findPreference("selectedFont")!!
        centerGaugeLargePref = findPreference("centerGaugeLarge")!!
        minMaxBelowPref = findPreference("minMaxBelow")!!
        mediaBgPref = findPreference("mediaBg")!!
        opacityPref = findPreference("gaugeOpacity")!!
        blurArtPref = findPreference("blurArtwork")!!
        darkenArtPref = findPreference("darkenArtwork")!!
        showMusicPref = findPreference("showMusic")!!
        gaugeScalePref = findPreference("gaugeScale")!!
        valueScalePref = findPreference("valueScale")!!
        labelScalePref = findPreference("labelScale")!!
        hideHeaderPref = findPreference("hideHeader")!!
        showObdIndicatorPref = findPreference("showObdIndicator")!!
        ecoModePref = findPreference("ecoMode")!!
        themePref.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        fontPref.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        backgroundPref.summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        numScreensPref.summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
        numScreensPref.setOnPreferenceChangeListener { _, newValue ->
            val intVal = (newValue as? String)?.toIntOrNull() ?: return@setOnPreferenceChangeListener false
            if (intVal in 1..10) {
                lifecycleScope.launch {
                    requireContext().dataStore.updateData { currentSettings ->
                        var bldr = currentSettings.toBuilder()
                        if (bldr.screensCount > intVal) {
                            val keeping = bldr.screensList.subList(0, intVal)
                            bldr = bldr.clearScreens().addAllScreens(keeping)
                        } else if (currentSettings.screensCount < intVal) {
                            val newItms = Collections.nCopies(
                                intVal - currentSettings.screensCount,
                                UserPreferenceSerializer.defaultScreen.build()
                            )
                            bldr = bldr.addAllScreens(newItms.toMutableList())
                            Timber.i("${newItms.size} added, ${intVal} specified")
                        }
                        return@updateData bldr.build()
                    }
                }
                return@setOnPreferenceChangeListener true
            }
            return@setOnPreferenceChangeListener false
        }

        themePref.setOnPreferenceChangeListener {
            _, newValue ->
            updateDatastorePref {
                it.setSelectedTheme(newValue as String)
            }
            return@setOnPreferenceChangeListener true
        }
        fontPref.setOnPreferenceChangeListener {
                preference, newValue ->
            updateDatastorePref {
                it.setSelectedFont(newValue as String)
            }
            Timber.i("Setting font $newValue")
            return@setOnPreferenceChangeListener true
        }
        backgroundPref.setOnPreferenceChangeListener {
                preference, newValue ->
            updateDatastorePref {
                it.setSelectedBackground(newValue as String)
            }
            return@setOnPreferenceChangeListener true
        }
        centerGaugeLargePref.setOnPreferenceChangeListener {
                preference, newValue ->
            updateDatastorePref {
                it.setCenterGaugeLarge(newValue as Boolean)
            }
            return@setOnPreferenceChangeListener true
        }
        minMaxBelowPref.setOnPreferenceChangeListener { preference, newValue ->
            updateDatastorePref {
                it.setMinMaxBelow(newValue as Boolean)
            }
            return@setOnPreferenceChangeListener true
        }
        mediaBgPref.setOnPreferenceChangeListener { preference, newValue ->
            updateDatastorePref {
                if (newValue as Boolean && !NotiService.isNotificationAccessEnabled(requireContext())) {
                    startActivity(
                        Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").apply {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                putExtra(
                                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                    NotiService::class.java.canonicalName
                                )
                            }
                        }
                    )
                }
                it.setAlbumArt(newValue)
            }
            return@setOnPreferenceChangeListener true
        }
        opacityPref.setOnPreferenceChangeListener { preference, newValue ->
            updateDatastorePref {
                it.setOpacity(newValue as Int)
            }
            return@setOnPreferenceChangeListener true
        }
        darkenArtPref.setOnPreferenceChangeListener { preference, newValue ->
            updateDatastorePref {
                it.setDarkenArt(newValue as Int)
            }
            return@setOnPreferenceChangeListener true
        }
        blurArtPref.setOnPreferenceChangeListener { preference, newValue ->
            updateDatastorePref {
                it.setBlurArt(newValue as Int)
            }
            return@setOnPreferenceChangeListener true
        }
        gaugeScalePref.setOnPreferenceChangeListener { _, newValue ->
            updateDatastorePref { it.setGaugeScale(newValue as Int) }
            return@setOnPreferenceChangeListener true
        }
        valueScalePref.setOnPreferenceChangeListener { _, newValue ->
            updateDatastorePref { it.setValueScale(newValue as Int) }
            return@setOnPreferenceChangeListener true
        }
        labelScalePref.setOnPreferenceChangeListener { _, newValue ->
            updateDatastorePref { it.setLabelScale(newValue as Int) }
            return@setOnPreferenceChangeListener true
        }
        hideHeaderPref.setOnPreferenceChangeListener { _, newValue ->
            updateDatastorePref { it.setHideHeader(newValue as Boolean) }
            return@setOnPreferenceChangeListener true
        }
        showObdIndicatorPref.setOnPreferenceChangeListener { _, newValue ->
            updateDatastorePref { it.setHideObdIndicator(!(newValue as Boolean)) }
            return@setOnPreferenceChangeListener true
        }
        ecoModePref.setOnPreferenceChangeListener { _, newValue ->
            updateDatastorePref { it.setEcoMode(newValue as Boolean) }
            return@setOnPreferenceChangeListener true
        }
        showMusicPref.setOnPreferenceChangeListener { _, newValue ->
            val enabled = newValue as Boolean
            if (enabled && !NotiService.isNotificationAccessEnabled(requireContext())) {
                startActivity(
                    Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            putExtra(
                                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                NotiService::class.java.canonicalName
                            )
                        }
                    }
                )
            }
            updateDatastorePref { it.setShowMusic(enabled) }
            return@setOnPreferenceChangeListener true
        }
        blurArtPref.isVisible = Build.VERSION.SDK_INT >= 31

        // Новые секции: навигация по настройкам
        findPreference<Preference>("open_obd_settings")?.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), com.aadash.obd.ObdSettingsActivity::class.java))
            true
        }
        findPreference<Preference>("backup_restore")?.setOnPreferenceClickListener {
            (requireActivity() as SettingsActivity).backupRestore()
            true
        }
        findPreference<Preference>("open_experimental")?.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), com.aadash.obd.ObdExperimentalActivity::class.java))
            true
        }
        findPreference<Preference>("credits")?.setOnPreferenceClickListener {
            (requireActivity() as SettingsActivity).openCredits()
            true
        }
        findPreference<Preference>("report_error")?.setOnPreferenceClickListener {
            (requireActivity() as SettingsActivity).logsToClipboard()
            true
        }
        findPreference<Preference>("force_update")?.setOnPreferenceClickListener {
            (requireActivity() as SettingsActivity).forceUpdate()
            true
        }
        findPreference<Preference>("install_apk")?.setOnPreferenceClickListener {
            (requireActivity() as SettingsActivity).installApk()
            true
        }
        findPreference<Preference>("exit_app")?.setOnPreferenceClickListener {
            (requireActivity() as SettingsActivity).exitApp()
            true
        }

        numScreensPref.setOnBindEditTextListener {
            it.inputType = InputType.TYPE_CLASS_NUMBER
        }

        lifecycleScope.launch {
            requireContext().dataStore.data.collect {
                themePref.value = it.selectedTheme
                fontPref.value = it.selectedFont
                backgroundPref.value = it.selectedBackground
                centerGaugeLargePref.isChecked = it.centerGaugeLarge
                minMaxBelowPref.isChecked = it.minMaxBelow
                mediaBgPref.isChecked =
                    it.albumArt && NotiService.isNotificationAccessEnabled(requireContext())
                opacityPref.value = if (it.opacity == 0) 100 else it.opacity
                blurArtPref.value = it.blurArt
                darkenArtPref.value = it.darkenArt
                showMusicPref.isChecked = it.showMusic
                gaugeScalePref.value = if (it.gaugeScale == 0) 100 else it.gaugeScale
                valueScalePref.value = if (it.valueScale == 0) 100 else it.valueScale
                labelScalePref.value = if (it.labelScale == 0) 100 else it.labelScale
                hideHeaderPref.isChecked = it.hideHeader
                showObdIndicatorPref.isChecked = !it.hideObdIndicator
                ecoModePref.isChecked = it.ecoMode
            }
        }
        lifecycleScope.launch {
            requireContext().dataStore.data.distinctUntilChangedBy{
                it.screensList.map { it.title }
            }.collect { userPreference ->
                numScreensPref.text = userPreference.screensCount.toString()
                dashboardsCat.removeAll()
                userPreference.screensList.forEachIndexed {
                        i, screen ->
                    dashboardsCat.addPreference(Preference(requireContext()).also {
                        it.title = requireContext().getString(
                            R.string.pref_data_element_settings,
                             i + 1
                        )
                        it.key = "dashboard_$i"
                        it.fragment = SettingsDashboard::class.java.canonicalName
                        it.summary = screen.title
                    })
                }
            }
        }
    }

    private fun updateDatastorePref(updateBuilder: (obj: UserPreference.Builder) -> UserPreference.Builder) {
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            requireContext().dataStore.updateData { currentSettings ->
                updateBuilder(currentSettings.toBuilder()).build()
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.settings)
    }

    override fun onStart() {
        super.onStart()
        (requireActivity() as SettingsActivity).supportActionBar!!.subtitle = null
        updateRegenStats()
    }

    private fun updateRegenStats() {
        val pref = findPreference<Preference>("regen_stats") ?: return
        val obdPrefs = requireContext().getSharedPreferences("obd_bridge", android.content.Context.MODE_PRIVATE)
        val s = com.aadash.obd.RegenTracker.get(obdPrefs).summary()
        if (s.count == 0 && s.avgKm == null) {
            pref.summary = getString(R.string.regen_stats_empty)
            return
        }
        val avgKm = s.avgKm?.let { "${Math.round(it)} km" } ?: "—"
        val avgSoot = s.avgSoot?.let { String.format(java.util.Locale.US, "%.2f g/l", it) } ?: "—"
        val rem = s.remainingKm?.let { "~${Math.round(it)} km" } ?: "—"
        pref.summary = getString(R.string.regen_stats_fmt, s.count, avgKm, avgSoot, rem)
    }
}