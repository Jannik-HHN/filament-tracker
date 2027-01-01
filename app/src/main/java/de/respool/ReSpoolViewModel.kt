package de.respool

import android.app.Application
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.respool.data.Change
import de.respool.data.GroupEdit
import de.respool.data.ShopDataException
import de.respool.data.ShopUrls
import de.respool.data.ShopVariant
import de.respool.data.Swatch
import de.respool.data.Watch
import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.atomic.AtomicBoolean

class ReSpoolViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ReSpoolApplication
    val cloud = app.cloud
    val busy = MutableStateFlow(false)
    val proposal = MutableStateFlow<String?>(null)
    private val syncing = AtomicBoolean()
    val watches = app.store.watches
    val groups = app.store.groups
    val wifiOnly = app.networkSettings.wifiOnly
    private val mutableSavingNetwork = MutableStateFlow(false)
    val savingNetwork = mutableSavingNetwork.asStateFlow()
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
        if (cloud.signedIn.value) databaseAction { app.store.reload() }
    }

    fun load(input: String) {
        if (!cloud.signedIn.value || mutableLoading.value) return
        proposal.value = null
        mutableLoading.value = true
        mutableError.value = null
        mutableVariants.value = emptyList()
        viewModelScope.launch {
            try {
                mutableVariants.value = withContext(Dispatchers.IO) {
                    val slug = ShopUrls.slug(input)
                    if (cloud.families.value.none { it.slug == slug && it.enabled }) {
                        proposal.value = slug
                        emptyList()
                    } else cloud.load(slug)
                }
                loadSwatches(mutableVariants.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure(e)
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
        val colors = variants.mapNotNull { v -> v.colorUrl?.let(known::get)?.let { v.id to it } }.toMap()
        val current = watches.value.associateBy { it.id }
        val edits = variants.filter { (it.id in selected) != (current[it.id]?.enabled == true) }
            .map { Change(it.slug, it.id, it.id in selected) }
        cloud.update(edits)
        app.store.setSwatches(colors)
        refresh()
        withContext(Dispatchers.Main) { done() }
    }

    fun toggle(watch: Watch, enabled: Boolean) = databaseAction {
        if (!enabled) cloud.mute(watch.id)
        cloud.update(listOf(Change(watch.slug, watch.id, enabled)))
        if (enabled) refresh()
    }

    fun editGroup(edit: GroupEdit, muteSingles: Boolean = false, done: () -> Unit = {},
                  failed: () -> Unit = {}) = databaseAction(failed) {
        val members = if (muteSingles) edit.group?.members.orEmpty() else emptySet()
        val pauses = watches.value.filter { it.enabled && it.id in members }.map { Change(it.slug, it.id, false) }
        cloud.update(pauses, edit)
        withContext(Dispatchers.Main) { done() }
    }

    fun remove(watch: Watch) = databaseAction {
        val group = groups.value.firstOrNull { watch.id in it.members }
        if (group != null) throw IOException("Entferne das Filament zuerst aus der Gruppe „${group.name}“.")
        cloud.update(listOf(Change(watch.slug, watch.id, null)))
    }

    fun login(intent: Intent) = databaseAction {
        busy.value = true
        try {
            cloud.login(intent)
            refresh()
        } finally { busy.value = false }
    }

    fun logout() = databaseAction {
        busy.value = true
        try {
            cloud.logout()
            swatchJob?.cancel()
            proposal.value = null
            mutableVariants.value = emptyList()
            mutableSwatches.value = emptyMap()
        } finally { busy.value = false }
    }

    fun suggest(slug: String) = databaseAction {
        cloud.suggest(slug)
        proposal.value = null
        mutableError.value = "Freigabe für $slug angefragt."
    }

    fun showHistory(id: String, visible: Boolean) = databaseAction {
        app.store.showHistory(id, visible)
    }

    fun refresh() {
        if (cloud.signedIn.value && syncing.compareAndSet(false, true)) {
            databaseAction {
                try { cloud.sync() } finally { syncing.set(false) }
            }
        }
    }

    private fun failure(e: Exception) {
        mutableError.value = when (e) {
            is CloudFailure, is WifiRequiredException, is ShopDataException -> e.message
            is IOException -> if (e.javaClass == IOException::class.java) e.message
                else "Keine Verbindung. Der letzte gespeicherte Stand bleibt sichtbar."
            else -> "Synchronisierung fehlgeschlagen. Bitte erneut anmelden."
        }
    }

    fun setWifiOnly(enabled: Boolean) {
        if (mutableSavingNetwork.value) return
        mutableSavingNetwork.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                app.networkSettings.setWifiOnly(enabled)
                app.swatches.cancel()
                cloud.cancelRequests()
                refresh()
            } catch (e: IOException) {
                Log.e("ReSpool", "Netzwerkeinstellung konnte nicht gespeichert werden.", e)
                mutableError.value = e.localizedMessage
            } finally {
                mutableSavingNetwork.value = false
            }
        }
    }

    fun clearError() { mutableError.value = null }

    private fun databaseAction(failed: () -> Unit = {}, action: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                action()
            } catch (e: SQLiteException) {
                Log.e("ReSpool", "Lokale Daten konnten nicht gespeichert oder gelesen werden.", e)
                mutableError.value = "Datenbankfehler: ${e.localizedMessage}"
                withContext(Dispatchers.Main) { failed() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure(e)
                withContext(Dispatchers.Main) { failed() }
            }
        }
    }
}
