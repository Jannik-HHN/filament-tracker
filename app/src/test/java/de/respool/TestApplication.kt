package de.respool

import android.content.Intent
import de.respool.data.*

open class TestApplication : ReSpoolApplication() {
    val server = TestApi()
    override fun createClient() = server
}

class SignedInApplication : TestApplication() {
    override fun onCreate() {
        getSharedPreferences("cloud", MODE_PRIVATE).edit()
            .putString("account", "user").putString("installation", "phone").putString("binding", "session").commit()
        super.onCreate()
    }
}

// Simulate the account API so UI tests exercise the production sync and update paths.
class TestApi : CloudApi {
    var account = Selection()
    var variants = listOf(
        ShopVariant("123", "pla-matte", "PLA Matte", "Blau", false, 0),
        ShopVariant("456", "pla-palette", "PLA Palette", "Rot", true, 1)
    )
    var observations = emptyList<Observation>()
    var modifications = 0
    var catalogRequests = 0
    var offline = false
    var unregistered = false

    override fun login() = Intent()
    override suspend fun exchange(intent: Intent, owner: String?) = "user"
    override fun clear() = Unit
    override fun cancel() = Unit
    override suspend fun device(id: String, registration: Registration?) {
        if (registration == null) unregistered = true
    }
    override suspend fun suggest(slug: String) = Unit
    override suspend fun catalog(): Catalog {
        catalogRequests++
        if (offline) throw java.io.IOException("Offline")
        return Catalog(variants.distinctBy { it.slug }.map { Family(it.slug, it.product, true) })
    }

    override suspend fun load(slug: String) = Variants(variants.filter { it.slug == slug })
    override suspend fun selection() = account
    override suspend fun modify(changes: Changes): Selection {
        modifications++
        if (offline) throw java.io.IOException("Offline")
        check(changes.revision == account.revision)
        val watches = account.watches.toMutableMap()
        for (change in changes.changes) {
            val enabled = change.enabled
            if (enabled == null) watches.remove(change.id)
            else watches[change.id] = variants.single { it.id == change.id }.subscription().copy(enabled = enabled)
        }
        val groups = account.groups.toMutableMap()
        changes.groupEdit?.let { edit ->
            if (edit.group == null) groups.remove(edit.id)
            else groups[edit.id] = requireNotNull(edit.group).copy(generation = changes.operation)
        }
        account = Selection(account.revision + 1, watches, changes.operation, groups)
        return account
    }

    override suspend fun page(request: SyncRequest): SyncPage {
        val now = System.currentTimeMillis()
        return SyncPage(now, account.revision, observations.lastOrNull()?.slot ?: 0L, null,
            observations.lastOrNull()?.time, true, observations.filter { it.slot > request.after })
    }
}

fun ShopVariant.subscription() = Subscription(slug, id, product, label, true, 0)
