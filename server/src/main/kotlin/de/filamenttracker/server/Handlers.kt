package de.filamenttracker.server

import com.amazonaws.services.lambda.runtime.Context
import com.amazonaws.services.lambda.runtime.RequestStreamHandler
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jwt.SignedJWT
import de.filamenttracker.data.ACCESS_HEADER
import de.filamenttracker.data.ShopDataException
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit

class AccessTokens(private val issuer: String, private val client: String, private val keys: () -> JWKSet) {
    fun subject(raw: String): String {
        try {
            val token = SignedJWT.parse(raw)
            require(token.header.algorithm == JWSAlgorithm.RS256)
            val kid = requireNotNull(token.header.keyID)
            val key = keys().getKeyByKeyId(kid) as RSAKey
            require(token.verify(RSASSAVerifier(key)))
            val c = token.jwtClaimsSet
            require(c.issuer == issuer && c.getStringClaim("client_id") == client)
            require(c.getStringClaim("token_use") == "access" && c.expirationTime.time > System.currentTimeMillis())
            return c.subject.also { require(identifier.matches(it)) }
        } catch (_: Exception) {
            throw Rejected(401)
        }
    }
}

private class KeyCache(private val issuer: String) {
    private val http = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).followRedirects(false).build()
    private var validUntil = 0L
    private var cached = JWKSet()
    fun load(): JWKSet {
        if (System.currentTimeMillis() >= validUntil) {
            http.newCall(Request.Builder().url("$issuer/.well-known/jwks.json").build()).execute().use {
                check(it.isSuccessful)
                cached = JWKSet.parse(it.body!!.string())
            }
            validUntil = System.currentTimeMillis() + 300_000
        }
        return cached
    }
}

class ApiHandler : RequestStreamHandler {
    private val api by lazy { Api(Dynamo()) }
    private val auth by lazy {
        val issuer = env("ISSUER")
        AccessTokens(issuer, env("CLIENT_ID"), KeyCache(issuer)::load)
    }
    override fun handleRequest(input: InputStream, output: OutputStream, context: Context) {
        val event = JsonParser.parseReader(input.reader()).asJsonObject
        val reply = respond(event, auth) { sub, method, path, body -> api.handle(sub, method, path, body) }
        output.write(json.toJson(reply).toByteArray())
    }

    internal fun respond(event: JsonObject, auth: AccessTokens, handle: (String, String, String, String) -> Any): Map<String, Any> {
        fun error(status: Int) = mapOf("statusCode" to status, "body" to "{}")
        return try {
            val headers = event.getAsJsonObject("headers")
            val token = headers?.get(ACCESS_HEADER)?.asString ?: throw Rejected(401)
            val sub = auth.subject(token)
            val method = event.getAsJsonObject("requestContext").getAsJsonObject("http")["method"].asString
            val path = event["rawPath"].asString
            val text = event["body"]?.takeUnless { it.isJsonNull }?.asString.orEmpty()
            if (text.length > 100_000) throw Rejected(413)
            val raw = if (event["isBase64Encoded"]?.asBoolean == true) String(Base64.getDecoder().decode(text)) else text
            val result = json.toJson(handle(sub, method, path, raw))
            val compress = headers["accept-encoding"]?.asString?.contains("gzip") == true && result.length > 512
            val responseHeaders = mutableMapOf("content-type" to "application/json", "cache-control" to "no-store")
            if (compress) responseHeaders["content-encoding"] = "gzip"
            mapOf("statusCode" to 200, "headers" to responseHeaders, "isBase64Encoded" to compress,
                "body" to if (compress) Base64.getEncoder().encodeToString(gzip(result.toByteArray())) else result)
        } catch (e: Rejected) {
            error(e.status)
        } catch (_: Conflict) {
            error(409)
        } catch (_: ShopDataException) {
            error(400)
        } catch (_: JsonParseException) {
            error(400)
        } catch (_: IllegalArgumentException) {
            error(400)
        } catch (e: Exception) {
            println("API error: ${e.javaClass.simpleName}")
            error(500)
        }
    }
}

class PollHandler : RequestStreamHandler {
    private val poller by lazy {
        val pause = env("PAUSE_MS").toLong().coerceIn(1000, 10000)
        Poller(Dynamo(), serverShop()::load, pause = { Thread.sleep(pause) })
    }

    override fun handleRequest(input: InputStream, output: OutputStream, context: Context) {
        val time = JsonParser.parseReader(input.reader()).asJsonObject["scheduledTime"].asString
        val result = poller.run(Instant.parse(time).toEpochMilli()) { context.remainingTimeInMillis }
        println(json.toJson(result))
    }
}

class DispatchHandler : RequestStreamHandler {
    private val dispatcher by lazy { Dispatcher(Dynamo(), Fcm()::send) }
    override fun handleRequest(input: InputStream, output: OutputStream, context: Context) {
        val result = dispatcher.run { context.remainingTimeInMillis }
        if (result != DispatchResult()) println(json.toJson(result))
    }
}
