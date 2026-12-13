package com.telefam.company.backend.services

import com.auth0.jwk.JwkProvider
import com.auth0.jwk.JwkProviderBuilder
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.telefam.company.backend.config.BackendConfig
import java.net.URI
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit

data class VerifiedGoogleIdentity(
    val subject: String,
    val email: String?,
    val emailVerified: Boolean,
    val displayName: String,
    val avatarUrl: String?
)

interface GoogleIdTokenVerifier {
    fun verify(idToken: String, expectedNonce: String? = null): VerifiedGoogleIdentity?
}

class JwksGoogleIdTokenVerifier(
    private val config: BackendConfig,
    private val jwkProvider: JwkProvider = JwkProviderBuilder(URI("https://www.googleapis.com/oauth2/v3/certs").toURL())
        .cached(10, 24, TimeUnit.HOURS)
        .rateLimited(10, 1, TimeUnit.MINUTES)
        .build()
) : GoogleIdTokenVerifier {

    private val validIssuers = setOf("https://accounts.google.com", "accounts.google.com")

    override fun verify(idToken: String, expectedNonce: String?): VerifiedGoogleIdentity? {
        if (config.googleClientIds.isEmpty() || idToken.isBlank()) {
            return null
        }
        return runCatching {
            val decoded = JWT.decode(idToken)
            val keyId = decoded.keyId ?: return@runCatching null
            val jwk = jwkProvider.get(keyId)
            val publicKey = jwk.publicKey as? RSAPublicKey ?: return@runCatching null

            val verifier = JWT.require(Algorithm.RSA256(publicKey, null))
                .withAnyOfAudience(*config.googleClientIds.toTypedArray())
                .build()

            val verified = verifier.verify(idToken)
            if (verified.issuer !in validIssuers) {
                return@runCatching null
            }
            if (!expectedNonce.isNullOrBlank()) {
                val tokenNonce = verified.getClaim("nonce").asString()
                if (tokenNonce != expectedNonce) {
                    return@runCatching null
                }
            }

            val sub = verified.subject ?: return@runCatching null
            val email = verified.getClaim("email").asString()
            val emailVerified = verified.getClaim("email_verified").asBoolean() ?: false
            if (email != null && !emailVerified) {
                return@runCatching null
            }
            val name = verified.getClaim("name").asString()?.trim().orEmpty()
                .ifEmpty { email?.substringBefore("@").orEmpty().ifEmpty { "Telefam Member" } }
            val picture = verified.getClaim("picture").asString()

            VerifiedGoogleIdentity(
                subject = sub,
                email = email,
                emailVerified = emailVerified,
                displayName = name.take(80),
                avatarUrl = picture?.take(512)
            )
        }.getOrNull()
    }
}
