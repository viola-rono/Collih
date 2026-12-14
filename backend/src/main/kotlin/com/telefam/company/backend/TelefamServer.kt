package com.telefam.company.backend

import com.telefam.company.backend.config.BackendConfig
import com.telefam.company.backend.db.DatabaseFactory
import com.telefam.company.backend.models.ApiErrorResponse
import com.telefam.company.backend.routes.registerAuthRoutes
import com.telefam.company.backend.routes.registerContactsRoutes
import com.telefam.company.backend.routes.registerProfileRoutes
import com.telefam.company.backend.security.AttestationVerifier
import com.telefam.company.backend.security.InMemorySecurityStore
import com.telefam.company.backend.security.ProductionAttestationVerifier
import com.telefam.company.backend.security.RedisSecurityStore
import com.telefam.company.backend.security.RequestSignatureVerifier
import com.telefam.company.backend.security.SecurityStore
import com.telefam.company.backend.services.FirebaseIdTokenVerifier
import com.telefam.company.backend.services.GoogleIdTokenVerifier
import com.telefam.company.backend.services.GoogleSecureTokenFirebaseVerifier
import com.telefam.company.backend.services.JwksGoogleIdTokenVerifier
import com.telefam.company.backend.services.SmsDeliveryService
import com.telefam.company.backend.services.TokenService
import com.telefam.company.backend.services.TwilioSmsService
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

import com.telefam.company.backend.security.MediaSanitizer

fun Application.telefamModule(
    config: BackendConfig = BackendConfig.fromEnvironment(),
    securityStoreOverride: SecurityStore? = null,
    smsServiceOverride: SmsDeliveryService? = null,
    googleVerifierOverride: GoogleIdTokenVerifier? = null,
    firebaseVerifierOverride: FirebaseIdTokenVerifier? = null,
    attestationVerifierOverride: AttestationVerifier? = null
) {
    val logger = LoggerFactory.getLogger("TelefamServer")
    DatabaseFactory.init(config)

    val httpClient = HttpClient(CIO)
    val securityStore = securityStoreOverride ?: if (config.redisUrl.isNotBlank()) {
        RedisSecurityStore(config.redisUrl)
    } else {
        InMemorySecurityStore()
    }

    val signatureVerifier = RequestSignatureVerifier(config, securityStore)
    val attestationVerifier = attestationVerifierOverride ?: ProductionAttestationVerifier(config, httpClient)
    val smsService = smsServiceOverride ?: TwilioSmsService(config, httpClient)
    val googleVerifier = googleVerifierOverride ?: JwksGoogleIdTokenVerifier(config)
    val firebaseVerifier = firebaseVerifierOverride ?: GoogleSecureTokenFirebaseVerifier(config, httpClient)
    val tokenService = TokenService(config, securityStore)
    val mediaSanitizer = MediaSanitizer(config.mediaStorageDir)

    if (config.trustProxyHeaders) {
        install(XForwardedHeaders)
    }
    install(DefaultHeaders) {
        header("X-Content-Type-Options", "nosniff")
        header("X-Frame-Options", "DENY")
        header("Cache-Control", "no-store")
        header("Strict-Transport-Security", "max-age=63072000; includeSubDomains; preload")
        header("Referrer-Policy", "no-referrer")
    }
    install(ContentNegotiation) {
        json(Json {
            encodeDefaults = true
            ignoreUnknownKeys = false
        })
    }
    install(StatusPages) {
        exception<Throwable> { call, cause ->
            logger.error("Masked server exception on ${call.request.local.uri}", cause)
            call.respond(
                HttpStatusCode.InternalServerError,
                ApiErrorResponse(code = "INTERNAL_ERROR", message = "Error has occurred, try again")
            )
        }
        status(HttpStatusCode.NotFound, HttpStatusCode.MethodNotAllowed) { call, status ->
            call.respond(
                status,
                ApiErrorResponse(code = "REQUEST_ERROR", message = "Error has occurred, try again")
            )
        }
    }
    install(Authentication) {
        jwt("telefam-jwt") {
            realm = "Telefam"
            verifier(tokenService.jwtVerifier)
            validate { credential ->
                val sub = credential.payload.subject
                val sid = credential.payload.getClaim("sid").asString()
                if (sub != null && sid != null) JWTPrincipal(credential.payload) else null
            }
            challenge { _, _ ->
                call.respond(
                    HttpStatusCode.Unauthorized,
                    ApiErrorResponse(code = "UNAUTHORIZED", message = "Error has occurred, try again")
                )
            }
        }
    }

    routing {
        get("/health") {
            call.respond(HttpStatusCode.OK, mapOf("status" to "ok"))
        }

        registerAuthRoutes(
            config = config,
            securityStore = securityStore,
            signatureVerifier = signatureVerifier,
            attestationVerifier = attestationVerifier,
            smsService = smsService,
            googleVerifier = googleVerifier,
            firebaseVerifier = firebaseVerifier,
            tokenService = tokenService
        )
        registerProfileRoutes(
            config = config,
            securityStore = securityStore,
            signatureVerifier = signatureVerifier,
            attestationVerifier = attestationVerifier,
            tokenService = tokenService,
            mediaSanitizer = mediaSanitizer
        )
        registerContactsRoutes(
            config = config,
            securityStore = securityStore,
            signatureVerifier = signatureVerifier,
            attestationVerifier = attestationVerifier,
            tokenService = tokenService
        )
    }
}

fun main() {
    val config = BackendConfig.fromEnvironment()
    embeddedServer(Netty, port = config.port) {
        telefamModule(config = config)
    }.start(wait = true)
}
