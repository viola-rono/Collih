package com.telefam.company.android.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.telefam.company.android.core.NativeCoreBridge
import com.telefam.company.android.security.CachedUserProfile
import com.telefam.company.android.security.KeystoreVault
import com.telefam.company.android.security.PlayIntegrityProvider
import com.telefam.company.android.security.VaultSessionRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.CertificatePinner
import okhttp3.ConnectionSpec
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLPeerUnverifiedException

sealed interface NetworkResult<out T> {
    data class Success<T>(val data: T) : NetworkResult<T>
    data class RateLimited(val retryAfterSeconds: Long) : NetworkResult<Nothing>
    data object PhoneVerificationRequired : NetworkResult<Nothing>
    data object UsernameTaken : NetworkResult<Nothing>
    data object ValidationRejected : NetworkResult<Nothing>
    data object NoInternet : NetworkResult<Nothing>
    data object DeviceBlocked : NetworkResult<Nothing>
    data object Unauthorized : NetworkResult<Nothing>
    data object ServerError : NetworkResult<Nothing>
}

private class ProgressBytesRequestBody(
    private val bytes: ByteArray,
    private val contentType: MediaType,
    private val onProgress: (Int) -> Unit
) : RequestBody() {
    override fun contentType(): MediaType = contentType
    override fun contentLength(): Long = bytes.size.toLong()

    override fun writeTo(sink: BufferedSink) {
        val total = bytes.size.coerceAtLeast(1)
        var offset = 0
        val chunkSize = 8192
        var lastReported = -1
        onProgress(5)
        while (offset < bytes.size) {
            val toWrite = minOf(chunkSize, bytes.size - offset)
            sink.write(bytes, offset, toWrite)
            offset += toWrite
            val pct = ((offset.toLong() * 95L) / total).toInt().coerceIn(5, 95)
            if (pct != lastReported) {
                lastReported = pct
                onProgress(pct)
            }
        }
    }
}

class TelefamNetworkClient(
    private val context: Context,
    private val baseUrl: String,
    private val vault: KeystoreVault,
    private val integrityProvider: PlayIntegrityProvider,
    private val isDebugBuild: Boolean,
    private val pinnedHostname: String = "api.telefam.company"
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val jpegMedia = "image/jpeg".toMediaType()
    private val refreshMutex = Mutex()
    private val keyBootstrapMutex = Mutex()

    @Volatile
    private var cachedDeviceHmacKeyHex: String? = null

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        .certificatePinner(
            CertificatePinner.Builder()
                .add(pinnedHostname, "sha256/47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU=")
                .add(pinnedHostname, "sha256/YLh1dUR9y6Kja30RrAn7JKnbQG/uEtLMkBgFF2Fuihg=")
                .build()
        )
        .build()

    fun resolveMediaUrl(urlOrPath: String?): String? {
        if (urlOrPath.isNullOrBlank()) return null
        return if (urlOrPath.startsWith("/api/") || urlOrPath.startsWith("/")) {
            val fileCandidate = java.io.File(urlOrPath)
            if (fileCandidate.exists()) urlOrPath else "${baseUrl.trimEnd('/')}$urlOrPath"
        } else {
            urlOrPath
        }
    }

    fun isNetworkCurrentlyAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    suspend fun preflightFirebasePhoneOtp(
        request: FirebasePhonePreflightPayload
    ): NetworkResult<FirebasePhonePreflightResult> =
        executeSignedJson("POST", "/api/v1/auth/firebase/otp/preflight", json.encodeToString(request), authenticated = false)

    suspend fun authenticateWithFirebase(
        request: FirebaseAuthExchangePayload
    ): NetworkResult<AuthSessionPayload> =
        executeSignedJson("POST", "/api/v1/auth/firebase", json.encodeToString(request), authenticated = false)

    suspend fun linkPhoneViaFirebase(
        request: FirebasePhoneLinkPayload
    ): NetworkResult<CachedUserProfile> =
        executeSignedJson("POST", "/api/v1/auth/firebase/link-phone", json.encodeToString(request), authenticated = true)

    suspend fun sendOtp(request: SendOtpPayload): NetworkResult<SendOtpResult> =
        executeSignedJson("POST", "/api/v1/auth/otp/send", json.encodeToString(request), authenticated = false)

    suspend fun verifyOtp(request: VerifyOtpPayload): NetworkResult<AuthSessionPayload> =
        executeSignedJson("POST", "/api/v1/auth/otp/verify", json.encodeToString(request), authenticated = false)

    suspend fun verifyGoogleSignIn(request: GoogleSignInPayload): NetworkResult<AuthSessionPayload> =
        executeSignedJson("POST", "/api/v1/auth/google", json.encodeToString(request), authenticated = false)

    suspend fun sendPhoneLinkOtp(request: SendOtpPayload): NetworkResult<SendOtpResult> =
        executeSignedJson("POST", "/api/v1/auth/phone/link/send", json.encodeToString(request), authenticated = true)

    suspend fun verifyPhoneLinkOtp(request: VerifyOtpPayload): NetworkResult<CachedUserProfile> =
        executeSignedJson("POST", "/api/v1/auth/phone/link/verify", json.encodeToString(request), authenticated = true)

    suspend fun fetchHomeOverview(): NetworkResult<HomeOverviewPayload> =
        executeSignedJson("GET", "/api/v1/home/overview", "", authenticated = true, allowRetryOnNetworkDrop = true)

    suspend fun fetchMyProfile(): NetworkResult<CachedUserProfile> =
        executeSignedJson("GET", "/api/v1/me/profile", "", authenticated = true, allowRetryOnNetworkDrop = true)

    suspend fun updateProfile(payload: UpdateProfilePayload, riskSignal: Int = 0): NetworkResult<CachedUserProfile> =
        executeSignedJson(
            method = "PATCH",
            path = "/api/v1/me/profile",
            bodyJson = json.encodeToString(payload),
            authenticated = true,
            riskSignal = riskSignal
        )

    suspend fun uploadAvatar(
        jpegBytes: ByteArray,
        riskSignal: Int = 0,
        onProgress: (Int) -> Unit = {}
    ): NetworkResult<MediaUploadResult> =
        executeSignedBinaryPost(
            path = "/api/v1/me/media/avatar",
            bytes = jpegBytes,
            riskSignal = riskSignal,
            onProgress = onProgress
        )

    suspend fun uploadBackground(
        jpegBytes: ByteArray,
        slotIndex: Int? = null,
        riskSignal: Int = 0,
        onProgress: (Int) -> Unit = {}
    ): NetworkResult<MediaUploadResult> {
        val path = if (slotIndex != null) "/api/v1/me/media/background?slot=$slotIndex" else "/api/v1/me/media/background"
        return executeSignedBinaryPost(
            path = path,
            bytes = jpegBytes,
            riskSignal = riskSignal,
            onProgress = onProgress
        )
    }

    suspend fun deleteBackground(slotIndex: Int): NetworkResult<CachedUserProfile> =
        executeSignedJson(
            method = "DELETE",
            path = "/api/v1/me/media/background/$slotIndex",
            bodyJson = "",
            authenticated = true
        )

    suspend fun fetchContacts(
        tab: ContactTabFilter = ContactTabFilter.ALL,
        query: String = "",
        countryIso: String? = null,
        relationship: ContactRelationshipState? = null,
        sort: ContactSortOption = ContactSortOption.DEFAULT,
        page: Int = 0,
        pageSize: Int = 25
    ): NetworkResult<ContactsPagePayload> {
        val params = buildList {
            add("tab=${tab.name}")
            if (query.isNotBlank()) {
                add("q=${java.net.URLEncoder.encode(query.trim(), "UTF-8")}")
            }
            if (!countryIso.isNullOrBlank()) {
                add("country=${java.net.URLEncoder.encode(countryIso.trim().uppercase(), "UTF-8")}")
            }
            if (relationship != null) {
                add("relationship=${relationship.name}")
            }
            add("sort=${sort.name}")
            add("page=${page.coerceAtLeast(0)}")
            add("pageSize=${pageSize.coerceIn(1, 50)}")
        }
        return executeSignedJson(
            method = "GET",
            path = "/api/v1/contacts?${params.joinToString("&")}",
            bodyJson = "",
            authenticated = true,
            allowRetryOnNetworkDrop = true
        )
    }

    suspend fun followUser(targetUserId: String): NetworkResult<ContactFollowMutationPayload> =
        executeSignedJson(
            method = "POST",
            path = "/api/v1/contacts/$targetUserId/follow",
            bodyJson = "",
            authenticated = true,
            allowRetryOnNetworkDrop = false
        )

    suspend fun unfollowUser(targetUserId: String): NetworkResult<ContactFollowMutationPayload> =
        executeSignedJson(
            method = "DELETE",
            path = "/api/v1/contacts/$targetUserId/follow",
            bodyJson = "",
            authenticated = true,
            allowRetryOnNetworkDrop = false
        )

    suspend fun logout(): NetworkResult<Unit> {
        val result: NetworkResult<Map<String, Boolean>> = executeSignedJson(
            method = "POST",
            path = "/api/v1/auth/logout",
            bodyJson = "",
            authenticated = true
        )
        return when (result) {
            is NetworkResult.Success -> NetworkResult.Success(Unit)
            is NetworkResult.RateLimited -> NetworkResult.RateLimited(result.retryAfterSeconds)
            NetworkResult.PhoneVerificationRequired -> NetworkResult.PhoneVerificationRequired
            NetworkResult.UsernameTaken -> NetworkResult.UsernameTaken
            NetworkResult.ValidationRejected -> NetworkResult.ValidationRejected
            NetworkResult.NoInternet -> NetworkResult.NoInternet
            NetworkResult.DeviceBlocked -> NetworkResult.DeviceBlocked
            NetworkResult.Unauthorized -> NetworkResult.Unauthorized
            NetworkResult.ServerError -> NetworkResult.ServerError
        }
    }

    suspend fun refreshSessionIfNeeded(force: Boolean = false): NetworkResult<VaultSessionRecord> =
        refreshMutex.withLock {
            val existing = vault.loadSession() ?: return@withLock NetworkResult.Unauthorized
            val now = System.currentTimeMillis() / 1000L
            if (!force && existing.expiresAtEpochSeconds - now > 90L) {
                return@withLock NetworkResult.Success(existing)
            }

            val body = json.encodeToString(RefreshPayload(existing.refreshToken))
            when (val res = executeSignedJson<AuthSessionPayload>("POST", "/api/v1/auth/refresh", body, authenticated = false)) {
                is NetworkResult.Success -> {
                    val updated = VaultSessionRecord(
                        accessToken = res.data.accessToken,
                        refreshToken = res.data.refreshToken,
                        expiresAtEpochSeconds = (System.currentTimeMillis() / 1000L) + res.data.expiresInSeconds,
                        deviceHmacKeyHex = cachedDeviceHmacKeyHex ?: existing.deviceHmacKeyHex,
                        user = res.data.user,
                        needsServerSync = false,
                        lastSyncedEpochMillis = System.currentTimeMillis()
                    )
                    vault.saveSession(updated)
                    NetworkResult.Success(updated)
                }
                NetworkResult.Unauthorized -> {
                    vault.clearSession()
                    NetworkResult.Unauthorized
                }
                NetworkResult.NoInternet -> {
                    vault.saveSession(existing.copy(needsServerSync = true))
                    NetworkResult.NoInternet
                }
                is NetworkResult.RateLimited -> NetworkResult.RateLimited(res.retryAfterSeconds)
                NetworkResult.DeviceBlocked -> NetworkResult.DeviceBlocked
                else -> NetworkResult.ServerError
            }
        }

    private suspend fun ensureDeviceHmacKey(deviceId: String, tamperFlags: Int): String? {
        cachedDeviceHmacKeyHex?.takeIf { it.isNotBlank() }?.let { return it }
        vault.loadSession()?.deviceHmacKeyHex?.takeIf { it.isNotBlank() }?.let {
            cachedDeviceHmacKeyHex = it
            return it
        }
        return keyBootstrapMutex.withLock {
            cachedDeviceHmacKeyHex?.takeIf { it.isNotBlank() }?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val nonce = UUID.randomUUID().toString().replace("-", "")
                val attestation = integrityProvider.fetchIntegrityToken(nonce).orEmpty()
                val body = json.encodeToString(DeviceKeyBootstrapPayload(deviceId = deviceId, platform = "android"))
                val req = Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/api/v1/security/device-key")
                    .post(body.toRequestBody(jsonMedia))
                    .header("X-Telefam-Nonce", nonce)
                    .header("X-Telefam-Tamper-Flags", tamperFlags.toString())
                    .header("X-Telefam-Attestation", attestation)
                    .build()
                runCatching {
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val parsed = json.decodeFromString<DeviceKeyBootstrapResult>(resp.body?.string().orEmpty())
                        cachedDeviceHmacKeyHex = parsed.deviceKeyHex
                        parsed.deviceKeyHex
                    }
                }.getOrNull()
            }
        }
    }

    private suspend inline fun <reified T> executeSignedJson(
        method: String,
        path: String,
        bodyJson: String,
        authenticated: Boolean,
        allowRetryOnNetworkDrop: Boolean = false,
        riskSignal: Int = 0
    ): NetworkResult<T> {
        val bodyBytes = if (method == "GET" || method == "DELETE" || bodyJson.isEmpty()) {
            ByteArray(0)
        } else {
            bodyJson.toByteArray(Charsets.UTF_8)
        }
        return executeSignedRaw(
            method = method,
            path = path,
            bodyBytes = bodyBytes,
            authenticated = authenticated,
            allowRetryOnNetworkDrop = allowRetryOnNetworkDrop,
            riskSignal = riskSignal
        ) {
            when (method) {
                "GET" -> get()
                "DELETE" -> delete()
                "PATCH" -> patch(bodyJson.toRequestBody(jsonMedia))
                else -> post(bodyJson.toRequestBody(jsonMedia))
            }
        }
    }

    private suspend inline fun <reified T> executeSignedBinaryPost(
        path: String,
        bytes: ByteArray,
        riskSignal: Int = 0,
        noinline onProgress: (Int) -> Unit = {}
    ): NetworkResult<T> = executeSignedRaw(
        method = "POST",
        path = path,
        bodyBytes = bytes,
        authenticated = true,
        allowRetryOnNetworkDrop = false,
        riskSignal = riskSignal
    ) {
        post(ProgressBytesRequestBody(bytes, jpegMedia, onProgress))
    }

    private suspend inline fun <reified T> executeSignedRaw(
        method: String,
        path: String,
        bodyBytes: ByteArray,
        authenticated: Boolean,
        allowRetryOnNetworkDrop: Boolean,
        riskSignal: Int,
        crossinline configureMethod: Request.Builder.() -> Request.Builder
    ): NetworkResult<T> = withContext(Dispatchers.IO) {
        val tamperFlags = NativeCoreBridge.evaluateTamperRisk(context, isDebugBuild)
        if (tamperFlags != NativeCoreBridge.RISK_NONE) {
            return@withContext NetworkResult.DeviceBlocked
        }

        if (!isNetworkCurrentlyAvailable()) {
            return@withContext NetworkResult.NoInternet
        }

        val deviceId = vault.getOrCreateHardwareDeviceId()
        val hmacKeyHex = ensureDeviceHmacKey(deviceId, tamperFlags)
            ?: return@withContext if (!isNetworkCurrentlyAvailable()) NetworkResult.NoInternet else NetworkResult.ServerError

        var accessToken: String? = null
        if (authenticated) {
            when (val ref = refreshSessionIfNeeded(force = false)) {
                is NetworkResult.Success -> accessToken = ref.data.accessToken
                is NetworkResult.NoInternet -> return@withContext NetworkResult.NoInternet
                is NetworkResult.Unauthorized -> return@withContext NetworkResult.Unauthorized
                is NetworkResult.DeviceBlocked -> return@withContext NetworkResult.DeviceBlocked
                else -> return@withContext NetworkResult.ServerError
            }
        }

        val signingPath = path.substringBefore("?")
        val maxAttempts = if (allowRetryOnNetworkDrop) 2 else 1
        var attempt = 0
        while (attempt < maxAttempts) {
            attempt++
            val nonce = UUID.randomUUID().toString().replace("-", "")
            val timestamp = System.currentTimeMillis() / 1000L
            val bodySha256 = NativeCoreBridge.sha256Hex(bodyBytes)
            val canonical = "$method\n$signingPath\n$timestamp\n$nonce\n$deviceId\n$bodySha256"
            val signatureHex = NativeCoreBridge.hmacSha256Hex(
                hmacKeyHex.toByteArray(Charsets.UTF_8),
                canonical.toByteArray(Charsets.UTF_8)
            )
            val attestation = integrityProvider.fetchIntegrityToken(nonce).orEmpty()

            val builder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}$path")
                .header("X-Telefam-Device-Id", deviceId)
                .header("X-Telefam-Timestamp", timestamp.toString())
                .header("X-Telefam-Nonce", nonce)
                .header("X-Telefam-Signature", signatureHex)
                .header("X-Telefam-Platform", "android")
                .header("X-Telefam-Tamper-Flags", tamperFlags.toString())
                .header("X-Telefam-Attestation", attestation)

            if (riskSignal != 0) {
                builder.header("X-Telefam-Risk-Signal", riskSignal.toString())
            }
            if (accessToken != null) {
                builder.header("Authorization", "Bearer $accessToken")
            }
            builder.configureMethod()

            try {
                client.newCall(builder.build()).execute().use { resp ->
                    val rawBody = resp.body?.string().orEmpty()
                    when (resp.code) {
                        in 200..299 -> {
                            return@withContext runCatching {
                                NetworkResult.Success(json.decodeFromString<T>(rawBody))
                            }.getOrElse {
                                NetworkResult.ServerError
                            }
                        }
                        400 -> return@withContext NetworkResult.ValidationRejected
                        401 -> {
                            if (authenticated && attempt == 1) {
                                when (val refreshed = refreshSessionIfNeeded(force = true)) {
                                    is NetworkResult.Success -> {
                                        accessToken = refreshed.data.accessToken
                                        continue
                                    }
                                    is NetworkResult.NoInternet -> return@withContext NetworkResult.NoInternet
                                    is NetworkResult.Unauthorized -> return@withContext NetworkResult.Unauthorized
                                    else -> return@withContext NetworkResult.ServerError
                                }
                            }
                            return@withContext NetworkResult.Unauthorized
                        }
                        403 -> return@withContext NetworkResult.DeviceBlocked
                        409 -> return@withContext NetworkResult.UsernameTaken
                        428 -> return@withContext NetworkResult.PhoneVerificationRequired
                        429 -> {
                            val retry = runCatching {
                                json.decodeFromString<ApiErrorPayload>(rawBody).retryAfterSeconds
                            }.getOrNull() ?: 3600L
                            return@withContext NetworkResult.RateLimited(retry)
                        }
                        else -> return@withContext NetworkResult.ServerError
                    }
                }
            } catch (_: SSLPeerUnverifiedException) {
                return@withContext NetworkResult.DeviceBlocked
            } catch (_: UnknownHostException) {
                if (!isNetworkCurrentlyAvailable()) return@withContext NetworkResult.NoInternet
                if (attempt >= maxAttempts) return@withContext NetworkResult.NoInternet
            } catch (_: ConnectException) {
                if (!isNetworkCurrentlyAvailable()) return@withContext NetworkResult.NoInternet
                if (attempt >= maxAttempts) return@withContext NetworkResult.ServerError
            } catch (_: SocketTimeoutException) {
                if (!isNetworkCurrentlyAvailable()) return@withContext NetworkResult.NoInternet
                if (attempt >= maxAttempts) return@withContext NetworkResult.NoInternet
            } catch (_: IOException) {
                if (!isNetworkCurrentlyAvailable()) return@withContext NetworkResult.NoInternet
                if (attempt >= maxAttempts) return@withContext NetworkResult.ServerError
            }
        }
        NetworkResult.ServerError
    }
}
