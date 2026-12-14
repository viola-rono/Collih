package com.telefam.company.backend.routes

import com.telefam.company.backend.config.BackendConfig
import com.telefam.company.backend.db.DatabaseFactory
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
import com.telefam.company.backend.security.AuditLogger
import com.telefam.company.backend.security.CryptoPrimitives
import com.telefam.company.backend.security.ProfileSanitizer
import com.telefam.company.backend.security.RateLimitWindow
import com.telefam.company.backend.security.RequestSignatureVerifier
import com.telefam.company.backend.security.SecurityStore
import com.telefam.company.backend.services.TokenService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import java.time.Instant
import java.util.Locale
import java.util.UUID

private fun resolveCountryName(isoCode: String): String {
    val cleanIso = isoCode.trim().uppercase(Locale.ENGLISH)
    if (cleanIso.length != 2) return cleanIso
    val resolved = runCatching {
        Locale.Builder().setRegion(cleanIso).build().getDisplayCountry(Locale.ENGLISH)
    }.getOrNull().orEmpty()
    return resolved.ifBlank { cleanIso }
}

private fun sanitizeSearchQuery(raw: String?): String =
    raw.orEmpty()
        .replace(Regex("[\\p{Cntrl}<>\"'`\\\\]"), "")
        .trim()
        .take(64)

private fun computeRelationship(
    viewerFollowsTarget: Boolean,
    targetFollowsViewer: Boolean
): ContactRelationshipState = when {
    viewerFollowsTarget && targetFollowsViewer -> ContactRelationshipState.FRIENDS
    targetFollowsViewer -> ContactRelationshipState.FOLLOW_BACK
    viewerFollowsTarget -> ContactRelationshipState.FOLLOWING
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
                val (userId, _, _) = call.authorizeAuthenticatedCall(
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService,
                    rateLimitBucketPrefix = "contacts_list",
                    rateLimitMax = 120,
                    rateLimitWindowSeconds = 60L
                ) ?: return@get

                val params = call.request.queryParameters
                val page = (params["page"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
                val pageSize = (params["pageSize"]?.toIntOrNull() ?: 25).coerceIn(1, 50)
                val tab = ContactTabFilter.entries.firstOrNull {
                    it.name.equals(params["tab"], ignoreCase = true)
                } ?: ContactTabFilter.ALL
                val sort = ContactSortOption.entries.firstOrNull {
                    it.name.equals(params["sort"], ignoreCase = true)
                } ?: ContactSortOption.DEFAULT
                val countryFilter = params["country"]?.let { ProfileSanitizer.validateCountryIso(it) }
                val relationshipFilter = ContactRelationshipState.entries.firstOrNull {
                    it.name.equals(params["relationship"], ignoreCase = true)
                }
                val searchQuery = sanitizeSearchQuery(params["q"])
                val searchLower = searchQuery.lowercase(Locale.ENGLISH)
                val nowMillis = System.currentTimeMillis()

                val response = DatabaseFactory.viewerTransaction(userId) {
                    val viewerRow = UsersTable
                        .select(UsersTable.id, UsersTable.countryIso, UsersTable.status)
                        .where { UsersTable.id eq userId }
                        .firstOrNull()
                        ?: return@viewerTransaction null
                    if (viewerRow[UsersTable.status] != "ACTIVE") {
                        return@viewerTransaction null
                    }
                    val viewerCountry = viewerRow[UsersTable.countryIso].uppercase(Locale.ENGLISH)

                    val activeUsers = UsersTable
                        .select(
                            UsersTable.id,
                            UsersTable.displayName,
                            UsersTable.handle,
                            UsersTable.countryIso,
                            UsersTable.avatarUrl,
                            UsersTable.updatedAt
                        )
                        .where { (UsersTable.status eq "ACTIVE") and (UsersTable.id neq userId) }
                        .toList()

                    val viewerFollows = HashSet<UUID>()
                    val followsViewer = HashSet<UUID>()
                    val followeeEdges = HashMap<UUID, MutableSet<UUID>>()
                    val followerEdges = HashMap<UUID, MutableSet<UUID>>()

                    UserFollowsTable.selectAll().forEach { row ->
                        val fId = row[UserFollowsTable.followerId]
                        val tId = row[UserFollowsTable.followeeId]
                        if (fId == userId) {
                            viewerFollows += tId
                        }
                        if (tId == userId) {
                            followsViewer += fId
                        }
                        followeeEdges.getOrPut(fId) { HashSet() }.add(tId)
                        followerEdges.getOrPut(tId) { HashSet() }.add(fId)
                    }

                    val countryOptions = activeUsers
                        .map { it[UsersTable.countryIso].uppercase(Locale.ENGLISH) }
                        .distinct()
                        .map { iso -> CountryOptionDto(iso = iso, name = resolveCountryName(iso)) }
                        .sortedBy { it.name }

                    val allCandidates = activeUsers.map { row ->
                        val targetId = row[UsersTable.id]
                        val targetCountryIso = row[UsersTable.countryIso].uppercase(Locale.ENGLISH)
                        val targetCountryName = resolveCountryName(targetCountryIso)
                        val rel = computeRelationship(
                            viewerFollowsTarget = targetId in viewerFollows,
                            targetFollowsViewer = targetId in followsViewer
                        )
                        val mutuals = viewerFollows.count { mid ->
                            mid != targetId &&
                                (followeeEdges[mid]?.contains(targetId) == true ||
                                    followerEdges[mid]?.contains(targetId) == true)
                        }
                        val updatedMs = row[UsersTable.updatedAt].toEpochMilli()
                        val recencyBonus = when {
                            nowMillis - updatedMs <= 86_400_000L -> 15
                            nowMillis - updatedMs <= 7 * 86_400_000L -> 8
                            else -> 0
                        }
                        val relWeight = when (rel) {
                            ContactRelationshipState.FOLLOW_BACK -> 55
                            ContactRelationshipState.FRIENDS -> 20
                            ContactRelationshipState.FOLLOWING -> 10
                            ContactRelationshipState.NONE -> 0
                        }
                        val sameCountryWeight = if (targetCountryIso == viewerCountry) 35 else 0
                        val mutualWeight = (mutuals * 12).coerceAtMost(60)
                        val suggestionScore = relWeight + sameCountryWeight + mutualWeight + recencyBonus

                        ContactDirectoryItemDto(
                            id = targetId.toString(),
                            displayName = row[UsersTable.displayName],
                            handle = row[UsersTable.handle],
                            avatarUrl = tokenService.signMediaUrl(row[UsersTable.avatarUrl]),
                            countryIso = targetCountryIso,
                            countryName = targetCountryName,
                            relationship = rel,
                            mutualCount = mutuals,
                            suggestionScore = suggestionScore,
                            updatedAtEpochMillis = updatedMs
                        )
                    }

                    val filtered = allCandidates.filter { item ->
                        val tabMatches = when (tab) {
                            ContactTabFilter.ALL -> true
                            ContactTabFilter.FOLLOWERS -> item.relationship == ContactRelationshipState.FOLLOW_BACK ||
                                item.relationship == ContactRelationshipState.FRIENDS
                            ContactTabFilter.FOLLOWING -> item.relationship == ContactRelationshipState.FOLLOWING ||
                                item.relationship == ContactRelationshipState.FRIENDS
                        }
                        val countryMatches = countryFilter == null || item.countryIso.equals(countryFilter, ignoreCase = true)
                        val relMatches = relationshipFilter == null || item.relationship == relationshipFilter
                        val queryMatches = searchLower.isEmpty() ||
                            item.displayName.lowercase(Locale.ENGLISH).contains(searchLower) ||
                            item.handle.lowercase(Locale.ENGLISH).contains(searchLower) ||
                            item.countryName.lowercase(Locale.ENGLISH).contains(searchLower) ||
                            item.countryIso.lowercase(Locale.ENGLISH).contains(searchLower)
                        tabMatches && countryMatches && relMatches && queryMatches
                    }

                    val sorted = when (sort) {
                        ContactSortOption.DEFAULT -> filtered.sortedWith(
                            compareByDescending<ContactDirectoryItemDto> { it.suggestionScore }
                                .thenByDescending { it.updatedAtEpochMillis }
                                .thenBy { it.displayName.lowercase(Locale.ENGLISH) }
                        )
                        ContactSortOption.MUTUALS -> filtered.sortedWith(
                            compareByDescending<ContactDirectoryItemDto> { it.mutualCount }
                                .thenByDescending { it.suggestionScore }
                                .thenBy { it.displayName.lowercase(Locale.ENGLISH) }
                        )
                        ContactSortOption.COUNTRY -> filtered.sortedWith(
                            compareByDescending<ContactDirectoryItemDto> { it.countryIso == viewerCountry }
                                .thenBy { it.countryName.lowercase(Locale.ENGLISH) }
                                .thenByDescending { it.suggestionScore }
                                .thenBy { it.displayName.lowercase(Locale.ENGLISH) }
                        )
                        ContactSortOption.NEWEST -> filtered.sortedWith(
                            compareByDescending<ContactDirectoryItemDto> { it.updatedAtEpochMillis }
                                .thenBy { it.displayName.lowercase(Locale.ENGLISH) }
                        )
                    }

                    val startIndex = (page * pageSize).coerceAtMost(sorted.size)
                    val endIndex = (startIndex + pageSize).coerceAtMost(sorted.size)
                    val pageItems = sorted.subList(startIndex, endIndex)
                    val hasMore = endIndex < sorted.size

                    ContactsPageResponse(
                        items = pageItems,
                        page = page,
                        pageSize = pageSize,
                        hasMore = hasMore,
                        nextPage = if (hasMore) page + 1 else null,
                        syncedAtEpochMillis = nowMillis,
                        availableCountries = countryOptions
                    )
                }

                if (response == null) {
                    call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse(code = "UNAUTHORIZED"))
                    return@get
                }
                call.respond(HttpStatusCode.OK, response)
            }

            post("/{targetUserId}/follow") {
                handleFollowMutation(
                    call = call,
                    follow = true,
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService
                )
            }

            delete("/{targetUserId}/follow") {
                handleFollowMutation(
                    call = call,
                    follow = false,
                    config = config,
                    securityStore = securityStore,
                    signatureVerifier = signatureVerifier,
                    attestationVerifier = attestationVerifier,
                    tokenService = tokenService
                )
            }
        }
    }
}

private suspend fun handleFollowMutation(
    call: ApplicationCall,
    follow: Boolean,
    config: BackendConfig,
    securityStore: SecurityStore,
    signatureVerifier: RequestSignatureVerifier,
    attestationVerifier: AttestationVerifier,
    tokenService: TokenService
) {
    val rawBody = if (follow) call.receiveBoundedText().orEmpty() else ""
    val bodyBytes = rawBody.toByteArray(Charsets.UTF_8)

    val (userId, headers, ipHash) = call.authorizeAuthenticatedCall(
        config = config,
        securityStore = securityStore,
        signatureVerifier = signatureVerifier,
        attestationVerifier = attestationVerifier,
        tokenService = tokenService,
        bodyBytes = bodyBytes,
        rateLimitBucketPrefix = "contacts_follow_gate",
        rateLimitMax = 2000,
        rateLimitWindowSeconds = 60L
    ) ?: return

    val deviceHash = CryptoPrimitives.sha256Hex(headers.deviceId)
    val rl = securityStore.checkMultiWindowLimits(
        listOf(
            RateLimitWindow("follow_min:$userId", limit = 20, windowSeconds = 60L),
            RateLimitWindow("follow_hr:$userId", limit = 120, windowSeconds = 3600L),
            RateLimitWindow("follow_day:$userId", limit = 500, windowSeconds = 86400L)
        )
    )
    if (!rl.allowed) {
        AuditLogger.log(
            eventType = "FOLLOW_RATE_LIMITED",
            severity = "WARN",
            outcome = "RATE_LIMITED",
            detail = "Per-account follow rate limit exceeded",
            userId = userId,
            deviceIdHash = deviceHash,
            ipHash = ipHash
        )
        call.respond(
            HttpStatusCode.TooManyRequests,
            ApiErrorResponse(
                code = "RATE_LIMITED",
                message = "Error has occurred, try again later",
                retryAfterSeconds = rl.retryAfterSeconds
            )
        )
        return
    }

    val targetUuid = call.parameters["targetUserId"]?.let { raw ->
        runCatching { UUID.fromString(raw) }.getOrNull()
    }
    if (targetUuid == null || targetUuid == userId) {
        call.respond(HttpStatusCode.BadRequest, ApiErrorResponse(code = "INVALID_INPUT"))
        return
    }

    val now = Instant.now()
    val mutation = DatabaseFactory.viewerTransaction(userId) {
        val targetRow = UsersTable
            .select(UsersTable.id, UsersTable.status)
            .where { UsersTable.id eq targetUuid }
            .firstOrNull()
        if (targetRow == null || targetRow[UsersTable.status] != "ACTIVE") {
            return@viewerTransaction null
        }

        if (follow) {
            val alreadyFollowing = UserFollowsTable.selectAll()
                .where { (UserFollowsTable.followerId eq userId) and (UserFollowsTable.followeeId eq targetUuid) }
                .any()
            if (!alreadyFollowing) {
                UserFollowsTable.insert {
                    it[followerId] = userId
                    it[followeeId] = targetUuid
                    it[createdAt] = now
                }
            }
        } else {
            UserFollowsTable.deleteWhere {
                (UserFollowsTable.followerId eq userId) and (UserFollowsTable.followeeId eq targetUuid)
            }
        }

        val viewerFollowsTarget = follow
        val targetFollowsViewer = UserFollowsTable.selectAll()
            .where { (UserFollowsTable.followerId eq targetUuid) and (UserFollowsTable.followeeId eq userId) }
            .any()

        val viewerFollowees = UserFollowsTable
            .select(UserFollowsTable.followeeId)
            .where { UserFollowsTable.followerId eq userId }
            .mapTo(HashSet()) { it[UserFollowsTable.followeeId] }

        val targetConnected = UserFollowsTable
            .select(UserFollowsTable.followerId, UserFollowsTable.followeeId)
            .where { (UserFollowsTable.followerId eq targetUuid) or (UserFollowsTable.followeeId eq targetUuid) }
            .flatMapTo(HashSet()) { row ->
                val other = if (row[UserFollowsTable.followerId] == targetUuid) {
                    row[UserFollowsTable.followeeId]
                } else {
                    row[UserFollowsTable.followerId]
                }
                listOf(other)
            }

        val mutuals = viewerFollowees.count { it != targetUuid && it in targetConnected }

        ContactFollowMutationResponse(
            targetUserId = targetUuid.toString(),
            relationship = computeRelationship(viewerFollowsTarget, targetFollowsViewer),
            mutualCount = mutuals,
            serverTimeEpochMillis = System.currentTimeMillis()
        )
    }

    if (mutation == null) {
        call.respond(HttpStatusCode.NotFound, ApiErrorResponse(code = "NOT_FOUND"))
        return
    }

    AuditLogger.log(
        eventType = if (follow) "CONTACT_FOLLOWED" else "CONTACT_UNFOLLOWED",
        severity = "INFO",
        outcome = "UPDATED",
        detail = "${if (follow) "Followed" else "Unfollowed"} user $targetUuid -> ${mutation.relationship.name}",
        userId = userId,
        deviceIdHash = deviceHash,
        ipHash = ipHash
    )
    call.respond(HttpStatusCode.OK, mutation)
}
