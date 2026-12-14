package com.telefam.company.backend.services

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.telefam.company.backend.config.BackendConfig
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.time.Instant

data class VerifiedFirebaseIdentity(
    val uid: String,
    val signInProvider: String,
    val phoneNumber: String? = null,
    val googleSubject: String? = null,
    val email: String? = null,
    val emailVerified: Boolean = false,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val authTimeEpochSeconds: Long = Instant.now().epochSecond
)

interface FirebaseIdTokenVerifier {
    suspend fun verify(idToken: String): VerifiedFirebaseIdentity?
}

class GoogleSecureTokenFirebaseVerifier(
    private val config: BackendConfig,
    private val httpClient: HttpClient,
    private val clockSeconds: () -> Long = { Instant.now().epochSecond }
) : FirebaseIdTokenVerifier {

    private val certsUrl =
        "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com"
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()

    @Volatile
    private var cachedKeys: Map<String, RSAPublicKey> = emptyMap()

    @Volatile
    private var cacheExpiresAtEpochSeconds: Long = 0L

    @Volatile
    private var lastFetchAtEpochSeconds: Long = 0L

    private val e164Regex = Regex("^\\+[1-9][0-9]{6,14}$")
    private val cacheControlMaxAgeRegex = Regex("max-age=(\\d+)")

    override suspend fun verify(idToken: String): VerifiedFirebaseIdentity? {
        val projectId = config.firebaseProjectId.trim()
        if (projectId.isEmpty() || idToken.isBlank() || idToken.length > 8192) {
            return null
        }

        val decoded = runCatching { JWT.decode(idToken) }.getOrNull() ?: return null
        if (decoded.algorithm != "RS256") return null
        val kid = decoded.keyId?.trim().orEmpty()
        if (kid.isEmpty()) return null

        val publicKey = resolveKey(kid) ?: return null
        val expectedIssuer = "https://securetoken.google.com/$projectId"

        return runCatching {
            val verifier = JWT.require(Algorithm.RSA256(publicKey, null))
                .withIssuer(expectedIssuer)
                .withAudience(projectId)
                .acceptLeeway(30L)
                .build()

            val verified = verifier.verify(idToken)
            val nowSec = clockSeconds()
            val expSec = verified.expiresAtAsInstant?.epochSecond ?: return@runCatching null
            val iatSec = verified.issuedAtAsInstant?.epochSecond ?: return@runCatching null
            val authTimeSec = verified.getClaim("auth_time").asLong() ?: return@runCatching null
            val uid = verified.subject?.trim().orEmpty()

            if (expSec <= nowSec - 30L) return@runCatching null
            if (iatSec > nowSec + 300L) return@runCatching null
            if (authTimeSec <= 0L || authTimeSec > nowSec + 300L) return@runCatching null
            if (uid.isEmpty() || uid.length > 128) return@runCatching null

            val firebaseClaim = verified.getClaim("firebase").asMap()
            val signInProvider = (firebaseClaim?.get("sign_in_provider") as? String)?.trim().orEmpty()
            if (signInProvider.isEmpty()) return@runCatching null

            val identitiesMap = firebaseClaim?.get("identities") as? Map<*, *>
            val googleIdentities = identitiesMap?.get("google.com") as? List<*>
            val googleSub = googleIdentities?.firstOrNull()?.toString()?.trim()?.takeIf { it.isNotEmpty() }

            val rawPhone = verified.getClaim("phone_number").asString()?.trim()
            val phoneNumber = rawPhone?.takeIf { e164Regex.matches(it) }
            val email = verified.getClaim("email").asString()?.trim()?.take(254)?.takeIf { it.isNotEmpty() }
            val emailVerified = verified.getClaim("email_verified").asBoolean() ?: false
            val displayName = verified.getClaim("name").asString()?.trim()?.take(80)?.takeIf { it.isNotEmpty() }
            val avatarUrl = verified.getClaim("picture").asString()?.trim()?.take(512)?.takeIf { it.isNotEmpty() }

            VerifiedFirebaseIdentity(
                uid = uid,
                signInProvider = signInProvider,
                phoneNumber = phoneNumber,
                googleSubject = googleSub,
                email = email,
                emailVerified = emailVerified,
                displayName = displayName,
                avatarUrl = avatarUrl,
                authTimeEpochSeconds = authTimeSec
            )
        }.getOrNull()
    }

    private suspend fun resolveKey(kid: String): RSAPublicKey? {
        val now = clockSeconds()
        val currentMap = cachedKeys
        val existing = currentMap[kid]
        if (existing != null && now < cacheExpiresAtEpochSeconds) {
            return existing
        }

        return mutex.withLock {
            val afterLock = clockSeconds()
            val refreshedExisting = cachedKeys[kid]
            if (refreshedExisting != null && afterLock < cacheExpiresAtEpochSeconds) {
                return@withLock refreshedExisting
            }
            if (afterLock - lastFetchAtEpochSeconds < 10L && cachedKeys.isNotEmpty()) {
                return@withLock cachedKeys[kid]
            }
            fetchCertificates(afterLock)
            cachedKeys[kid]
        }
    }

    private suspend fun fetchCertificates(nowEpochSeconds: Long) {
        runCatching {
            val response = httpClient.get(certsUrl)
            if (response.status != HttpStatusCode.OK) return@runCatching
            val body = response.bodyAsText()
            val obj: JsonObject = json.parseToJsonElement(body).jsonObject
            val certFactory = CertificateFactory.getInstance("X.509")
            val parsed = buildMap<String, RSAPublicKey> {
                obj.forEach { (keyId, pemElement) ->
                    if (pemElement !is JsonArray) {
                        val pem = pemElement.jsonPrimitive.content
                        val cert = certFactory.generateCertificate(
                            ByteArrayInputStream(pem.toByteArray(Charsets.UTF_8))
                        ) as? X509Certificate
                        val rsaKey = cert?.publicKey as? RSAPublicKey
                        if (rsaKey != null) {
                            put(keyId, rsaKey)
                        }
                    }
                }
            }
            if (parsed.isNotEmpty()) {
                val maxAge = response.headers["Cache-Control"]
                    ?.let { cacheControlMaxAgeRegex.find(it)?.groupValues?.getOrNull(1)?.toLongOrNull() }
                    ?.coerceIn(60L, 86_400L)
                    ?: 3_600L
                cachedKeys = parsed
                cacheExpiresAtEpochSeconds = nowEpochSeconds + maxAge
                lastFetchAtEpochSeconds = nowEpochSeconds
            }
        }
    }
}
