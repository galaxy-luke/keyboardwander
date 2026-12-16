#include "keyboard_wander_core.h"

#include <cstdio>
#include <cstring>
#include <vector>

#ifdef KEYBOARD_WANDER_ENABLE_SODIUM
#include <sodium.h>
#endif

#ifdef KEYBOARD_WANDER_ENABLE_BLAKE3
#include <blake3.h>
#endif

#ifdef KEYBOARD_WANDER_ENABLE_MLDSA65
extern "C" {
int pqcrystals_ml_dsa_65_ref_keypair(uint8_t* pk, uint8_t* sk);
int pqcrystals_ml_dsa_65_ref_signature(uint8_t* sig, size_t* siglen,
                                       const uint8_t* m, size_t mlen,
                                       const uint8_t* ctx, size_t ctxlen,
                                       const uint8_t* sk);
int pqcrystals_ml_dsa_65_ref_verify(const uint8_t* sig, size_t siglen,
                                    const uint8_t* m, size_t mlen,
                                    const uint8_t* ctx, size_t ctxlen,
                                    const uint8_t* pk);
}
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

#ifdef KEYBOARD_WANDER_ENABLE_SODIUM
bool ensureSodiumReady() {
  static bool ready = (sodium_init() >= 0);
  return ready;
}
#endif

}  // namespace

extern "C" {

fk_status_t fk_backup_encrypt(const uint8_t* plaintext, size_t plain_len, const char* password,
                              size_t pass_len, uint8_t* out_buf, size_t out_cap, size_t* out_len) {
#ifndef KEYBOARD_WANDER_ENABLE_SODIUM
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
#ifndef KEYBOARD_WANDER_ENABLE_SODIUM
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
  // Guard against maliciously crafted files demanding huge Argon2id RAM/CPU (hard 128 MiB / ops<=4 cap)
  if (ops < 1u || ops > 4u || mem < 8u * 1024u * 1024u || mem > 128u * 1024u * 1024u) {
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
#ifndef KEYBOARD_WANDER_ENABLE_SODIUM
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

fk_status_t fk_blake3_512(const uint8_t* data, size_t len, uint8_t out64[64]) {
#ifndef KEYBOARD_WANDER_ENABLE_BLAKE3
  (void)data; (void)len; (void)out64;
  return FK_ERR_NOT_READY;
#else
  if (!out64 || (len > 0u && !data)) return FK_ERR_INVALID_ARG;
  blake3_hasher hasher;
  blake3_hasher_init(&hasher);
  if (len > 0u) blake3_hasher_update(&hasher, data, len);
  blake3_hasher_finalize(&hasher, out64, 64u);
  return FK_OK;
#endif
}

fk_status_t fk_blake3_512_file(const char* path, uint8_t out64[64]) {
#ifndef KEYBOARD_WANDER_ENABLE_BLAKE3
  (void)path; (void)out64;
  return FK_ERR_NOT_READY;
#else
  if (!path || !out64) return FK_ERR_INVALID_ARG;
  std::FILE* fp = std::fopen(path, "rb");
  if (!fp) return FK_ERR_LOAD_FAILED;
  blake3_hasher hasher;
  blake3_hasher_init(&hasher);
  std::vector<uint8_t> buf(65536u);
  size_t n = 0;
  while ((n = std::fread(buf.data(), 1u, buf.size(), fp)) > 0u) {
    blake3_hasher_update(&hasher, buf.data(), n);
  }
  bool err = (std::ferror(fp) != 0);
  std::fclose(fp);
  if (err) return FK_ERR_LOAD_FAILED;
  blake3_hasher_finalize(&hasher, out64, 64u);
  return FK_OK;
#endif
}

fk_status_t fk_sha512(const uint8_t* data, size_t len, uint8_t out64[64]) {
#ifndef KEYBOARD_WANDER_ENABLE_SODIUM
  (void)data; (void)len; (void)out64;
  return FK_ERR_NOT_READY;
#else
  if (!out64 || (len > 0u && !data)) return FK_ERR_INVALID_ARG;
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;
  crypto_hash_sha512(out64, data, static_cast<unsigned long long>(len));
  return FK_OK;
#endif
}

fk_status_t fk_sha512_file(const char* path, uint8_t out64[64]) {
#ifndef KEYBOARD_WANDER_ENABLE_SODIUM
  (void)path; (void)out64;
  return FK_ERR_NOT_READY;
#else
  if (!path || !out64) return FK_ERR_INVALID_ARG;
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;
  std::FILE* fp = std::fopen(path, "rb");
  if (!fp) return FK_ERR_LOAD_FAILED;
  crypto_hash_sha512_state st;
  crypto_hash_sha512_init(&st);
  std::vector<uint8_t> buf(65536u);
  size_t n = 0;
  while ((n = std::fread(buf.data(), 1u, buf.size(), fp)) > 0u) {
    crypto_hash_sha512_update(&st, buf.data(), static_cast<unsigned long long>(n));
  }
  bool err = (std::ferror(fp) != 0);
  std::fclose(fp);
  if (err) return FK_ERR_LOAD_FAILED;
  crypto_hash_sha512_final(&st, out64);
  return FK_OK;
#endif
}

fk_status_t fk_ed25519_keypair(uint8_t pk32[32], uint8_t sk64[64]) {
#ifndef KEYBOARD_WANDER_ENABLE_SODIUM
  (void)pk32; (void)sk64;
  return FK_ERR_NOT_READY;
#else
  if (!pk32 || !sk64) return FK_ERR_INVALID_ARG;
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;
  return (crypto_sign_ed25519_keypair(pk32, sk64) == 0) ? FK_OK : FK_ERR_LOAD_FAILED;
#endif
}

fk_status_t fk_ed25519_sign(const uint8_t* msg, size_t msg_len, const uint8_t sk64[64],
                            uint8_t sig64[64]) {
#ifndef KEYBOARD_WANDER_ENABLE_SODIUM
  (void)msg; (void)msg_len; (void)sk64; (void)sig64;
  return FK_ERR_NOT_READY;
#else
  if (!sk64 || !sig64 || (msg_len > 0u && !msg)) return FK_ERR_INVALID_ARG;
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;
  unsigned long long siglen = 0ULL;
  int rc = crypto_sign_ed25519_detached(sig64, &siglen, msg,
                                        static_cast<unsigned long long>(msg_len), sk64);
  return (rc == 0 && siglen == 64ULL) ? FK_OK : FK_ERR_LOAD_FAILED;
#endif
}

static constexpr uint8_t kMlDsaContext[] = {'F', 'o', 'n', 'g', 'K', 'e', 'y', '-', 'v', '1'};

fk_status_t fk_mldsa65_keypair(uint8_t pk[FK_MLDSA65_PK_BYTES], uint8_t sk[FK_MLDSA65_SK_BYTES]) {
#ifndef KEYBOARD_WANDER_ENABLE_MLDSA65
  (void)pk; (void)sk;
  return FK_ERR_NOT_READY;
#else
  if (!pk || !sk) return FK_ERR_INVALID_ARG;
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;
  return (pqcrystals_ml_dsa_65_ref_keypair(pk, sk) == 0) ? FK_OK : FK_ERR_LOAD_FAILED;
#endif
}

fk_status_t fk_mldsa65_sign(const uint8_t* msg, size_t msg_len,
                            const uint8_t sk[FK_MLDSA65_SK_BYTES],
                            uint8_t sig_out[FK_MLDSA65_SIG_BYTES], size_t* sig_len_out) {
#ifndef KEYBOARD_WANDER_ENABLE_MLDSA65
  (void)msg; (void)msg_len; (void)sk; (void)sig_out; (void)sig_len_out;
  return FK_ERR_NOT_READY;
#else
  if (!sk || !sig_out || !sig_len_out || (msg_len > 0u && !msg)) return FK_ERR_INVALID_ARG;
  if (!ensureSodiumReady()) return FK_ERR_NOT_READY;
  size_t out_len = 0;
  int rc = pqcrystals_ml_dsa_65_ref_signature(
      sig_out, &out_len, msg, msg_len, kMlDsaContext, sizeof(kMlDsaContext), sk);
  if (rc != 0 || out_len != FK_MLDSA65_SIG_BYTES) return FK_ERR_LOAD_FAILED;
  *sig_len_out = out_len;
  return FK_OK;
#endif
}

fk_status_t fk_mldsa65_verify(const uint8_t* msg, size_t msg_len, const uint8_t* sig,
                              size_t sig_len, const uint8_t* pk, size_t pk_len) {
#ifndef KEYBOARD_WANDER_ENABLE_MLDSA65
  (void)msg; (void)msg_len; (void)sig; (void)sig_len; (void)pk; (void)pk_len;
  return FK_ERR_NOT_READY;
#else
  if (!sig || !pk || (msg_len > 0u && !msg)) return FK_ERR_INVALID_ARG;
  if (sig_len != FK_MLDSA65_SIG_BYTES || pk_len != FK_MLDSA65_PK_BYTES) return FK_ERR_INVALID_ARG;
  int rc = pqcrystals_ml_dsa_65_ref_verify(
      sig, sig_len, msg, msg_len, kMlDsaContext, sizeof(kMlDsaContext), pk);
  return (rc == 0) ? FK_OK : FK_ERR_LOAD_FAILED;
#endif
}

void fk_secure_zero(void* ptr, size_t len) {
  if (!ptr || len == 0u) return;
#ifdef KEYBOARD_WANDER_ENABLE_SODIUM
  sodium_memzero(ptr, len);
#else
  volatile uint8_t* p = static_cast<volatile uint8_t*>(ptr);
  while (len--) {
    *p++ = 0u;
  }
#endif
}

fk_status_t fk_hybrid_verify(const uint8_t* msg, size_t msg_len, const uint8_t ed_sig64[64],
                             const uint8_t ed_pk32[32], const uint8_t* pq_sig, size_t pq_sig_len,
                             const uint8_t* pq_pk, size_t pq_pk_len) {
  if (fk_ed25519_verify(msg, msg_len, ed_sig64, ed_pk32) != FK_OK) {
    return FK_ERR_LOAD_FAILED;
  }
  if (fk_mldsa65_verify(msg, msg_len, pq_sig, pq_sig_len, pq_pk, pq_pk_len) != FK_OK) {
    return FK_ERR_LOAD_FAILED;
  }
  return FK_OK;
}

}  // extern "C"
