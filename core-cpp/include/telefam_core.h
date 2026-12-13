#ifndef TELEFAM_CORE_H
#define TELEFAM_CORE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef enum {
    TELEFAM_RISK_NONE = 0,
    TELEFAM_RISK_DEBUGGER = 1 << 0,
    TELEFAM_RISK_HOOK_FRAMEWORK = 1 << 1,
    TELEFAM_RISK_ROOT_OR_JAILBREAK = 1 << 2,
    TELEFAM_RISK_ENV_INJECTION = 1 << 3
} TelefamRiskFlags;

/**
 * Validates and normalizes a phone number into E.164 format (+<dial><subscriber>).
 * Returns 1 if valid and writes NUL-terminated E.164 string to out_e164.
 * Returns 0 if invalid.
 */
int telefam_validate_and_format_phone(
    const char* iso_country,
    const char* dial_code,
    const char* raw_number,
    char* out_e164,
    size_t out_capacity
);

/**
 * Computes RFC 2104 HMAC-SHA256 over `message` using `key` and outputs lowercase hex (65 bytes incl NUL).
 * Returns 1 on success, 0 on invalid arguments.
 */
int telefam_hmac_sha256_hex(
    const uint8_t* key,
    size_t key_len,
    const uint8_t* message,
    size_t message_len,
    char* out_hex,
    size_t out_hex_capacity
);

/**
 * Constant-time buffer equality check to prevent timing side channels.
 * Returns 1 if equal, 0 otherwise.
 */
int telefam_constant_time_equals(
    const uint8_t* a,
    size_t a_len,
    const uint8_t* b,
    size_t b_len
);

/**
 * Evaluates native device & process integrity signals.
 * Returns bitmask of TelefamRiskFlags (0 means clean).
 */
uint32_t telefam_evaluate_tamper_risk(void);

#ifdef __cplusplus
}
#endif

#endif // TELEFAM_CORE_H
