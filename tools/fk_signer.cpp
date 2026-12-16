/*
 * Keyboard-Wander Offline Hybrid Post-Quantum Signer (fk_signer)
 *
 * Uses pinned commercial-permissive open-source primitives:
 *   - BLAKE3 512-bit XOF (Apache-2.0 / CC0-1.0)
 *   - SHA-512 (libsodium, ISC)
 *   - Ed25519 (libsodium, ISC)
 *   - NIST FIPS 204 ML-DSA-65 (liboqs, MIT)
 *
 * Commands:
 *   fk_signer keygen <out_dir>
 *   fk_signer hash <file_path>
 *   fk_signer sign <payload_file> <ed25519.sk> <mldsa65.sk> <out_sig_json>
 *   fk_signer verify <payload_file> <ed25519.pk> <mldsa65.pk> <ed25519.sig> <mldsa65.sig>
 */
#include "keyboard_wander_core.h"

#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <vector>

namespace {

std::string toHex(const uint8_t* data, size_t len) {
  static constexpr char kHex[] = "0123456789abcdef";
  std::string out(len * 2, '\0');
  for (size_t i = 0; i < len; ++i) {
    out[i * 2] = kHex[(data[i] >> 4) & 0x0Fu];
    out[i * 2 + 1] = kHex[data[i] & 0x0Fu];
  }
  return out;
}

std::string toBase64(const uint8_t* data, size_t len) {
  static constexpr char kB64[] =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  std::string out;
  out.reserve(((len + 2) / 3) * 4);
  for (size_t i = 0; i < len; i += 3) {
    uint32_t v = static_cast<uint32_t>(data[i]) << 16;
    if (i + 1 < len) v |= static_cast<uint32_t>(data[i + 1]) << 8;
    if (i + 2 < len) v |= static_cast<uint32_t>(data[i + 2]);
    out.push_back(kB64[(v >> 18) & 0x3Fu]);
    out.push_back(kB64[(v >> 12) & 0x3Fu]);
    out.push_back((i + 1 < len) ? kB64[(v >> 6) & 0x3Fu] : '=');
    out.push_back((i + 2 < len) ? kB64[v & 0x3Fu] : '=');
  }
  return out;
}

bool readFile(const char* path, std::vector<uint8_t>* out) {
  std::ifstream ifs(path, std::ios::binary);
  if (!ifs) return false;
  out->assign(std::istreambuf_iterator<char>(ifs), std::istreambuf_iterator<char>());
  return true;
}

bool writeFile(const std::string& path, const uint8_t* data, size_t len) {
  std::ofstream ofs(path, std::ios::binary);
  if (!ofs) return false;
  ofs.write(reinterpret_cast<const char*>(data), static_cast<std::streamsize>(len));
  return ofs.good();
}

}  // namespace

int main(int argc, char** argv) {
  if (argc < 3) {
    std::fprintf(stderr,
                 "Usage:\n"
                 "  fk_signer keygen <out_dir>\n"
                 "  fk_signer hash <file>\n"
                 "  fk_signer sign <payload_file> <ed25519.sk> <mldsa65.sk> <out_sig_json>\n"
                 "  fk_signer verify <payload_file> <ed25519.pk> <mldsa65.pk> <ed.sig> <pq.sig>\n");
    return 2;
  }

  std::string cmd = argv[1];
  if (cmd == "keygen") {
    std::string dir = argv[2];
    uint8_t ed_pk[FK_ED25519_PK_BYTES], ed_sk[FK_ED25519_SK_BYTES];
    std::vector<uint8_t> pq_pk(FK_MLDSA65_PK_BYTES), pq_sk(FK_MLDSA65_SK_BYTES);
    if (fk_ed25519_keypair(ed_pk, ed_sk) != FK_OK ||
        fk_mldsa65_keypair(pq_pk.data(), pq_sk.data()) != FK_OK) {
      std::fprintf(stderr, "Keygen failed\n");
      return 1;
    }
    if (!writeFile(dir + "/ed25519.pk", ed_pk, sizeof(ed_pk)) ||
        !writeFile(dir + "/ed25519.sk", ed_sk, sizeof(ed_sk)) ||
        !writeFile(dir + "/mldsa65.pk", pq_pk.data(), pq_pk.size()) ||
        !writeFile(dir + "/mldsa65.sk", pq_sk.data(), pq_sk.size())) {
      std::fprintf(stderr, "Failed writing key files to %s\n", dir.c_str());
      return 1;
    }
    std::printf("Generated offline hybrid keypairs in %s\n", dir.c_str());
    std::printf("Ed25519 PK (base64):  %s\n", toBase64(ed_pk, sizeof(ed_pk)).c_str());
    std::printf("ML-DSA-65 PK (base64, %zu bytes): %.48s...\n",
                pq_pk.size(), toBase64(pq_pk.data(), pq_pk.size()).c_str());
    return 0;
  }

  if (cmd == "hash") {
    uint8_t b3[64], s512[64];
    if (fk_blake3_512_file(argv[2], b3) != FK_OK || fk_sha512_file(argv[2], s512) != FK_OK) {
      std::fprintf(stderr, "Failed hashing %s\n", argv[2]);
      return 1;
    }
    std::printf("{\"file\":\"%s\",\"blake3_512\":\"%s\",\"sha512\":\"%s\"}\n",
                argv[2], toHex(b3, 64).c_str(), toHex(s512, 64).c_str());
    return 0;
  }

  if (cmd == "sign" && argc >= 6) {
    std::vector<uint8_t> msg, ed_sk, pq_sk;
    if (!readFile(argv[2], &msg) || !readFile(argv[3], &ed_sk) || !readFile(argv[4], &pq_sk)) {
      std::fprintf(stderr, "Failed reading inputs\n");
      return 1;
    }
    if (ed_sk.size() != FK_ED25519_SK_BYTES || pq_sk.size() != FK_MLDSA65_SK_BYTES) {
      std::fprintf(stderr, "Invalid secret key sizes\n");
      return 1;
    }
    uint8_t ed_sig[FK_ED25519_SIG_BYTES];
    std::vector<uint8_t> pq_sig(FK_MLDSA65_SIG_BYTES);
    size_t pq_sig_len = 0;
    if (fk_ed25519_sign(msg.data(), msg.size(), ed_sk.data(), ed_sig) != FK_OK ||
        fk_mldsa65_sign(msg.data(), msg.size(), pq_sk.data(), pq_sig.data(), &pq_sig_len) != FK_OK) {
      std::fprintf(stderr, "Hybrid signing failed\n");
      return 1;
    }
    std::string out_json =
        "{\n  \"payload_b64\": \"" + toBase64(msg.data(), msg.size()) +
        "\",\n  \"signature_ed25519\": \"" + toBase64(ed_sig, sizeof(ed_sig)) +
        "\",\n  \"signature_mldsa65\": \"" + toBase64(pq_sig.data(), pq_sig_len) + "\"\n}\n";
    fk_secure_zero(ed_sk.data(), ed_sk.size());
    fk_secure_zero(pq_sk.data(), pq_sk.size());
    if (!writeFile(argv[5], reinterpret_cast<const uint8_t*>(out_json.data()), out_json.size())) {
      std::fprintf(stderr, "Failed writing %s\n", argv[5]);
      return 1;
    }
    std::printf("Hybrid signatures written to %s\n", argv[5]);
    return 0;
  }

  if (cmd == "verify" && argc >= 7) {
    std::vector<uint8_t> msg, ed_pk, pq_pk, ed_sig, pq_sig;
    if (!readFile(argv[2], &msg) || !readFile(argv[3], &ed_pk) || !readFile(argv[4], &pq_pk) ||
        !readFile(argv[5], &ed_sig) || !readFile(argv[6], &pq_sig)) {
      std::fprintf(stderr, "Failed reading verify inputs\n");
      return 1;
    }
    if (ed_pk.size() != FK_ED25519_PK_BYTES || ed_sig.size() != FK_ED25519_SIG_BYTES) {
      std::fprintf(stderr, "Invalid Ed25519 key/sig size\n");
      return 1;
    }
    fk_status_t st = fk_hybrid_verify(msg.data(), msg.size(), ed_sig.data(), ed_pk.data(),
                                      pq_sig.data(), pq_sig.size(), pq_pk.data(), pq_pk.size());
    std::printf("Hybrid Verification (Ed25519 + NIST ML-DSA-65): %s\n",
                (st == FK_OK) ? "PASS" : "FAIL");
    return (st == FK_OK) ? 0 : 1;
  }

  std::fprintf(stderr, "Invalid command or arguments\n");
  return 2;
}
