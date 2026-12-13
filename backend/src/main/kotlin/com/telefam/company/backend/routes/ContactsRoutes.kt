package com.telefam.company.backend.routes

import com.telefam.company.backend.config.BackendConfig
import com.telefam.company.backend.db.UserFollowsTable
import com.telefam.company.backend.db.UsersTable
import com.telefam.company.backend.models.ApiErrorResponse
import com.telefam.company.backend.models.ContactDirectoryItemDto
import com.telefam.company.backend.models.ContactFollowMutationResponse
import com.telefam.company.backend.models.ContactRelationshipState
import com.telefam.company.backend.models.ContactSortOption
import com.telefam.company.backend.models.ContactTabFilter
import com.telefam.company.backend.models.ContactsPageResponse
import com.telefam.company.backend.models.CountryOptionDto
import com.telefam.company.backend.security.AttestationVerifier
import com.telefam.company.backend.security.RequestSignatureVerifier
import com.telefam.company.backend.security.SecurityStore
import com.telefam.company.backend.services.TokenService
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.Instant
import java.util.UUID

private val countryNames = mapOf(
    "KE" to "Kenya",
    "US" to "United States",
    "GB" to "United Kingdom",
    "UG" to "Uganda",
    "TZ" to "Tanzania",
    "NG" to "Nigeria",
    "ZA" to "South Africa",
    "CA" to "Canada",
    "AU" to "Australia",
    "IN" to "India"
)

private fun countryName(iso: String): String = countryNames[iso.uppercase()] ?: iso

private fun parseTab(value: String?): ContactTabFilter =
    value?.let { runCatching { ContactTabFilter.valueOf(it.uppercase()) }.getOrNull() } ?: ContactTabFilter.ALL

private fun parseSort(value: String?): ContactSortOption =
    value?.let { runCatching { ContactSortOption.valueOf(it.uppercase()) }.getOrNull() } ?: ContactSortOption.DEFAULT

private fun relationship(
    viewerId: UUID,
    targetId: UUID,
    following: Set<UUID>,
    followers: Set<UUID>
): ContactRelationshipState = when {
    targetId in following && targetId in followers -> ContactRelationshipState.FRIENDS
    targetId in following -> ContactRelationshipState.FOLLOWING
    targetId in followers -> ContactRelationshipState.FOLLOW_BACK
    else -> ContactRelationshipState.NONE
}

fun Route.registerContactsRoutes(
    config: BackendConfig,
    securityStore: SecurityStore,
    signatureVerifier: RequestSignatureVerifier,
    attestationVerifier: AttestationVerifier,
    tokenService: TokenService
) {
    authenticate("telefam-jwt") {
        route("/api/v1/contacts") {
            get {
                val (viewerId, _, _) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    rateLimitBucketPrefix = "contacts_get",
                    rateLimitMax = 60,
                    rateLimitWindowSeconds = 60L
                ) ?: return@get

                val page = call.request.queryParameters["page"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val pageSize = call.request.queryParameters["pageSize"]?.toIntOrNull()?.coerceIn(1, 50) ?: 20
                val query = call.request.queryParameters["q"]?.trim()?.lowercase().orEmpty()
                val tab = parseTab(call.request.queryParameters["tab"])
                val sort = parseSort(call.request.queryParameters["sort"])

                val result = transaction {
                    val following = UserFollowsTable.selectAll()
                        .where { UserFollowsTable.followerId eq viewerId }
                        .map { it[UserFollowsTable.followeeId] }
                        .toSet()
                    val followers = UserFollowsTable.selectAll()
                        .where { UserFollowsTable.followeeId eq viewerId }
                        .map { it[UserFollowsTable.followerId] }
                        .toSet()

                    val candidates = UsersTable.selectAll()
                        .where { (UsersTable.status eq "ACTIVE") and (UsersTable.id neq viewerId) }
                        .mapNotNull { row ->
                            val id = row[UsersTable.id]
                            val iso = row[UsersTable.countryIso]
                            val country = countryName(iso)
                            val searchable = listOf(row[UsersTable.displayName], row[UsersTable.handle], iso, country)
                                .joinToString(" ").lowercase()
                            if (query.isNotEmpty() && !searchable.contains(query)) return@mapNotNull null

                            val rel = relationship(viewerId, id, following, followers)
                            if (tab == ContactTabFilter.FOLLOWERS && id !in followers) return@mapNotNull null
                            if (tab == ContactTabFilter.FOLLOWING && id !in following) return@mapNotNull null

                            ContactDirectoryItemDto(
                                id = id.toString(),
                                displayName = row[UsersTable.displayName],
                                handle = row[UsersTable.handle],
                                avatarUrl = tokenService.signMediaUrl(row[UsersTable.avatarUrl]),
                                countryIso = iso,
                                countryName = country,
                                relationship = rel,
                                mutualCount = 0,
                                suggestionScore = (if (iso == "KE") 10 else 0) +
                                    (if (rel == ContactRelationshipState.FOLLOW_BACK) 100 else 0),
                                updatedAtEpochMillis = row[UsersTable.updatedAt].toEpochMilli()
                            )
                        }

                    val sorted = when (sort) {
                        ContactSortOption.COUNTRY -> candidates.sortedWith(compareBy({ it.countryName }, { it.displayName }))
                        ContactSortOption.NEWEST -> candidates.sortedByDescending { it.updatedAtEpochMillis }
                        ContactSortOption.MUTUALS -> candidates.sortedWith(compareByDescending<ContactDirectoryItemDto> { it.mutualCount }.thenBy { it.displayName })
                        ContactSortOption.DEFAULT -> candidates.sortedWith(
                            compareByDescending<ContactDirectoryItemDto> { it.suggestionScore }
                                .thenBy { it.displayName.lowercase() }
                        )
                    }
                    val start = (page * pageSize).coerceAtMost(sorted.size)
                    val end = (start + pageSize).coerceAtMost(sorted.size)
                    val items = sorted.subList(start, end)
                    ContactsPageResponse(
                        items = items,
                        page = page,
                        pageSize = pageSize,
                        hasMore = end < sorted.size,
                        nextPage = if (end < sorted.size) page + 1 else null,
                        syncedAtEpochMillis = Instant.now().toEpochMilli(),
                        availableCountries = countryNames.entries.sortedBy { it.value }.map { CountryOptionDto(it.key, it.value) }
                    )
                }
                call.respond(HttpStatusCode.OK, result)
            }

            post("/{targetUserId}/follow") {
                val targetId = call.parameters["targetUserId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                if (targetId == null) {
                    call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_INPUT"))
                    return@post
                }
                val (viewerId, _, _) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    rateLimitBucketPrefix = "contacts_follow_auth",
                    rateLimitMax = 60,
                    rateLimitWindowSeconds = 60L
                ) ?: return@post

                if (viewerId == targetId) {
                    call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_INPUT"))
                    return@post
                }
                val limit = securityStore.checkMultiWindowLimits(
                    listOf(
                        com.telefam.company.backend.security.RateLimitWindow("follow:$viewerId:minute", 20, 60L),
                        com.telefam.company.backend.security.RateLimitWindow("follow:$viewerId:hour", 120, 3600L),
                        com.telefam.company.backend.security.RateLimitWindow("follow:$viewerId:day", 500, 86400L)
                    )
                )
                if (!limit.allowed) {
                    call.respond(HttpStatusCode.TooManyRequests, ApiErrorResponse(code = "RATE_LIMITED", message = "Error has occurred, try again later", retryAfterSeconds = limit.retryAfterSeconds))
                    return@post
                }

                val response = transaction {
                    val target = UsersTable.selectAll().where { (UsersTable.id eq targetId) and (UsersTable.status eq "ACTIVE") }.firstOrNull()
                        ?: return@transaction null
                    val exists = UserFollowsTable.selectAll().where {
                        (UserFollowsTable.followerId eq viewerId) and (UserFollowsTable.followeeId eq targetId)
                    }.any()
                    if (!exists) {
                        UserFollowsTable.insert {
                            it[followerId] = viewerId
                            it[followeeId] = targetId
                            it[createdAt] = Instant.now()
                        }
                    }
                    val reciprocal = UserFollowsTable.selectAll().where {
                        (UserFollowsTable.followerId eq targetId) and (UserFollowsTable.followeeId eq viewerId)
                    }.any()
                    ContactFollowMutationResponse(
                        targetUserId = target[UsersTable.id].toString(),
                        relationship = if (reciprocal) ContactRelationshipState.FRIENDS else ContactRelationshipState.FOLLOWING,
                        serverTimeEpochMillis = Instant.now().toEpochMilli()
                    )
                }
                if (response == null) {
                    call.respond(HttpStatusCode.NotFound, ApiErrorResponse(code = "NOT_FOUND"))
                } else {
                    call.respond(HttpStatusCode.OK, response)
                }
            }

            delete("/{targetUserId}/follow") {
                val targetId = call.parameters["targetUserId"]?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                if (targetId == null) {
                    call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_INPUT"))
                    return@delete
                }
                val (viewerId, _, _) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    rateLimitBucketPrefix = "contacts_unfollow_auth",
                    rateLimitMax = 60,
                    rateLimitWindowSeconds = 60L
                ) ?: return@delete
                val limit = securityStore.checkMultiWindowLimits(
                    listOf(
                        com.telefam.company.backend.security.RateLimitWindow("follow:$viewerId:minute", 20, 60L),
                        com.telefam.company.backend.security.RateLimitWindow("follow:$viewerId:hour", 120, 3600L),
                        com.telefam.company.backend.security.RateLimitWindow("follow:$viewerId:day", 500, 86400L)
                    )
                )
                if (!limit.allowed) {
                    call.respond(HttpStatusCode.TooManyRequests, ApiErrorResponse(code = "RATE_LIMITED", message = "Error has occurred, try again later", retryAfterSeconds = limit.retryAfterSeconds))
                    return@delete
                }
                val response = transaction {
                    UserFollowsTable.deleteWhere {
                        (UserFollowsTable.followerId eq viewerId) and (UserFollowsTable.followeeId eq targetId)
                    }
                    val reciprocal = UserFollowsTable.selectAll().where {
                        (UserFollowsTable.followerId eq targetId) and (UserFollowsTable.followeeId eq viewerId)
                    }.any()
                    ContactFollowMutationResponse(
                        targetUserId = targetId.toString(),
                        relationship = if (reciprocal) ContactRelationshipState.FOLLOW_BACK else ContactRelationshipState.NONE,
                        serverTimeEpochMillis = Instant.now().toEpochMilli()
                    )
                }
                call.respond(HttpStatusCode.OK, response)
            }
        }
    }
}
