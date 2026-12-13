#ifndef TELEFAM_SHA256_HPP
#define TELEFAM_SHA256_HPP

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace telefam::core {

class Sha256 {
public:
    Sha256();
    void update(const uint8_t* data, size_t len);
    std::vector<uint8_t> finalize();

    static std::vector<uint8_t> digest(const uint8_t* data, size_t len);
    static std::vector<uint8_t> hmac(
        const uint8_t* key,
        size_t key_len,
        const uint8_t* message,
        size_t message_len
    );
    static std::string toHex(const std::vector<uint8_t>& bytes);
    static bool constantTimeEquals(
        const uint8_t* a,
        size_t a_len,
        const uint8_t* b,
        size_t b_len
    );

private:
    void transform(const uint8_t block[64]);
    uint32_t state_[8];
    uint64_t bitlen_;
    uint8_t buffer_[64];
    size_t buffer_len_;
};

} // namespace telefam::core

#endif // TELEFAM_SHA256_HPP
