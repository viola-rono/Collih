#include "telefam_core.h"

#include <algorithm>
#include <cctype>
#include <cstring>
#include <string>
#include <unordered_map>

namespace {

struct CountryPhoneRule {
    size_t min_nsn_len;
    size_t max_nsn_len;
    bool strip_leading_zero;
    const char* allowed_first_digits; // empty means 1-9
};

const std::unordered_map<std::string, CountryPhoneRule>& countryRules() {
    static const std::unordered_map<std::string, CountryPhoneRule> kRules = {
        {"KE", {9, 9, true, "17"}},          // Kenya +254: 7XXXXXXXX or 1XXXXXXXX
        {"UG", {9, 9, true, "347"}},         // Uganda +256
        {"TZ", {9, 9, true, "67"}},          // Tanzania +255
        {"RW", {9, 9, true, "7"}},           // Rwanda +250
        {"ET", {9, 9, true, "79"}},          // Ethiopia +251
        {"NG", {10, 10, true, "789"}},       // Nigeria +234
        {"GH", {9, 9, true, "235"}},         // Ghana +233
        {"ZA", {9, 9, true, "678"}},         // South Africa +27
        {"EG", {10, 10, true, "1"}},         // Egypt +20
        {"US", {10, 10, false, "23456789"}}, // United States +1
        {"CA", {10, 10, false, "23456789"}}, // Canada +1
        {"GB", {10, 10, true, "7"}},         // United Kingdom +44 mobile
        {"IN", {10, 10, true, "6789"}},      // India +91
        {"DE", {10, 11, true, "1"}},         // Germany +49
        {"FR", {9, 9, true, "67"}},          // France +33
        {"AE", {9, 9, true, "5"}},           // UAE +971
        {"SA", {9, 9, true, "5"}},           // Saudi Arabia +966
        {"BR", {10, 11, true, "123456789"}}, // Brazil +55
        {"AU", {9, 9, true, "4"}},           // Australia +61
        {"JP", {10, 10, true, "789"}},       // Japan +81
        {"SG", {8, 8, false, "89"}}          // Singapore +65
    };
    return kRules;
}

std::string digitsOnly(const char* input) {
    std::string out;
    if (!input) return out;
    for (const char* p = input; *p != '\0'; ++p) {
        if (std::isdigit(static_cast<unsigned char>(*p))) {
            out.push_back(*p);
        }
    }
    return out;
}

std::string upperAscii(const char* input) {
    std::string out;
    if (!input) return out;
    for (const char* p = input; *p != '\0'; ++p) {
        out.push_back(static_cast<char>(std::toupper(static_cast<unsigned char>(*p))));
    }
    return out;
}

} // namespace

extern "C" int telefam_validate_and_format_phone(
    const char* iso_country,
    const char* dial_code,
    const char* raw_number,
    char* out_e164,
    size_t out_capacity
) {
    if (!dial_code || !raw_number || !out_e164 || out_capacity < 8) {
        return 0;
    }

    std::string dial_digits = digitsOnly(dial_code);
    std::string sub_digits = digitsOnly(raw_number);
    std::string iso = upperAscii(iso_country);

    if (dial_digits.empty() || dial_digits.size() > 3 || dial_digits[0] == '0') {
        return 0;
    }

    // If user pasted full E.164 starting with dial code, strip duplicate dial code
    if (sub_digits.size() > dial_digits.size() + 6 &&
        sub_digits.compare(0, dial_digits.size(), dial_digits) == 0) {
        sub_digits = sub_digits.substr(dial_digits.size());
    }

    const auto& rules = countryRules();
    auto it = rules.find(iso);
    if (it != rules.end()) {
        const auto& rule = it->second;
        if (rule.strip_leading_zero && sub_digits.size() == rule.max_nsn_len + 1 && sub_digits[0] == '0') {
            sub_digits = sub_digits.substr(1);
        }
        if (sub_digits.size() < rule.min_nsn_len || sub_digits.size() > rule.max_nsn_len) {
            return 0;
        }
        if (rule.allowed_first_digits[0] != '\0') {
            if (std::strchr(rule.allowed_first_digits, sub_digits[0]) == nullptr) {
                return 0;
            }
        }
    } else {
        // Fallback strict ITU-T E.164 validation for unlisted countries (7..15 total digits)
        if (!sub_digits.empty() && sub_digits[0] == '0') {
            sub_digits = sub_digits.substr(1);
        }
        size_t total_digits = dial_digits.size() + sub_digits.size();
        if (sub_digits.size() < 5 || total_digits < 7 || total_digits > 15) {
            return 0;
        }
    }

    std::string e164 = "+" + dial_digits + sub_digits;
    if (e164.size() + 1 > out_capacity || e164.size() > 16) {
        return 0;
    }
    std::memcpy(out_e164, e164.c_str(), e164.size() + 1);
    return 1;
}
