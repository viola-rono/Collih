package com.telefam.company.backend.db

import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.javatime.timestamp

object UsersTable : Table("telefam_users") {
    val id = uuid("id")
    val firebaseUid = varchar("firebase_uid", 128).nullable().uniqueIndex()
    val phoneE164 = varchar("phone_e164", 20).nullable().uniqueIndex()
    val googleSub = varchar("google_sub", 128).nullable().uniqueIndex()
    val email = varchar("email", 254).nullable()
    val displayName = varchar("display_name", 80)
    val handle = varchar("handle", 48).uniqueIndex()
    val bio = varchar("bio", 200).default("")
    val dateOfBirth = varchar("date_of_birth", 16).nullable()
    val gender = varchar("gender", 32).default("PREFER_NOT_TO_SAY")
    val countryIso = varchar("country_iso", 8).default("KE")
    val authProvider = varchar("auth_provider", 16).default("PHONE")
    val phoneVerified = bool("phone_verified").default(false)
    val requiresPhoneVerification = bool("requires_phone_verification").default(false)
    val avatarUrl = varchar("avatar_url", 512).nullable()
    val backgroundUrlsJson = varchar("background_urls_json", 2048).default("[]")
    val verifiedBadge = bool("verified_badge").default(false)
    val role = varchar("role", 24).default("USER")
    val status = varchar("status", 24).default("ACTIVE")
    val createdAt = timestamp("created_at")
    val updatedAt = timestamp("updated_at")

    override val primaryKey = PrimaryKey(id)

    init {
        index("idx_users_status_country_updated", isUnique = false, status, countryIso, updatedAt)
        index("idx_users_status_handle", isUnique = false, status, handle)
        index("idx_users_status_display_name", isUnique = false, status, displayName)
    }
}

object UserFollowsTable : Table("telefam_user_follows") {
    val followerId = uuid("follower_id").references(UsersTable.id)
    val followeeId = uuid("followee_id").references(UsersTable.id)
    val createdAt = timestamp("created_at")

    override val primaryKey = PrimaryKey(followerId, followeeId)

    init {
        index("idx_user_follows_followee_created", isUnique = false, followeeId, createdAt)
    }
}

object OtpChallengesTable : Table("telefam_otp_challenges") {
    val id = uuid("id")
    val phoneE164 = varchar("phone_e164", 20).index()
    val otpHash = varchar("otp_hash", 64)
    val attempts = integer("attempts").default(0)
    val consumed = bool("consumed").default(false)
    val deviceIdHash = varchar("device_id_hash", 64)
    val ipHash = varchar("ip_hash", 64)
    val expiresAt = timestamp("expires_at")
    val createdAt = timestamp("created_at")

    override val primaryKey = PrimaryKey(id)
}

object RefreshTokenFamiliesTable : Table("telefam_refresh_token_families") {
    val familyId = uuid("family_id")
    val userId = uuid("user_id").references(UsersTable.id).index()
    val currentTokenHash = varchar("current_token_hash", 64).uniqueIndex()
    val previousTokenHash = varchar("previous_token_hash", 64).nullable().index()
    val deviceIdHash = varchar("device_id_hash", 64)
    val platform = varchar("platform", 24)
    val expiresAt = timestamp("expires_at")
    val revokedAt = timestamp("revoked_at").nullable()
    val revokeReason = varchar("revoke_reason", 128).nullable()
    val lastRotatedAt = timestamp("last_rotated_at")
    val createdAt = timestamp("created_at")

    override val primaryKey = PrimaryKey(familyId)
}

object SecurityAuditLogsTable : Table("telefam_security_audit_logs") {
    val id = uuid("id")
    val eventType = varchar("event_type", 64).index()
    val severity = varchar("severity", 16)
    val userId = uuid("user_id").nullable().index()
    val deviceIdHash = varchar("device_id_hash", 64).nullable()
    val ipHash = varchar("ip_hash", 64).nullable()
    val outcome = varchar("outcome", 32)
    val detail = varchar("detail", 256)
    val createdAt = timestamp("created_at")

    override val primaryKey = PrimaryKey(id)
}
