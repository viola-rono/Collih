#include "telefam_core.h"

#include <cassert>
#include <cstring>
#include <iostream>

int main() {
    // 1. RFC 4231 Test Case 2 for HMAC-SHA256
    {
        const char* key = "Jefe";
        const char* data = "what do ya want for nothing?";
        char hex[65] = {0};
        int ok = telefam_hmac_sha256_hex(
            reinterpret_cast<const uint8_t*>(key),
            std::strlen(key),
            reinterpret_cast<const uint8_t*>(data),
            std::strlen(data),
            hex,
            sizeof(hex)
        );
        assert(ok == 1);
        assert(std::strcmp(hex, "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843") == 0);
    }

    // 2. Constant-time comparison
    {
        const uint8_t a[] = {1, 2, 3, 4};
        const uint8_t b[] = {1, 2, 3, 4};
        const uint8_t c[] = {1, 2, 3, 5};
        assert(telefam_constant_time_equals(a, 4, b, 4) == 1);
        assert(telefam_constant_time_equals(a, 4, c, 4) == 0);
        assert(telefam_constant_time_equals(a, 4, b, 3) == 0);
    }

    // 3. Per-country phone validation (Kenya +254)
    {
        char e164[32] = {0};
        assert(telefam_validate_and_format_phone("KE", "+254", "0712 345678", e164, sizeof(e164)) == 1);
        assert(std::strcmp(e164, "+254712345678") == 0);

        assert(telefam_validate_and_format_phone("KE", "+254", "712345678", e164, sizeof(e164)) == 1);
        assert(std::strcmp(e164, "+254712345678") == 0);

        // Invalid length / leading digit for KE
        assert(telefam_validate_and_format_phone("KE", "+254", "512345678", e164, sizeof(e164)) == 0);
        assert(telefam_validate_and_format_phone("KE", "+254", "71234", e164, sizeof(e164)) == 0);
    }

    // 4. Tamper risk probe runs cleanly without crashing
    {
        uint32_t risk = telefam_evaluate_tamper_risk();
        (void)risk;
    }

    std::cout << "All telefam_core C++ tests passed." << std::endl;
    return 0;
}
