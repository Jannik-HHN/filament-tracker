package de.respool.server

import de.respool.data.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.*
import java.net.URI
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DynamoTest {
    @Test fun pollingAndDeliveryOnLocalDynamo() {
        assumeTrue(System.getenv("DYNAMODB_LOCAL") == "1")
        val table = "respool-test-" + UUID.randomUUID()
        DynamoDbClient.builder()
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")))
            .region(Region.EU_CENTRAL_1).httpClientBuilder(UrlConnectionHttpClient.builder())
            .endpointOverride(URI("http://127.0.0.1:18088")).build().use { client ->
                client.createTable {
                    it.tableName(table).billingMode(BillingMode.PROVISIONED)
                        .provisionedThroughput { t -> t.readCapacityUnits(20).writeCapacityUnits(20) }
                        .attributeDefinitions(listOf("pk", "sk").map { name ->
                            AttributeDefinition.builder().attributeName(name).attributeType("S").build()
                        }).keySchema(listOf("pk" to "HASH", "sk" to "RANGE").map { (name, type) ->
                            KeySchemaElement.builder().attributeName(name).keyType(type).build()
                        })
                }
                client.putItem {
                    it.tableName(table).item(mapOf("pk" to AttributeValue.fromS("FAMILY_CONFIG"),
                        "sk" to AttributeValue.fromS("pla"), "name" to AttributeValue.fromS("PLA"),
                        "enabled" to AttributeValue.fromBool(true)))
                }
                val db = Dynamo(table, client)
                var time = DAY_MS * 20_000
                var available = false
                val poller = Poller(db, { slug ->
                    (1..5).map { ShopVariant(it.toString(), slug, "PLA", "Color $it", available, null) }
                }, { time }, {})
                assertEquals(1, poller.run(time) { 90_000 }.done)
                assertEquals("duplicate", poller.run(time) { 90_000 }.reason)
                val api = Api(db) { time }
                val pool = Executors.newFixedThreadPool(5)
                val ids = (1..5).map { it.toString() }
                fun parallel(action: (String) -> Unit) {
                    ids.map { id -> pool.submit { action(id) } }.forEach { it.get(30, TimeUnit.SECONDS) }
                }
                try {
                    parallel { id ->
                        api.update("person$id", Changes(0, UUID.randomUUID().toString(),
                            listOf(Change("pla", id, true))))
                        api.bind("person$id", "phone", Registration("test-fid-12$id", "test-binding-12$id", true))
                    }
                    time += INTERVAL_MS
                    available = true
                    assertEquals(1, poller.run(time) { 90_000 }.done)
                    parallel { id ->
                        val result = api.sync("person$id", SyncRequest("pla", 1))
                        assertEquals(listOf(false, true), result.rows.map { it.sample(id).available })
                        assertTrue(result.rows.all { it.values.keys == setOf(id) })
                    }
                } finally {
                    pool.shutdownNow()
                }
                val received = mutableMapOf<String, String>()
                val sender = Dispatcher(db, { received[it.target.fid] = it.watch.id; Delivery.Ok }, { time })
                assertEquals(5, sender.run { 45_000 }.delivered)
                assertEquals(ids.associateBy { "test-fid-12$it" }, received)
                assertTrue(db.list("OUT").isEmpty())
                api.bind("person1", "phone", null)
                assertTrue(db.list("DEV#person1").isEmpty())
                val group = TrackingGroup(UUID.randomUUID().toString(), "Set", setOf("1", "2"))
                api.update("buyer", Changes(0, UUID.randomUUID().toString(),
                    group.members.map { Change("pla", it, false) }, GroupEdit(group.id, group)))
                api.bind("buyer", "phone", Registration("test-fid-buyer", "test-binding-buyer", true))
                for (inStock in listOf(false, true)) {
                    time += INTERVAL_MS
                    available = inStock
                    poller.run(time) { 90_000 }
                    sender.run { 45_000 }
                }
                assertEquals(group.id, received["test-fid-buyer"])
                assertTrue(db.list("OUT").isEmpty())
                client.deleteTable { it.tableName(table) }
            }
    }
}
