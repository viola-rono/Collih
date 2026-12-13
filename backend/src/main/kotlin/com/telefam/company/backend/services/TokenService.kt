package com.telefam.company.backend.services

import com.auth0.jwt.JWT
import com.auth0.jwt.JWTVerifier
import com.auth0.jwt.algorithms.Algorithm
import com.telefam.company.backend.config.BackendConfig
import com.telefam.company.backend.db.RefreshTokenFamiliesTable
import com.telefam.company.backend.db.UsersTable
import com.telefam.company.backend.models.UserProfileDto
import com.telefam.company.backend.security.AuditLogger
import com.telefam.company.backend.security.CryptoPrimitives
import com.telefam.company.backend.security.MediaUrlSigner
import com.telefam.company.backend.security.ProfileSanitizer
import com.telefam.company.backend.security.SecurityStore
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.UUID

data class IssuedTokenPair(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
    val familyId: UUID,
    val user: UserProfileDto
)

sealed interface RefreshOutcome {
    data class Rotated(val tokenPair: IssuedTokenPair) : RefreshOutcome
    data class Rejected(val reason: String) : RefreshOutcome
}

class TokenService(
    private val config: BackendConfig,
    private val securityStore: SecurityStore
) {
    private val algorithm = Algorithm.HMAC256(config.jwtSigningSecret)
    val issuer = "telefam.company"
    val audience = "telefam.clients"
    private val accessTtlSeconds = 900L // 15 minutes
    private val refreshTtlDays = 30L
    val mediaUrlSigner = MediaUrlSigner(config.hmacRequestKey)

    fun signMediaUrl(rawUrl: String?): String? = mediaUrlSigner.signLocalUrlIfNeeded(rawUrl)

    val jwtVerifier: JWTVerifier = JWT.require(algorithm)
        .withIssuer(issuer)
        .withAudience(audience)
        .build()

    fun issueNewSession(
        userId: UUID,
        deviceId: String,
        platform: String
    ): IssuedTokenPair {
        val now = Instant.now()
        val familyId = UUID.randomUUID()
        val rawRefresh = CryptoPrimitives.generateOpaqueToken(32)
        val refreshHash = CryptoPrimitives.sha256Hex(rawRefresh)
        val deviceHash = CryptoPrimitives.sha256Hex(deviceId)

        val userProfile = transaction {
            val row = UsersTable.selectAll().where { UsersTable.id eq userId }.single()
            RefreshTokenFamiliesTable.insert {
                it[RefreshTokenFamiliesTable.familyId] = familyId
                it[RefreshTokenFamiliesTable.userId] = userId
                it[currentTokenHash] = refreshHash
                it[previousTokenHash] = null
                it[deviceIdHash] = deviceHash
                it[RefreshTokenFamiliesTable.platform] = platform.take(24)
                it[expiresAt] = now.plus(refreshTtlDays, ChronoUnit.DAYS)
                it[revokedAt] = null
                it[revokeReason] = null
                it[lastRotatedAt] = now
                it[createdAt] = now
            }
            toUserProfileDto(row, mediaUrlSigner)
        }

        val accessToken = createAccessToken(userId, familyId, deviceHash)
        return IssuedTokenPair(
            accessToken = accessToken,
            refreshToken = rawRefresh,
            expiresInSeconds = accessTtlSeconds,
            familyId = familyId,
            user = userProfile
        )
    }

    fun rotateRefreshToken(
        rawRefreshToken: String,
        deviceId: String,
        platform: String,
        ipHash: String
    ): RefreshOutcome {
        val presentedHash = CryptoPrimitives.sha256Hex(rawRefreshToken)
        val deviceHash = CryptoPrimitives.sha256Hex(deviceId)
        val now = Instant.now()

        return transaction {
            val replayedFamily = RefreshTokenFamiliesTable.selectAll()
                .where { RefreshTokenFamiliesTable.previousTokenHash eq presentedHash }
                .firstOrNull()

            if (replayedFamily != null) {
                val fid = replayedFamily[RefreshTokenFamiliesTable.familyId]
                val uid = replayedFamily[RefreshTokenFamiliesTable.userId]
                RefreshTokenFamiliesTable.update({ RefreshTokenFamiliesTable.familyId eq fid }) {
                    it[revokedAt] = now
                    it[revokeReason] = "REFRESH_TOKEN_REUSE_DETECTED"
                }
                securityStore.revokeSessionTokenId(fid.toString(), accessTtlSeconds)
                AuditLogger.log(
                    eventType = "REFRESH_TOKEN_REUSE_DETECTED",
                    severity = "CRITICAL",
                    outcome = "REVOKED_FAMILY",
                    detail = "Replayed refresh token triggered full family revocation",
                    userId = uid,
                    deviceIdHash = deviceHash,
                    ipHash = ipHash
                )
                return@transaction RefreshOutcome.Rejected("token_reuse_revoked")
            }

            val active = RefreshTokenFamiliesTable.selectAll()
                .where { RefreshTokenFamiliesTable.currentTokenHash eq presentedHash }
                .firstOrNull() ?: return@transaction RefreshOutcome.Rejected("invalid_refresh_token")

            val fid = active[RefreshTokenFamiliesTable.familyId]
            val uid = active[RefreshTokenFamiliesTable.userId]

            if (active[RefreshTokenFamiliesTable.revokedAt] != null) {
                return@transaction RefreshOutcome.Rejected("session_revoked")
            }
            if (active[RefreshTokenFamiliesTable.expiresAt].isBefore(now)) {
                return@transaction RefreshOutcome.Rejected("refresh_token_expired")
            }
            if (!CryptoPrimitives.constantTimeEquals(active[RefreshTokenFamiliesTable.deviceIdHash], deviceHash)) {
                RefreshTokenFamiliesTable.update({ RefreshTokenFamiliesTable.familyId eq fid }) {
                    it[revokedAt] = now
                    it[revokeReason] = "DEVICE_BINDING_MISMATCH"
                }
                securityStore.revokeSessionTokenId(fid.toString(), accessTtlSeconds)
                return@transaction RefreshOutcome.Rejected("device_mismatch")
            }

            val userRow = UsersTable.selectAll().where { UsersTable.id eq uid }.firstOrNull()
                ?: return@transaction RefreshOutcome.Rejected("user_not_found")
            if (userRow[UsersTable.status] != "ACTIVE") {
                return@transaction RefreshOutcome.Rejected("user_inactive")
            }

            val nextRawRefresh = CryptoPrimitives.generateOpaqueToken(32)
            val nextHash = CryptoPrimitives.sha256Hex(nextRawRefresh)

            RefreshTokenFamiliesTable.update({
                (RefreshTokenFamiliesTable.familyId eq fid) and
                    (RefreshTokenFamiliesTable.currentTokenHash eq presentedHash)
            }) {
                it[previousTokenHash] = presentedHash
                it[currentTokenHash] = nextHash
                it[RefreshTokenFamiliesTable.platform] = platform.take(24)
                it[expiresAt] = now.plus(refreshTtlDays, ChronoUnit.DAYS)
                it[lastRotatedAt] = now
            }

            val profile = toUserProfileDto(userRow, mediaUrlSigner)
            val access = createAccessToken(uid, fid, deviceHash)
            RefreshOutcome.Rotated(
                IssuedTokenPair(
                    accessToken = access,
                    refreshToken = nextRawRefresh,
                    expiresInSeconds = accessTtlSeconds,
                    familyId = fid,
                    user = profile
                )
            )
        }
    }

    fun revokeFamily(familyId: UUID, reason: String) {
        val now = Instant.now()
        transaction {
            RefreshTokenFamiliesTable.update({ RefreshTokenFamiliesTable.familyId eq familyId }) {
                it[revokedAt] = now
                it[revokeReason] = reason.take(128)
            }
        }
        securityStore.revokeSessionTokenId(familyId.toString(), accessTtlSeconds)
    }

    fun isSessionActive(familyId: UUID): Boolean {
        if (securityStore.isSessionTokenRevoked(familyId.toString())) return false
        return transaction {
            val row = RefreshTokenFamiliesTable.selectAll()
                .where { RefreshTokenFamiliesTable.familyId eq familyId }
                .firstOrNull() ?: return@transaction false
            row[RefreshTokenFamiliesTable.revokedAt] == null &&
                row[RefreshTokenFamiliesTable.expiresAt].isAfter(Instant.now())
        }
    }

    private fun createAccessToken(userId: UUID, familyId: UUID, deviceHash: String): String {
        val now = Instant.now()
        return JWT.create()
            .withIssuer(issuer)
            .withAudience(audience)
            .withSubject(userId.toString())
            .withJWTId(UUID.randomUUID().toString())
            .withClaim("sid", familyId.toString())
            .withClaim("did", deviceHash)
            .withIssuedAt(Date.from(now))
            .withExpiresAt(Date.from(now.plusSeconds(accessTtlSeconds)))
            .sign(algorithm)
    }

    companion object {
        fun maskPhone(e164: String): String {
            if (e164.length <= 6) return "****"
            return "${e164.take(4)} *** ${e164.takeLast(3)}"
        }

        fun toUserProfileDto(row: ResultRow, mediaUrlSigner: MediaUrlSigner? = null): UserProfileDto {
            val rawAvatar = row[UsersTable.avatarUrl]
            val rawBackgrounds = ProfileSanitizer.parseBackgroundUrls(row[UsersTable.backgroundUrlsJson])
            return UserProfileDto(
                id = row[UsersTable.id].toString(),
                handle = row[UsersTable.handle],
                displayName = row[UsersTable.displayName],
                bio = row[UsersTable.bio],
                dateOfBirth = row[UsersTable.dateOfBirth],
                gender = row[UsersTable.gender],
                countryIso = row[UsersTable.countryIso],
                authProvider = row[UsersTable.authProvider],
                phoneVerified = row[UsersTable.phoneVerified],
                requiresPhoneVerification = row[UsersTable.requiresPhoneVerification],
                phoneMasked = row[UsersTable.phoneE164]?.let(::maskPhone),
                avatarUrl = mediaUrlSigner?.signLocalUrlIfNeeded(rawAvatar) ?: rawAvatar,
                backgroundUrls = rawBackgrounds.mapNotNull { mediaUrlSigner?.signLocalUrlIfNeeded(it) ?: it },
                verified = false
            )
        }
    }
}
