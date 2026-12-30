package de.filamenttracker.server

import com.google.gson.Gson
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.*
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

val json = Gson()

fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also {
    GZIPOutputStream(it).use { stream -> stream.write(bytes) }
}.toByteArray()

data class Key(val pk: String, val sk: String)
data class Row(val key: Key, val version: Long, val data: ByteArray) {
    inline fun <reified T> read(): T = GZIPInputStream(data.inputStream()).bufferedReader().use {
        json.fromJson(it, T::class.java)
    }
}
data class Write(val key: Key, val expected: Long, val data: ByteArray?, val ttl: Long? = null)
fun put(key: Key, previous: Row?, value: Any, expiresMs: Long? = null) =
    Write(key, previous?.version ?: 0L, gzip(json.toJson(value).toByteArray()), expiresMs?.div(1000))
fun remove(row: Row) = Write(row.key, row.version, null)

class Conflict : RuntimeException()
data class Config(val slug: String, val name: String, val enabled: Boolean)
interface Database {
    fun configs(): List<Config>
    fun get(key: Key): Row?
    fun list(pk: String, from: String = "!", to: String = "~"): List<Row>
    fun commit(vararg writes: Write)
}

fun env(name: String): String = requireNotNull(System.getenv(name)) { "Missing $name" }

class Dynamo(
    private val table: String = env("TABLE"),
    private val client: DynamoDbClient = DynamoDbClient.builder()
        .httpClientBuilder(UrlConnectionHttpClient.builder())
        .overrideConfiguration { it.apiCallTimeout(Duration.ofSeconds(6)) }.build(),
) : Database {
    private fun keys(key: Key) = mapOf("pk" to AttributeValue.fromS(key.pk), "sk" to AttributeValue.fromS(key.sk))
    private fun row(item: Map<String, AttributeValue>) = Row(
        Key(item.getValue("pk").s(), item.getValue("sk").s()),
        item.getValue("v").n().toLong(), item.getValue("body").b().asByteArray()
    )

    override fun get(key: Key): Row? = client.getItem {
        it.tableName(table).key(keys(key)).consistentRead(true)
    }.item().takeIf { it.isNotEmpty() }?.let(::row)

    private fun query(pk: String, from: String, to: String) = client.queryPaginator {
        it.tableName(table).consistentRead(true)
            .keyConditionExpression("pk = :p AND sk BETWEEN :a AND :b")
            .expressionAttributeValues(mapOf(":p" to AttributeValue.fromS(pk),
                ":a" to AttributeValue.fromS(from), ":b" to AttributeValue.fromS(to)))
    }.items()

    override fun configs() = query("FAMILY_CONFIG", "!", "~").map {
        Config(it.getValue("sk").s(), it.getValue("name").s(), it["enabled"]?.bool() == true)
    }

    override fun list(pk: String, from: String, to: String) = query(pk, from, to).map(::row)

    override fun commit(vararg writes: Write) {
        val actions = writes.map { change ->
            val condition = if (change.expected == 0L) "attribute_not_exists(pk)" else "v = :v"
            val params = if (change.expected == 0L) emptyMap()
                else mapOf(":v" to AttributeValue.fromN(change.expected.toString()))
            val item = keys(change.key).toMutableMap()
            val action = TransactWriteItem.builder()
            if (change.data == null) {
                action.delete { it.tableName(table).key(item).conditionExpression(condition).expressionAttributeValues(params) }
            } else {
                item["body"] = AttributeValue.fromB(SdkBytes.fromByteArray(change.data))
                item["v"] = AttributeValue.fromN((change.expected + 1).toString())
                change.ttl?.let { item["expiresAt"] = AttributeValue.fromN(it.toString()) }
                action.put {
                    it.tableName(table).item(item).conditionExpression(condition)
                    if (params.isNotEmpty()) it.expressionAttributeValues(params)
                }
            }
            action.build()
        }
        try {
            // The SDK reuses the same token while retrying this transaction.
            client.transactWriteItems { it.transactItems(actions).clientRequestToken(UUID.randomUUID().toString()) }
        } catch (e: TransactionCanceledException) {
            if (e.cancellationReasons().any { it.code() == "ConditionalCheckFailed" || it.code() == "TransactionConflict" })
                throw Conflict()
            throw e
        }
    }
}
