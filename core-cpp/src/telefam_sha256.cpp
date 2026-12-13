#include "telefam_sha256.hpp"
#include "telefam_core.h"

#include <algorithm>
#include <cstring>

namespace telefam::core {

namespace {
constexpr uint32_t K[64] = {
    0x428a2f98U, 0x71374491U, 0xb5c0fbcfU, 0xe9b5dba5U, 0x3956c25bU, 0x59f111f1U, 0x923f82a4U, 0xab1c5ed5U,
    0xd807aa98U, 0x12835b01U, 0x243185beU, 0x550c7dc3U, 0x72be5d74U, 0x80deb1feU, 0x9bdc06a7U, 0xc19bf174U,
    0xe49b69c1U, 0xefbe4786U, 0x0fc19dc6U, 0x240ca1ccU, 0x2de92c6fU, 0x4a7484aaU, 0x5cb0a9dcU, 0x76f988daU,
    0x983e5152U, 0xa831c66dU, 0xb00327c8U, 0xbf597fc7U, 0xc6e00bf3U, 0xd5a79147U, 0x06ca6351U, 0x14292967U,
    0x27b70a85U, 0x2e1b2138U, 0x4d2c6dfcU, 0x53380d13U, 0x650a7354U, 0x766a0abbU, 0x81c2c92eU, 0x92722c85U,
    0xa2bfe8a1U, 0xa81a664bU, 0xc24b8b70U, 0xc76c51a3U, 0xd192e819U, 0xd6990624U, 0xf40e3585U, 0x106aa070U,
    0x19a4c116U, 0x1e376c08U, 0x2748774cU, 0x34b0bcb5U, 0x391c0cb3U, 0x4ed8aa4aU, 0x5b9cca4fU, 0x682e6ff3U,
    0x748f82eeU, 0x78a5636fU, 0x84c87814U, 0x8cc70208U, 0x90befffaU, 0xa4506cebU, 0xbef9a3f7U, 0xc67178f2U
};

inline uint32_t rotr(uint32_t x, uint32_t n) {
    return (x >> n) | (x << (32 - n));
}

void secureZero(void* ptr, size_t len) {
    volatile uint8_t* p = reinterpret_cast<volatile uint8_t*>(ptr);
    while (len--) {
        *p++ = 0;
    }
}
} // namespace

Sha256::Sha256() : bitlen_(0), buffer_len_(0) {
    state_[0] = 0x6a09e667U;
    state_[1] = 0xbb67ae85U;
    state_[2] = 0x3c6ef372U;
    state_[3] = 0xa54ff53aU;
    state_[4] = 0x510e527fU;
    state_[5] = 0x9b05688cU;
    state_[6] = 0x1f83d9abU;
    state_[7] = 0x5be0cd19U;
    std::memset(buffer_, 0, sizeof(buffer_));
}

void Sha256::transform(const uint8_t block[64]) {
    uint32_t w[64];
    for (int i = 0; i < 16; ++i) {
        w[i] = (static_cast<uint32_t>(block[i * 4]) << 24) |
               (static_cast<uint32_t>(block[i * 4 + 1]) << 16) |
               (static_cast<uint32_t>(block[i * 4 + 2]) << 8) |
               static_cast<uint32_t>(block[i * 4 + 3]);
    }
    for (int i = 16; i < 64; ++i) {
        uint32_t s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >> 3);
        uint32_t s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >> 10);
        w[i] = w[i - 16] + s0 + w[i - 7] + s1;
    }

    uint32_t a = state_[0], b = state_[1], c = state_[2], d = state_[3];
    uint32_t e = state_[4], f = state_[5], g = state_[6], h = state_[7];

    for (int i = 0; i < 64; ++i) {
        uint32_t s1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
        uint32_t ch = (e & f) ^ ((~e) & g);
        uint32_t temp1 = h + s1 + ch + K[i] + w[i];
        uint32_t s0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
        uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
        uint32_t temp2 = s0 + maj;

        h = g;
        g = f;
        f = e;
        e = d + temp1;
        d = c;
        c = b;
        b = a;
        a = temp1 + temp2;
    }

    state_[0] += a;
    state_[1] += b;
    state_[2] += c;
    state_[3] += d;
    state_[4] += e;
    state_[5] += f;
    state_[6] += g;
    state_[7] += h;
    secureZero(w, sizeof(w));
}

void Sha256::update(const uint8_t* data, size_t len) {
    if (!data || len == 0) return;
    for (size_t i = 0; i < len; ++i) {
        buffer_[buffer_len_++] = data[i];
        if (buffer_len_ == 64) {
            transform(buffer_);
            bitlen_ += 512;
            buffer_len_ = 0;
        }
    }
}

std::vector<uint8_t> Sha256::finalize() {
    uint64_t total_bits = bitlen_ + static_cast<uint64_t>(buffer_len_) * 8ULL;
    buffer_[buffer_len_++] = 0x80;
    if (buffer_len_ > 56) {
        while (buffer_len_ < 64) {
            buffer_[buffer_len_++] = 0x00;
        }
        transform(buffer_);
        buffer_len_ = 0;
    }
    while (buffer_len_ < 56) {
        buffer_[buffer_len_++] = 0x00;
    }
    for (int i = 0; i < 8; ++i) {
        buffer_[56 + i] = static_cast<uint8_t>((total_bits >> (56 - i * 8)) & 0xffU);
    }
    transform(buffer_);

    std::vector<uint8_t> out(32);
    for (int i = 0; i < 8; ++i) {
        out[i * 4] = static_cast<uint8_t>((state_[i] >> 24) & 0xffU);
        out[i * 4 + 1] = static_cast<uint8_t>((state_[i] >> 16) & 0xffU);
        out[i * 4 + 2] = static_cast<uint8_t>((state_[i] >> 8) & 0xffU);
        out[i * 4 + 3] = static_cast<uint8_t>(state_[i] & 0xffU);
    }
    secureZero(buffer_, sizeof(buffer_));
    return out;
}

std::vector<uint8_t> Sha256::digest(const uint8_t* data, size_t len) {
    Sha256 ctx;
    ctx.update(data, len);
    return ctx.finalize();
}

std::vector<uint8_t> Sha256::hmac(
    const uint8_t* key,
    size_t key_len,
    const uint8_t* message,
    size_t message_len
) {
    uint8_t k_block[64];
    std::memset(k_block, 0, sizeof(k_block));

    if (key && key_len > 64) {
        std::vector<uint8_t> hashed = digest(key, key_len);
        std::memcpy(k_block, hashed.data(), std::min<size_t>(hashed.size(), 64));
    } else if (key && key_len > 0) {
        std::memcpy(k_block, key, key_len);
    }

    uint8_t o_key_pad[64];
    uint8_t i_key_pad[64];
    for (size_t i = 0; i < 64; ++i) {
        o_key_pad[i] = k_block[i] ^ 0x5cU;
        i_key_pad[i] = k_block[i] ^ 0x36U;
    }

    Sha256 inner;
    inner.update(i_key_pad, 64);
    if (message && message_len > 0) {
        inner.update(message, message_len);
    }
    std::vector<uint8_t> inner_hash = inner.finalize();

    Sha256 outer;
    outer.update(o_key_pad, 64);
    outer.update(inner_hash.data(), inner_hash.size());
    std::vector<uint8_t> result = outer.finalize();

    secureZero(k_block, sizeof(k_block));
    secureZero(o_key_pad, sizeof(o_key_pad));
    secureZero(i_key_pad, sizeof(i_key_pad));
    return result;
}

std::string Sha256::toHex(const std::vector<uint8_t>& bytes) {
    static constexpr char kHex[] = "0123456789abcdef";
    std::string out;
    out.reserve(bytes.size() * 2);
    for (uint8_t b : bytes) {
        out.push_back(kHex[(b >> 4) & 0x0f]);
        out.push_back(kHex[b & 0x0f]);
    }
    return out;
}

bool Sha256::constantTimeEquals(
    const uint8_t* a,
    size_t a_len,
    const uint8_t* b,
    size_t b_len
) {
    if (!a || !b || a_len != b_len) {
        return false;
    }
    volatile uint8_t diff = 0;
    for (size_t i = 0; i < a_len; ++i) {
        diff |= static_cast<uint8_t>(a[i] ^ b[i]);
    }
    return diff == 0;
}

} // namespace telefam::core

extern "C" {

int telefam_hmac_sha256_hex(
    const uint8_t* key,
    size_t key_len,
    const uint8_t* message,
    size_t message_len,
    char* out_hex,
    size_t out_hex_capacity
) {
    if (!out_hex || out_hex_capacity < 65 || (!key && key_len > 0) || (!message && message_len > 0)) {
        return 0;
    }
    auto mac = telefam::core::Sha256::hmac(key, key_len, message, message_len);
    auto hex = telefam::core::Sha256::toHex(mac);
    if (hex.size() + 1 > out_hex_capacity) {
        return 0;
    }
    std::memcpy(out_hex, hex.c_str(), hex.size() + 1);
    return 1;
}

int telefam_constant_time_equals(
    const uint8_t* a,
    size_t a_len,
    const uint8_t* b,
    size_t b_len
) {
    return telefam::core::Sha256::constantTimeEquals(a, a_len, b, b_len) ? 1 : 0;
}

} // extern "C"
