#include "fongkey_core.h"

#include <cstring>

#ifdef FONGKEY_ENABLE_SODIUM
#include <sodium.h>
#endif

namespace {

constexpr uint8_t kBackupMagic[8] = {'F', 'K', 'B', 'A', 'K', '0', '1', 0};
constexpr size_t kHeaderBytes = 56u;  // 8 magic + 4 ops + 4 mem + 16 salt + 24 nonce
constexpr size_t kTagBytes = 16u;     // Poly1305 MAC
static_assert(kHeaderBytes + kTagBytes == FK_BACKUP_OVERHEAD_BYTES, "Header+MAC size mismatch");

inline void writeLe32(uint8_t* p, uint32_t v) {
  p[0] = static_cast<uint8_t>(v & 0xFFu);
  p[1] = static_cast<uint8_t>((v >> 8) & 0xFFu);
  p[2] = static_cast<uint8_t>((v >> 16) & 0xFFu);
  p[3] = static_cast<uint8_t>((v >> 24) & 0xFFu);
}

inline uint32_t readLe32(const uint8_t* p) {
  return static_cast<uint32_t>(p[0]) |
         (static_cast<uint32_t>(p[1]) << 8) |
         (static_cast<uint32_t>(p[2]) << 16) |
         (static_cast<uint32_t>(p[3]) << 24);
}

#ifdef FONGKEY_ENABLE_SODIUM
bool ensureSodiumReady() {
  static bool ready = (sodium_init() >= 0);
  return ready;
}
#endif

}  // namespace

extern "C" {

fk_status_t fk_backup_encrypt(const uint8_t* plaintext, size_t plain_len, const char* password,
                              size_t pass_len, uint8_t* out_buf, size_t out_cap, size_t* out_len) {
#ifndef FONGKEY_ENABLE_SODIUM
  (void)plaintext;
  (void)plain_len;
  (void)password;
  (void)pass_len;
  (void)out_buf;
  (void)out_cap;
  (void)out_len;
  return FK_ERR_NOT_READY;
#else
  if (!password || pass_len == 0u || !out_buf || !out_len) return FK_ERR_INVALID_ARG;
  if (plain_len > 0u && !plaintext) return FK_ERR_INVALID_ARG;
  if (plain_len > 32u * 1024u * 1024u) return FK_ERR_INVALID_ARG;
  if (out_cap < plain_len + FK_BACKUP_OVERHEAD_BYTES) return FK_ERR_OOM;
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;

  constexpr uint32_t kOpsLimit = static_cast<uint32_t>(crypto_pwhash_OPSLIMIT_INTERACTIVE);
  constexpr uint32_t kMemLimit = static_cast<uint32_t>(crypto_pwhash_MEMLIMIT_INTERACTIVE);

  uint8_t* header = out_buf;
  std::memcpy(header, kBackupMagic, 8u);
  writeLe32(header + 8u, kOpsLimit);
  writeLe32(header + 12u, kMemLimit);
  uint8_t* salt = header + 16u;
  uint8_t* nonce = header + 32u;
  randombytes_buf(salt, crypto_pwhash_SALTBYTES);
  randombytes_buf(nonce, crypto_aead_xchacha20poly1305_ietf_NPUBBYTES);

  uint8_t key[crypto_aead_xchacha20poly1305_ietf_KEYBYTES];
  if (crypto_pwhash(key, sizeof(key), password, pass_len, salt, kOpsLimit, kMemLimit,
                    crypto_pwhash_ALG_ARGON2ID13) != 0) {
    sodium_memzero(key, sizeof(key));
    return FK_ERR_OOM;
  }

  unsigned long long cipher_len = 0ULL;
  int rc = crypto_aead_xchacha20poly1305_ietf_encrypt(
      out_buf + kHeaderBytes, &cipher_len,
      plaintext, static_cast<unsigned long long>(plain_len),
      header, kHeaderBytes,
      nullptr, nonce, key);
  sodium_memzero(key, sizeof(key));
  if (rc != 0) {
    sodium_memzero(out_buf, out_cap);
    return FK_ERR_LOAD_FAILED;
  }

  *out_len = kHeaderBytes + static_cast<size_t>(cipher_len);
  return FK_OK;
#endif
}

fk_status_t fk_backup_decrypt(const uint8_t* blob, size_t blob_len, const char* password,
                              size_t pass_len, uint8_t* out_buf, size_t out_cap, size_t* out_len) {
#ifndef FONGKEY_ENABLE_SODIUM
  (void)blob;
  (void)blob_len;
  (void)password;
  (void)pass_len;
  (void)out_buf;
  (void)out_cap;
  (void)out_len;
  return FK_ERR_NOT_READY;
#else
  if (!blob || !password || pass_len == 0u || !out_buf || !out_len) return FK_ERR_INVALID_ARG;
  if (blob_len < FK_BACKUP_OVERHEAD_BYTES || blob_len > 33u * 1024u * 1024u) {
    return FK_ERR_INVALID_ARG;
  }
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;

  if (std::memcmp(blob, kBackupMagic, 8u) != 0) return FK_ERR_LOAD_FAILED;
  uint32_t ops = readLe32(blob + 8u);
  uint32_t mem = readLe32(blob + 12u);
  // Guard against maliciously crafted files demanding huge Argon2id RAM/CPU
  if (ops < 1u || ops > 10u || mem < 8u * 1024u * 1024u || mem > 256u * 1024u * 1024u) {
    return FK_ERR_LOAD_FAILED;
  }

  size_t expected_plain = blob_len - FK_BACKUP_OVERHEAD_BYTES;
  if (out_cap < expected_plain) return FK_ERR_OOM;

  const uint8_t* salt = blob + 16u;
  const uint8_t* nonce = blob + 32u;

  uint8_t key[crypto_aead_xchacha20poly1305_ietf_KEYBYTES];
  if (crypto_pwhash(key, sizeof(key), password, pass_len, salt, ops, mem,
                    crypto_pwhash_ALG_ARGON2ID13) != 0) {
    sodium_memzero(key, sizeof(key));
    return FK_ERR_OOM;
  }

  unsigned long long plain_len = 0ULL;
  int rc = crypto_aead_xchacha20poly1305_ietf_decrypt(
      out_buf, &plain_len, nullptr,
      blob + kHeaderBytes, static_cast<unsigned long long>(blob_len - kHeaderBytes),
      blob, kHeaderBytes,
      nonce, key);
  sodium_memzero(key, sizeof(key));
  if (rc != 0) {
    sodium_memzero(out_buf, out_cap);
    return FK_ERR_LOAD_FAILED;
  }

  *out_len = static_cast<size_t>(plain_len);
  return FK_OK;
#endif
}

fk_status_t fk_ed25519_verify(const uint8_t* msg, size_t msg_len, const uint8_t sig64[64],
                              const uint8_t pk32[32]) {
#ifndef FONGKEY_ENABLE_SODIUM
  (void)msg;
  (void)msg_len;
  (void)sig64;
  (void)pk32;
  return FK_ERR_NOT_READY;
#else
  if (!sig64 || !pk32 || (msg_len > 0u && !msg)) return FK_ERR_INVALID_ARG;
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;
  int rc = crypto_sign_ed25519_verify_detached(sig64, msg, static_cast<unsigned long long>(msg_len),
                                               pk32);
  return (rc == 0) ? FK_OK : FK_ERR_LOAD_FAILED;
#endif
}

}  // extern "C"
