package de.filamenttracker

import android.app.Application
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.filamenttracker.data.ShopVariant
import de.filamenttracker.data.Watch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class TrackerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TrackerApplication
    val watches = app.store.watches
    val checking = app.engine.checking
    private val mutableVariants = MutableStateFlow<List<ShopVariant>>(emptyList())
    val variants = mutableVariants.asStateFlow()
    private val mutableLoading = MutableStateFlow(false)
    val loading = mutableLoading.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error = mutableError.asStateFlow()

    init { databaseAction { app.store.reload() } }

    fun load(input: String) {
        if (mutableLoading.value) return
        mutableLoading.value = true
        mutableError.value = null
        mutableVariants.value = emptyList()
        viewModelScope.launch {
            try {
                mutableVariants.value = withContext(Dispatchers.IO) { app.shop.load(input) }
            } catch (e: IOException) {
                Log.w("FilamentTracker", "Varianten konnten nicht geladen werden.", e)
                mutableError.value = e.localizedMessage ?: "Shop konnte nicht geladen werden."
            } finally {
                mutableLoading.value = false
            }
        }
    }

    fun select(selected: Set<String>, done: () -> Unit, failed: () -> Unit) = databaseAction(failed) {
        val variants = mutableVariants.value
        app.store.select(variants, selected)
        variants.filter { it.id !in selected }.forEach { StockNotifications(app).cancel(it.id) }
        TrackingScheduler.now(app)
        withContext(Dispatchers.Main) { done() }
    }

    fun toggle(watch: Watch, enabled: Boolean) = databaseAction {
        app.store.setEnabled(watch.id, enabled)
        if (enabled) TrackingScheduler.now(app) else StockNotifications(app).cancel(watch.id)
    }

    fun remove(watch: Watch) = databaseAction {
        app.store.remove(watch.id)
        StockNotifications(app).cancel(watch.id)
    }

    fun refresh() = TrackingScheduler.now(app)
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
