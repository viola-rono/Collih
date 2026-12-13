package com.telefam.company.android.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Debug
import java.io.File
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object NativeCoreBridge {
    private val nativeLoaded: Boolean = try {
        System.loadLibrary("telefam_core")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    private external fun nativeValidateAndFormatPhone(
        isoCountry: String,
        dialCode: String,
        rawNumber: String
    ): String?

    private external fun nativeHmacSha256Hex(
        keyBytes: ByteArray,
        messageBytes: ByteArray
    ): String?

    private external fun nativeEvaluateTamperRisk(): Int

    const val RISK_NONE = 0
    const val RISK_DEBUGGER = 1 shl 0
    const val RISK_HOOK_FRAMEWORK = 1 shl 1
    const val RISK_ROOT_OR_JAILBREAK = 1 shl 2
    const val RISK_ENV_INJECTION = 1 shl 3
    const val RISK_APP_MODIFIED = 1 shl 4

    private data class PhoneRule(
        val minLen: Int,
        val maxLen: Int,
        val stripLeadingZero: Boolean,
        val allowedStarts: Set<Char>
    )

    private val countryRules = mapOf(
        "KE" to PhoneRule(9, 9, true, setOf('1', '7')),
        "UG" to PhoneRule(9, 9, true, setOf('3', '4', '7')),
        "TZ" to PhoneRule(9, 9, true, setOf('6', '7')),
        "RW" to PhoneRule(9, 9, true, setOf('7')),
        "ET" to PhoneRule(9, 9, true, setOf('7', '9')),
        "NG" to PhoneRule(10, 10, true, setOf('7', '8', '9')),
        "GH" to PhoneRule(9, 9, true, setOf('2', '3', '5')),
        "ZA" to PhoneRule(9, 9, true, setOf('6', '7', '8')),
        "EG" to PhoneRule(10, 10, true, setOf('1')),
        "US" to PhoneRule(10, 10, false, ('2'..'9').toSet()),
        "CA" to PhoneRule(10, 10, false, ('2'..'9').toSet()),
        "GB" to PhoneRule(10, 10, true, setOf('7')),
        "IN" to PhoneRule(10, 10, true, setOf('6', '7', '8', '9')),
        "DE" to PhoneRule(10, 11, true, setOf('1')),
        "FR" to PhoneRule(9, 9, true, setOf('6', '7')),
        "AE" to PhoneRule(9, 9, true, setOf('5')),
        "SA" to PhoneRule(9, 9, true, setOf('5')),
        "BR" to PhoneRule(10, 11, true, ('1'..'9').toSet()),
        "AU" to PhoneRule(9, 9, true, setOf('4')),
        "JP" to PhoneRule(10, 10, true, setOf('7', '8', '9')),
        "SG" to PhoneRule(8, 8, false, setOf('8', '9'))
    )

    fun validateAndFormatPhone(isoCountry: String, dialCode: String, rawNumber: String): String? {
        if (nativeLoaded) {
            return nativeValidateAndFormatPhone(isoCountry, dialCode, rawNumber)
        }
        val iso = isoCountry.trim().uppercase()
        val dial = dialCode.filter { it.isDigit() }
        if (dial.isEmpty() || dial.length > 3 || dial.startsWith('0')) return null

        var subscriber = rawNumber.filter { it.isDigit() }
        if (subscriber.length > dial.length + 6 && subscriber.startsWith(dial)) {
            subscriber = subscriber.substring(dial.length)
        }

        val rule = countryRules[iso]
        if (rule != null) {
            if (rule.stripLeadingZero && subscriber.length == rule.maxLen + 1 && subscriber.startsWith('0')) {
                subscriber = subscriber.substring(1)
            }
            if (subscriber.length !in rule.minLen..rule.maxLen) return null
            if (rule.allowedStarts.isNotEmpty() && subscriber.first() !in rule.allowedStarts) return null
        } else {
            if (subscriber.startsWith('0')) {
                subscriber = subscriber.substring(1)
            }
            val total = dial.length + subscriber.length
            if (subscriber.length < 5 || total !in 7..15) return null
        }
        val e164 = "+$dial$subscriber"
        return if (e164.matches(Regex("^\\+[1-9][0-9]{6,14}$"))) e164 else null
    }

    fun hmacSha256Hex(keyBytes: ByteArray, messageBytes: ByteArray): String {
        if (nativeLoaded) {
            nativeHmacSha256Hex(keyBytes, messageBytes)?.let { return it }
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
        return mac.doFinal(messageBytes).joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun evaluateTamperRisk(context: Context, isDebugBuild: Boolean): Int {
        var flags = if (nativeLoaded) nativeEvaluateTamperRisk() else evaluateJvmProcRisk()

        if (!isDebugBuild) {
            if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) {
                flags = flags or RISK_DEBUGGER
            }
            val appFlags = context.applicationInfo.flags
            if ((appFlags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                flags = flags or RISK_APP_MODIFIED
            }
            val tags = Build.TAGS
            if (tags != null && tags.contains("test-keys") && !isEmulatorFingerprint()) {
                flags = flags or RISK_ROOT_OR_JAILBREAK
            }
        }

        if (hasRootArtifacts()) {
            flags = flags or RISK_ROOT_OR_JAILBREAK
        }
        if (hasHookFrameworkTraces()) {
            flags = flags or RISK_HOOK_FRAMEWORK
        }
        return flags
    }

    private fun evaluateJvmProcRisk(): Int {
        var flags = RISK_NONE
        runCatching {
            val status = File("/proc/self/status")
            if (status.canRead()) {
                status.useLines { lines ->
                    val tracer = lines.firstOrNull { it.startsWith("TracerPid:") }
                        ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                    if (tracer != 0) flags = flags or RISK_DEBUGGER
                }
            }
            val maps = File("/proc/self/maps")
            if (maps.canRead()) {
                val suspicious = maps.useLines { lines ->
                    lines.any { line ->
                        val lower = line.lowercase()
                        lower.contains("frida") || lower.contains("xposed") ||
                            lower.contains("lsposed") || lower.contains("substrate") ||
                            lower.contains("zygisk")
                    }
                }
                if (suspicious) flags = flags or RISK_HOOK_FRAMEWORK
            }
        }
        if (!System.getenv("LD_PRELOAD").isNullOrEmpty()) {
            flags = flags or RISK_ENV_INJECTION
        }
        return flags
    }

    private fun hasRootArtifacts(): Boolean {
        val paths = arrayOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/system/app/Superuser.apk",
            "/data/local/su",
            "/data/local/bin/su",
            "/data/local/xbin/su",
            "/sbin/magisk"
        )
        return paths.any { runCatching { File(it).exists() }.getOrDefault(false) }
    }

    private fun hasHookFrameworkTraces(): Boolean {
        return runCatching {
            throw Exception("stack_probe")
        }.exceptionOrNull()?.stackTrace?.any { frame ->
            val cls = frame.className.lowercase()
            cls.contains("de.robv.android.xposed") ||
                cls.contains("com.saurik.substrate") ||
                cls.contains("frida")
        } ?: false
    }

    private fun isEmulatorFingerprint(): Boolean {
        return Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.MODEL.contains("Emulator", ignoreCase = true) ||
            Build.MODEL.contains("Android SDK built for", ignoreCase = true) ||
            Build.HARDWARE.contains("ranchu", ignoreCase = true) ||
            Build.HARDWARE.contains("goldfish", ignoreCase = true)
    }
}
