package de.filamenttracker.server

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.junit.Assert.*
import org.junit.Test
import java.util.Date

class TokensTest {
    @Test fun rejectsWrongPoolClientUseAndExpiry() {
        val key = RSAKeyGenerator(2048).keyID("test").generate()
        val auth = AccessTokens("issuer", "app") { JWKSet(key.toPublicJWK()) }
        val subject = "aaaa0000-bbbb-cccc-dddd-eeee00000000"
        fun token(pool: String = "issuer", app: String = "app", use: String = "access", delta: Long = 60000): String {
            val claims = JWTClaimsSet.Builder().issuer(pool).subject(subject).claim("token_use", use)
                .claim("client_id", app).expirationTime(Date(System.currentTimeMillis() + delta)).build()
            return SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims)
                .apply { sign(RSASSASigner(key)) }.serialize()
        }
        assertEquals(subject, auth.subject(token()))
        listOf("", token("other"), token(app = "other"), token(use = "id"), token(delta = -1)).forEach {
            assertEquals(401, assertThrows(Rejected::class.java) { auth.subject(it) }.status)
        }
    }
}
