package com.telefam.company.backend.security

import io.lettuce.core.RedisClient
import io.lettuce.core.ScriptOutputType
import io.lettuce.core.SetArgs
import io.lettuce.core.api.StatefulRedisConnection
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

data class RateLimitDecision(
    val allowed: Boolean,
    val retryAfterSeconds: Long
)

data class RateLimitWindow(
    val key: String,
    val limit: Int,
    val windowSeconds: Long
)

interface SecurityStore {
    fun checkAndIncrementOtpBuckets(
        deviceHash: String,
        ipHash: String,
        phoneHash: String,
        maxPerHour: Int = 2,
        windowSeconds: Long = 3600L
    ): RateLimitDecision

    fun checkRateLimit(
        key: String,
        limit: Int,
        windowSeconds: Long
    ): RateLimitDecision

    fun checkMultiWindowLimits(windows: List<RateLimitWindow>): RateLimitDecision

    fun consumeNonceIfFresh(nonce: String, ttlSeconds: Long): Boolean
    fun revokeSessionTokenId(jti: String, ttlSeconds: Long)
    fun isSessionTokenRevoked(jti: String): Boolean
}

class RedisSecurityStore(redisUrl: String) : SecurityStore, AutoCloseable {
    private val client: RedisClient = RedisClient.create(redisUrl)
    private val connection: StatefulRedisConnection<String, String> = client.connect()

    // Atomic Lua script checking all 3 buckets before incrementing any of them
    private val multiBucketScript = """
        local limit = tonumber(ARGV[1])
        local windowMs = tonumber(ARGV[2])
        local maxTtl = 0
        for i = 1, 3 do
            local current = tonumber(redis.call('GET', KEYS[i]) or '0')
            if current >= limit then
                local ttl = redis.call('PTTL', KEYS[i])
                if ttl > maxTtl then maxTtl = ttl end
            end
        end
        if maxTtl > 0 then
            return {0, math.ceil(maxTtl / 1000)}
        end
        for i = 1, 3 do
            local nextVal = redis.call('INCR', KEYS[i])
            if nextVal == 1 then
                redis.call('PEXPIRE', KEYS[i], windowMs)
            end
        end
        return {1, 0}
    """.trimIndent()

    private val singleBucketScript = """
        local limit = tonumber(ARGV[1])
        local windowMs = tonumber(ARGV[2])
        local current = tonumber(redis.call('GET', KEYS[1]) or '0')
        if current >= limit then
            local ttl = redis.call('PTTL', KEYS[1])
            return {0, math.max(1, math.ceil(ttl / 1000))}
        end
        local nextVal = redis.call('INCR', KEYS[1])
        if nextVal == 1 then
            redis.call('PEXPIRE', KEYS[1], windowMs)
        end
        return {1, 0}
    """.trimIndent()

    override fun checkAndIncrementOtpBuckets(
        deviceHash: String,
        ipHash: String,
        phoneHash: String,
        maxPerHour: Int,
        windowSeconds: Long
    ): RateLimitDecision {
        val sync = connection.sync()
        val keys = arrayOf(
            "rl:otp:device:$deviceHash",
            "rl:otp:ip:$ipHash",
            "rl:otp:phone:$phoneHash"
        )
        val res = sync.eval<List<Long>>(
            multiBucketScript,
            ScriptOutputType.MULTI,
            keys,
            maxPerHour.toString(),
            (windowSeconds * 1000L).toString()
        )
        val allowed = (res.getOrNull(0) ?: 0L) == 1L
        val retryAfter = res.getOrNull(1) ?: windowSeconds
        return RateLimitDecision(allowed = allowed, retryAfterSeconds = max(0L, retryAfter))
    }

    private val multiWindowVariableScript = """
        local count = #KEYS
        local maxTtl = 0
        for i = 1, count do
            local limit = tonumber(ARGV[(i - 1) * 2 + 1])
            local current = tonumber(redis.call('GET', KEYS[i]) or '0')
            if current >= limit then
                local ttl = redis.call('PTTL', KEYS[i])
                if ttl > maxTtl then maxTtl = ttl end
            end
        end
        if maxTtl > 0 then
            return {0, math.max(1, math.ceil(maxTtl / 1000))}
        end
        for i = 1, count do
            local windowMs = tonumber(ARGV[(i - 1) * 2 + 2])
            local nextVal = redis.call('INCR', KEYS[i])
            if nextVal == 1 then
                redis.call('PEXPIRE', KEYS[i], windowMs)
            end
        end
        return {1, 0}
    """.trimIndent()

    override fun checkRateLimit(key: String, limit: Int, windowSeconds: Long): RateLimitDecision {
        val sync = connection.sync()
        val res = sync.eval<List<Long>>(
            singleBucketScript,
            ScriptOutputType.MULTI,
            arrayOf("rl:gen:$key"),
            limit.toString(),
            (windowSeconds * 1000L).toString()
        )
        val allowed = (res.getOrNull(0) ?: 0L) == 1L
        val retryAfter = res.getOrNull(1) ?: windowSeconds
        return RateLimitDecision(allowed = allowed, retryAfterSeconds = max(0L, retryAfter))
    }

    override fun checkMultiWindowLimits(windows: List<RateLimitWindow>): RateLimitDecision {
        if (windows.isEmpty()) return RateLimitDecision(true, 0L)
        val sync = connection.sync()
        val keys = windows.map { "rl:mw:${it.key}" }.toTypedArray()
        val args = windows.flatMap { listOf(it.limit.toString(), (it.windowSeconds * 1000L).toString()) }.toTypedArray()
        val res = sync.eval<List<Long>>(
            multiWindowVariableScript,
            ScriptOutputType.MULTI,
            keys,
            *args
        )
        val allowed = (res.getOrNull(0) ?: 0L) == 1L
        val retryAfter = res.getOrNull(1) ?: 60L
        return RateLimitDecision(allowed = allowed, retryAfterSeconds = max(0L, retryAfter))
    }

    override fun consumeNonceIfFresh(nonce: String, ttlSeconds: Long): Boolean {
        val sync = connection.sync()
        val result = sync.set("nonce:$nonce", "1", SetArgs.Builder.nx().ex(ttlSeconds))
        return result == "OK"
    }

    override fun revokeSessionTokenId(jti: String, ttlSeconds: Long) {
        connection.sync().set("revoked:jti:$jti", "1", SetArgs.Builder.ex(max(1L, ttlSeconds)))
    }

    override fun isSessionTokenRevoked(jti: String): Boolean =
        connection.sync().exists("revoked:jti:$jti") > 0

    override fun close() {
        connection.close()
        client.shutdown()
    }
}

class InMemorySecurityStore(
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) : SecurityStore {
    private data class Bucket(var count: Int, var expiresAtMillis: Long)

    private val buckets = ConcurrentHashMap<String, Bucket>()
    private val nonces = ConcurrentHashMap<String, Long>()
    private val revoked = ConcurrentHashMap<String, Long>()

    @Synchronized
    override fun checkAndIncrementOtpBuckets(
        deviceHash: String,
        ipHash: String,
        phoneHash: String,
        maxPerHour: Int,
        windowSeconds: Long
    ): RateLimitDecision {
        val now = clockMillis()
        val windowMs = windowSeconds * 1000L
        val keys = listOf(
            "rl:otp:device:$deviceHash",
            "rl:otp:ip:$ipHash",
            "rl:otp:phone:$phoneHash"
        )
        var maxRetryMs = 0L
        for (k in keys) {
            val existing = buckets[k]
            if (existing != null && existing.expiresAtMillis > now) {
                if (existing.count >= maxPerHour) {
                    maxRetryMs = max(maxRetryMs, existing.expiresAtMillis - now)
                }
            }
        }
        if (maxRetryMs > 0L) {
            return RateLimitDecision(false, (maxRetryMs + 999L) / 1000L)
        }
        for (k in keys) {
            val existing = buckets[k]
            if (existing == null || existing.expiresAtMillis <= now) {
                buckets[k] = Bucket(1, now + windowMs)
            } else {
                existing.count += 1
            }
        }
        return RateLimitDecision(true, 0L)
    }

    @Synchronized
    override fun checkRateLimit(key: String, limit: Int, windowSeconds: Long): RateLimitDecision {
        val now = clockMillis()
        val windowMs = windowSeconds * 1000L
        val fullKey = "rl:gen:$key"
        val existing = buckets[fullKey]
        if (existing != null && existing.expiresAtMillis > now) {
            if (existing.count >= limit) {
                val retry = max(1L, (existing.expiresAtMillis - now + 999L) / 1000L)
                return RateLimitDecision(false, retry)
            }
            existing.count += 1
            return RateLimitDecision(true, 0L)
        }
        buckets[fullKey] = Bucket(1, now + windowMs)
        return RateLimitDecision(true, 0L)
    }

    @Synchronized
    override fun checkMultiWindowLimits(windows: List<RateLimitWindow>): RateLimitDecision {
        if (windows.isEmpty()) return RateLimitDecision(true, 0L)
        val now = clockMillis()
        var maxRetryMs = 0L
        for (window in windows) {
            val existing = buckets["rl:mw:${window.key}"]
            if (existing != null && existing.expiresAtMillis > now && existing.count >= window.limit) {
                maxRetryMs = max(maxRetryMs, existing.expiresAtMillis - now)
            }
        }
        if (maxRetryMs > 0L) {
            return RateLimitDecision(false, max(1L, (maxRetryMs + 999L) / 1000L))
        }
        for (window in windows) {
            val fullKey = "rl:mw:${window.key}"
            val existing = buckets[fullKey]
            val windowMs = window.windowSeconds * 1000L
            if (existing == null || existing.expiresAtMillis <= now) {
                buckets[fullKey] = Bucket(1, now + windowMs)
            } else {
                existing.count += 1
            }
        }
        return RateLimitDecision(true, 0L)
    }

    @Synchronized
    override fun consumeNonceIfFresh(nonce: String, ttlSeconds: Long): Boolean {
        val now = clockMillis()
        nonces.entries.removeIf { it.value <= now }
        val existing = nonces[nonce]
        if (existing != null && existing > now) return false
        nonces[nonce] = now + ttlSeconds * 1000L
        return true
    }

    override fun revokeSessionTokenId(jti: String, ttlSeconds: Long) {
        revoked[jti] = clockMillis() + max(1L, ttlSeconds) * 1000L
    }

    override fun isSessionTokenRevoked(jti: String): Boolean {
        val exp = revoked[jti] ?: return false
        if (exp <= clockMillis()) {
            revoked.remove(jti)
            return false
        }
        return true
    }
}
