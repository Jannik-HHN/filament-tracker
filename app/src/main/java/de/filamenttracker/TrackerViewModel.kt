package de.filamenttracker

import android.app.Application
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.filamenttracker.data.ShopVariant
import de.filamenttracker.data.Swatch
import de.filamenttracker.data.Watch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException

class TrackerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TrackerApplication
    val watches = app.store.watches
    val checking = app.engine.checking
    val wifiOnly = app.networkSettings.wifiOnly
    private val mutableSavingNetwork = MutableStateFlow(false)
    val savingNetwork = mutableSavingNetwork.asStateFlow()
    val intervalMinutes = app.scheduleSettings.intervalMinutes
    private val mutableSavingInterval = MutableStateFlow(false)
    val savingInterval = mutableSavingInterval.asStateFlow()
    private val mutableVariants = MutableStateFlow<List<ShopVariant>>(emptyList())
    val variants = mutableVariants.asStateFlow()
    private val mutableLoading = MutableStateFlow(false)
    val loading = mutableLoading.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()
    /** Keyed by color image URL; filled in the background after variants are shown. */
    private val mutableSwatches = MutableStateFlow<Map<String, Swatch>>(emptyMap())
    val swatches = mutableSwatches.asStateFlow()
    private var swatchJob: Job? = null

    init {
        databaseAction {
            app.store.reload()
            app.schedulePeriodic()
        }
    }

    fun load(input: String) {
        if (mutableLoading.value) return
        mutableLoading.value = true
        mutableError.value = null
        mutableVariants.value = emptyList()
        viewModelScope.launch {
            try {
                mutableVariants.value = withContext(Dispatchers.IO) { app.shop.load(input) }
                loadSwatches(mutableVariants.value)
            } catch (e: IOException) {
                Log.w("FilamentTracker", "Varianten konnten nicht geladen werden.", e)
                mutableError.value = e.localizedMessage ?: "Shop konnte nicht geladen werden."
            } finally {
                mutableLoading.value = false
            }
        }
    }

    private fun loadSwatches(variants: List<ShopVariant>) {
        swatchJob?.cancel()
        val urls = variants.mapNotNull { it.colorUrl }.distinct().filter { it !in mutableSwatches.value }
        if (urls.isEmpty()) return
        val permits = Semaphore(4)
        swatchJob = viewModelScope.launch(Dispatchers.IO) {
            urls.forEach { url ->
                launch {
                    permits.withPermit {
                        app.swatches.load(url)?.let { swatch -> mutableSwatches.update { it + (url to swatch) } }
                    }
                }
            }
        }
    }

    fun select(selected: Set<String>, done: () -> Unit, failed: () -> Unit) = databaseAction(failed) {
        val variants = mutableVariants.value
        val known = mutableSwatches.value
        app.store.select(variants, selected,
            variants.mapNotNull { variant -> variant.colorUrl?.let(known::get)?.let { variant.id to it } }.toMap())
        variants.filter { it.id !in selected }.forEach { StockNotifications(app).cancel(it.id) }
        app.schedulePeriodic()
        refresh()
        withContext(Dispatchers.Main) { done() }
    }

    fun toggle(watch: Watch, enabled: Boolean) = databaseAction {
        app.store.setEnabled(watch.id, enabled)
        app.schedulePeriodic()
        if (enabled) refresh() else StockNotifications(app).cancel(watch.id)
    }

    fun remove(watch: Watch) = databaseAction {
        app.store.remove(watch.id)
        StockNotifications(app).cancel(watch.id)
        app.schedulePeriodic()
    }

    fun refresh() = TrackingScheduler.now(app, wifiOnly.value)

    fun setWifiOnly(enabled: Boolean) {
        if (mutableSavingNetwork.value) return
        mutableSavingNetwork.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                app.shop.updateNetworkPolicy { app.networkSettings.setWifiOnly(enabled) }
                app.schedulePeriodic()
                TrackingScheduler.now(app, enabled, replace = true)
            } catch (e: IOException) {
                Log.e("FilamentTracker", "Netzwerkeinstellung konnte nicht gespeichert werden.", e)
                mutableError.value = e.localizedMessage
            } finally {
                mutableSavingNetwork.value = false
            }
        }
    }

    fun setIntervalMinutes(minutes: Int) {
        if (mutableSavingInterval.value || minutes == intervalMinutes.value) return
        mutableSavingInterval.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                app.scheduleSettings.setIntervalMinutes(minutes)
                app.schedulePeriodic()
            } catch (e: IOException) {
                Log.e("FilamentTracker", "Prüfintervall konnte nicht gespeichert werden.", e)
                mutableError.value = e.localizedMessage
            } finally {
                mutableSavingInterval.value = false
            }
        }
    }
    fun clearError() { mutableError.value = null }

    private fun databaseAction(failed: () -> Unit = {}, action: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                action()
            } catch (e: SQLiteException) {
                Log.e("FilamentTracker", "Lokale Daten konnten nicht gespeichert oder gelesen werden.", e)
                mutableError.value = "Datenbankfehler: ${e.localizedMessage}"
                withContext(Dispatchers.Main) { failed() }
            }
        }
    }
}
