package com.telefam.company.backend.config

import java.security.SecureRandom
import java.util.Base64

data class BackendConfig(
    val port: Int,
    val environment: String,
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    val redisUrl: String,
    val jwtSigningSecret: ByteArray,
    val otpHashPepper: ByteArray,
    val hmacRequestKey: ByteArray,
    val twilioAccountSid: String,
    val twilioAuthToken: String,
    val twilioFromNumber: String,
    val googleClientIds: Set<String>,
    val firebaseProjectId: String,
    val playIntegrityPackageName: String,
    val playIntegrityEnforce: Boolean,
    val googleCloudAccessToken: String,
    val appleAppIdPrefix: String,
    val appleAttestEnforce: Boolean,
    val enforceHmacSignatures: Boolean,
    val trustProxyHeaders: Boolean = false,
    val mediaStorageDir: String = "./telefam_media_store"
) {
    val isProduction: Boolean get() = environment.equals("production", ignoreCase = true)

    companion object {
        private val rng = SecureRandom()

        private fun randomSecretBytes(): ByteArray = ByteArray(32).also { rng.nextBytes(it) }

        fun fromEnvironment(env: Map<String, String> = System.getenv()): BackendConfig {
            val environment = env["TELEFAM_ENV"]?.trim().orEmpty().ifEmpty { "development" }
            val isProd = environment.equals("production", ignoreCase = true)

            fun readSecret(name: String): ByteArray {
                val value = env[name]?.trim().orEmpty()
                if (isProd && (value.length < 32 || value.contains("CHANGE_ME"))) {
                    throw IllegalStateException("Production secret $name must be configured with at least 32 characters.")
                }
                return if (value.isNotEmpty()) value.toByteArray(Charsets.UTF_8) else randomSecretBytes()
            }

            val clientIds = env["GOOGLE_CLIENT_IDS"]
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() && !it.startsWith("CHANGE_ME") }
                ?.toSet()
                ?: emptySet()

            val firebaseProjectId = env["FIREBASE_PROJECT_ID"]?.trim().orEmpty()
                .ifEmpty { if (isProd) "" else "gen-lang-client-0207851542" }

            return BackendConfig(
                port = env["PORT"]?.toIntOrNull() ?: 8080,
                environment = environment,
                databaseUrl = env["DATABASE_URL"]?.trim().orEmpty()
                    .ifEmpty { "jdbc:h2:mem:telefam;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1" },
                databaseUser = env["DATABASE_USER"]?.trim().orEmpty().ifEmpty { "sa" },
                databasePassword = env["DATABASE_PASSWORD"]?.trim().orEmpty(),
                redisUrl = env["REDIS_URL"]?.trim().orEmpty(),
                jwtSigningSecret = readSecret("JWT_SIGNING_SECRET"),
                otpHashPepper = readSecret("OTP_HASH_PEPPER"),
                hmacRequestKey = readSecret("HMAC_REQUEST_KEY"),
                twilioAccountSid = env["TWILIO_ACCOUNT_SID"]?.trim().orEmpty(),
                twilioAuthToken = env["TWILIO_AUTH_TOKEN"]?.trim().orEmpty(),
                twilioFromNumber = env["TWILIO_FROM_NUMBER"]?.trim().orEmpty(),
                googleClientIds = clientIds,
                firebaseProjectId = firebaseProjectId,
                playIntegrityPackageName = env["PLAY_INTEGRITY_PACKAGE_NAME"]?.trim().orEmpty()
                    .ifEmpty { "com.telefam.company.app" },
                playIntegrityEnforce = env["PLAY_INTEGRITY_ENFORCE"]?.toBooleanStrictOrNull() ?: isProd,
                googleCloudAccessToken = env["GOOGLE_CLOUD_ACCESS_TOKEN"]?.trim().orEmpty(),
                appleAppIdPrefix = env["APPLE_APP_ID_PREFIX"]?.trim().orEmpty(),
                appleAttestEnforce = env["APPLE_ATTEST_ENFORCE"]?.toBooleanStrictOrNull() ?: isProd,
                enforceHmacSignatures = env["ENFORCE_HMAC_SIGNATURES"]?.toBooleanStrictOrNull() ?: isProd,
                trustProxyHeaders = env["TRUST_PROXY_HEADERS"]?.toBooleanStrictOrNull() ?: false,
                mediaStorageDir = env["MEDIA_STORAGE_DIR"]?.trim().orEmpty().ifEmpty { "./telefam_media_store" }
            )
        }

        fun forTesting(
            jwtSecret: String = "test-jwt-signing-secret-32-bytes-minimum-length",
            otpPepper: String = "test-otp-pepper-secret-32-bytes-minimum-length",
            hmacKey: String = "test-hmac-request-key-32-bytes-minimum-length",
            firebaseProjectId: String = "telefam-test-project"
        ): BackendConfig = BackendConfig(
            port = 8080,
            environment = "test",
            databaseUrl = "jdbc:h2:mem:telefam_test_${Base64.getUrlEncoder().withoutPadding().encodeToString(randomSecretBytes().copyOf(6))};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            databaseUser = "sa",
            databasePassword = "",
            redisUrl = "",
            jwtSigningSecret = jwtSecret.toByteArray(Charsets.UTF_8),
            otpHashPepper = otpPepper.toByteArray(Charsets.UTF_8),
            hmacRequestKey = hmacKey.toByteArray(Charsets.UTF_8),
            twilioAccountSid = "AC_TEST",
            twilioAuthToken = "test_token",
            twilioFromNumber = "+15550000000",
            googleClientIds = setOf("test-client-id.apps.googleusercontent.com"),
            firebaseProjectId = firebaseProjectId,
            playIntegrityPackageName = "com.telefam.company.app",
            playIntegrityEnforce = true,
            googleCloudAccessToken = "",
            appleAppIdPrefix = "TEAM123.com.telefam.company.app",
            appleAttestEnforce = true,
            enforceHmacSignatures = true,
            trustProxyHeaders = false,
            mediaStorageDir = java.nio.file.Files.createTempDirectory("telefam_test_media").toAbsolutePath().toString()
        )
    }
}
