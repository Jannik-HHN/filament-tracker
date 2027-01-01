@file:OptIn(aws.smithy.kotlin.runtime.InternalApi::class, aws.smithy.kotlin.runtime.ExperimentalApi::class)

package de.respool

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import aws.smithy.kotlin.runtime.auth.awscredentials.Credentials
import aws.smithy.kotlin.runtime.auth.awssigning.AwsSignedBodyHeader
import aws.smithy.kotlin.runtime.auth.awssigning.AwsSigningConfig
import aws.smithy.kotlin.runtime.auth.awssigning.DefaultAwsSigner
import aws.smithy.kotlin.runtime.http.HttpBody
import aws.smithy.kotlin.runtime.http.HttpMethod
import aws.smithy.kotlin.runtime.http.request.HttpRequest
import aws.smithy.kotlin.runtime.net.url.Url
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import de.respool.data.*
import kotlinx.coroutines.suspendCancellableCoroutine
import net.openid.appauth.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CloudConfig(
    val region: String, val url: String, val login: String, val pool: String,
    val identityPool: String, val clientId: String,
) {
    companion object {
        fun read(context: Context): CloudConfig =
            context.assets.open("cloud.json").bufferedReader().use {
                Gson().fromJson(it, CloudConfig::class.java)
            }
    }
}

private class SessionVault(context: Context) {
    private val prefs = context.getSharedPreferences("cloud-auth", Context.MODE_PRIVATE)
    private val alias = "respool-session"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    fun save(state: AuthState) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = cipher.iv + cipher.doFinal(state.jsonSerializeString().toByteArray())
        check(prefs.edit().putString("auth", Base64.encodeToString(data, Base64.NO_WRAP)).commit())
    }

    fun read(): AuthState? {
        val data = Base64.decode(prefs.getString("auth", null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        return AuthState.jsonDeserialize(String(cipher.doFinal(data, 12, data.size - 12)))
    }
    fun clear() { check(prefs.edit().clear().commit()) }
}

class CloudFailure(val status: Int) : IOException(when (status) {
    401 -> "Sitzung abgelaufen. Bitte erneut anmelden."
    403 -> "Zugriff verweigert oder Familie nicht freigegeben."
    409 -> "Die Auswahl wurde geändert. Bitte aktualisieren und erneut versuchen."
    503 -> "Für diese Familie liegt noch keine aktuelle Messung vor."
    else -> "Serveranfrage fehlgeschlagen (HTTP $status)."
})

internal suspend fun sign(urlString: String, verb: String, bytes: ByteArray?, token: String,
                          signingRegion: String, temporary: Credentials): Request {
    val request = HttpRequest {
        method = HttpMethod.valueOf(verb)
        url.copyFrom(Url.parse(urlString))
        headers.append(ACCESS_HEADER, token)
        if (bytes != null) {
            headers.append("Content-Type", "application/json")
            body = HttpBody.fromBytes(bytes)
        }
    }
    val signed = DefaultAwsSigner.sign(request, AwsSigningConfig {
        service = "lambda"
        region = signingRegion
        credentials = temporary
        signedBodyHeader = AwsSignedBodyHeader.X_AMZ_CONTENT_SHA256
        logRequest = false
    }).output
    val builder = Request.Builder().url(urlString).method(verb, bytes?.toRequestBody("application/json".toMediaType()))
    signed.headers.entries().forEach { (name, values) -> builder.header(name, values.joinToString(",")) }
    return builder.build()
}

interface CloudApi {
    fun login(): Intent
    suspend fun exchange(intent: Intent, owner: String?): String
    fun clear()
    fun cancel()
    suspend fun catalog(): Catalog
    suspend fun load(slug: String): Variants
    suspend fun selection(): Selection
    suspend fun modify(changes: Changes): Selection
    suspend fun page(request: SyncRequest): SyncPage
    suspend fun suggest(slug: String)
    suspend fun device(id: String, registration: Registration?)
}

class CloudClient(private val context: Context, private val config: CloudConfig, private val policy: WifiNetworkPolicy) : CloudApi {
    private val vault = SessionVault(context)
    private val service by lazy { AuthorizationService(context) }
    private val json = Gson()
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).followRedirects(false).build()
    private var credentials: Credentials? = null
    private var expiry = 0L
    private var state: AuthState? = null

    override fun login(): Intent {
        val endpoints = AuthorizationServiceConfiguration(Uri.parse("${config.login}/oauth2/authorize"),
            Uri.parse("${config.login}/oauth2/token"))
        val request = AuthorizationRequest.Builder(endpoints, config.clientId, ResponseTypeValues.CODE,
            Uri.parse("${context.packageName}://callback")).setScope("openid email").setPrompt("login").build()
        return service.getAuthorizationRequestIntent(request)
    }

    override suspend fun exchange(intent: Intent, owner: String?): String {
        val response = AuthorizationResponse.fromIntent(intent) ?: throw CloudFailure(401)
        val tokens = suspendCancellableCoroutine<TokenResponse> { cont ->
            service.performTokenRequest(response.createTokenExchangeRequest()) { result, _ ->
                if (result == null) cont.resumeWithException(CloudFailure(401)) else cont.resume(result)
            }
        }
        val auth = AuthState(response, tokens, null)
        // Authenticate the new session before replacing an existing account's vault or cache.
        val old = state
        credentials = null
        state = auth
        try {
            val sub = JsonParser.parseString(request("GET", "/me")).asJsonObject["sub"].asString
            if (owner != null && owner != sub)
                throw IOException("Bitte zuerst mit dem bisherigen Konto anmelden und abmelden.")
            vault.save(auth)
            return sub
        } catch (e: Exception) {
            state = old
            credentials = null
            throw e
        }
    }

    override fun clear() {
        vault.clear()
        credentials = null
        state = null
    }

    override fun cancel() = http.dispatcher.cancelAll()

    private suspend fun session(): AuthState {
        val auth = state ?: vault.read()?.also { state = it } ?: throw CloudFailure(401)
        if (auth.needsTokenRefresh) {
            suspendCancellableCoroutine<Unit> { cont ->
                auth.performActionWithFreshTokens(service) { access, _, error ->
                    if (error != null || access == null) cont.resumeWithException(CloudFailure(401))
                    else cont.resume(Unit)
                }
            }
            vault.save(auth)
        }
        return auth
    }

    private fun execute(request: Request): String = policy.clientForRequest(http).newCall(request).execute().use {
        if (!it.isSuccessful) throw CloudFailure(it.code)
        it.body!!.string()
    }

    private fun identity(idToken: String): Credentials {
        credentials?.takeIf { expiry > System.currentTimeMillis() + 120_000 }?.let { return it }
        val logins = mapOf("cognito-idp.${config.region}.amazonaws.com/${config.pool}" to idToken)
        fun rpc(action: String, field: String, value: String): JsonObject {
            val payload = json.toJson(mapOf(field to value, "Logins" to logins))
            val req = Request.Builder().url("https://cognito-identity.${config.region}.amazonaws.com/")
                .header("X-Amz-Target", "AWSCognitoIdentityService.$action")
                .post(payload.toRequestBody("application/x-amz-json-1.1".toMediaType())).build()
            return JsonParser.parseString(execute(req)).asJsonObject
        }
        val id = rpc("GetId", "IdentityPoolId", config.identityPool)["IdentityId"].asString
        val data = rpc("GetCredentialsForIdentity", "IdentityId", id).getAsJsonObject("Credentials")
        expiry = data["Expiration"].asLong * 1000
        return Credentials(data["AccessKeyId"].asString, data["SecretKey"].asString, data["SessionToken"].asString)
            .also { credentials = it }
    }

    private suspend fun request(verb: String, path: String, body: Any? = null): String {
        val auth = session()
        val tmp = identity(auth.idToken ?: throw CloudFailure(401))
        val req = sign(config.url.trimEnd('/') + API + path, verb, body?.let { json.toJson(it).toByteArray() },
            auth.accessToken ?: throw CloudFailure(401), config.region, tmp)
        return execute(req)
    }

    override suspend fun catalog(): Catalog = json.fromJson(request("GET", "/catalog"), Catalog::class.java)
    override suspend fun load(slug: String): Variants = json.fromJson(request("GET", "/catalog/$slug"), Variants::class.java)
    override suspend fun selection(): Selection = json.fromJson(request("GET", "/me/subscriptions"), Selection::class.java)
    override suspend fun modify(changes: Changes): Selection =
        json.fromJson(request("PUT", "/me/subscriptions", changes), Selection::class.java)
    override suspend fun page(request: SyncRequest): SyncPage =
        json.fromJson(request("POST", "/me/sync", request), SyncPage::class.java)

    override suspend fun suggest(slug: String) {
        request("POST", "/family-requests", Proposal(slug))
    }

    override suspend fun device(id: String, registration: Registration?) {
        request(if (registration == null) "DELETE" else "PUT", "/me/devices/$id", registration)
    }
}
