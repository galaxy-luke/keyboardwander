#ifndef KEYBOARD_WANDER_CORE_H_
#define KEYBOARD_WANDER_CORE_H_

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FK_ABI_VERSION 7u
#define FK_MAX_CANDIDATES 32u
#define FK_MAX_MOUNTED_PACKS 8u

typedef struct fk_engine fk_engine_t;

typedef enum fk_status {
  FK_OK = 0,
  FK_ERR_INVALID_ARG = -1,
  FK_ERR_ABI_MISMATCH = -2,
  FK_ERR_LOAD_FAILED = -3,
  FK_ERR_OOM = -4,
  FK_ERR_NOT_READY = -5,
} fk_status_t;

typedef enum fk_opencc_mode {
  FK_OPENCC_OFF = 0,       /* Traditional Taiwan (native McBopomofo output, 0 KB OpenCC RAM) */
  FK_OPENCC_TW_TO_S = 1,   /* Traditional -> Simplified (char-only, faithful phrasing) */
  FK_OPENCC_TW_TO_SP = 2,  /* Traditional -> Mainland Simplified + idioms */
  FK_OPENCC_S_TO_TW = 3,   /* Simplified -> Traditional (char-only) */
  FK_OPENCC_S_TO_TWP = 4,  /* Simplified -> Taiwan Traditional + idioms */
} fk_opencc_mode_t;

typedef enum fk_key_event_type {
  FK_KEY_CHAR = 0,             /* Standard Daqian/ASCII key press */
  FK_KEY_SPACE = 1,            /* Spacebar tap (1st tone / commit / EN space) */
  FK_KEY_BACKSPACE = 2,        /* Delete last key / syllable / char */
  FK_KEY_ENTER = 3,            /* Commit composing buffer or pass-through enter */
  FK_KEY_SELECT_CANDIDATE = 4, /* Commit candidate at index keycode */
  FK_KEY_CLEAR = 5,            /* Reset current composing state */
  FK_KEY_COMMIT_RAW = 6,       /* Commit raw ASCII/English buffer as-is */
  FK_KEY_MOVE_CURSOR = 7,      /* 0 = left 1 syl, 1 = right 1 syl, >= 0x100 = jump to syl (keycode - 0x100) */
  FK_KEY_COMMIT_SENTENCE = 8,  /* Commit active sentence with all overridden segments */
} fk_key_event_type_t;

enum fk_key_flags {
  FK_FLAG_NONE = 0u,
  FK_FLAG_ENGLISH_MODE = 1u << 0,     /* Explicit [EN] layout active */
  FK_FLAG_SHIFT = 1u << 1,            /* Shift/Caps active */
  FK_FLAG_HAS_COORDS = 1u << 2,       /* norm_x / norm_y valid (Stage 0B 2D spatial) */
  FK_FLAG_NO_MIXED_ENGLISH = 1u << 3, /* Pure Zhuyin/Pinyin: disable auto CN/EN fallback */
  FK_FLAG_PINYIN_MODE = 1u << 4,      /* Full Pinyin / Double-Pinyin active */
  FK_FLAG_NO_AUTO_CORRECT = 1u << 5,  /* Keep literal raw English at candidate #1 (no Space auto-replace) */
  FK_FLAG_NO_TONELESS_SHORTHAND = 1u << 6, /* Zhuyin: disable toneless & initial-only shorthand predictions */
  FK_FLAG_NO_ORDER_TOLERANCE = 1u << 7,    /* Disable Daqian 41-key Track R out-of-order tolerance */
  FK_FLAG_NO_SEGMENT_EDIT = 1u << 8,       /* Disable ReadingGrid interactive segment editing */
  FK_FLAG_NO_FIRST_SYMBOL_ASSOC = 1u << 9, /* Disable 1st-symbol context-aware association */
  FK_FLAG_REPAIR_LEVEL_SHIFT = 10u,        /* Bit offset for 2-bit Daqian neighbor repair level */
  FK_FLAG_REPAIR_LEVEL_MASK = 3u << 10,    /* 0=Off, 1=Conservative, 2=Balanced, 3=Aggressive */
};

enum fk_zhuyin_repair_level {
  FK_ZHUYIN_REPAIR_OFF = 0u,
  FK_ZHUYIN_REPAIR_CONSERVATIVE = 1u,
  FK_ZHUYIN_REPAIR_BALANCED = 2u,
  FK_ZHUYIN_REPAIR_AGGRESSIVE = 3u,
};

enum fk_pinyin_scheme {
  FK_PINYIN_FULL = 0u,    /* 26-key Full Pinyin */
  FK_PINYIN_XIAOHE = 1u,  /* 小鶴雙拼 */
  FK_PINYIN_ZIRANMA = 2u, /* 自然碼雙拼 */
  FK_PINYIN_MSPY = 3u,    /* 微軟雙拼 */
  FK_PINYIN_GUOBIAO = 4u, /* 國標 / 智能ABC 雙拼 */
};

enum fk_zhuyin_layout {
  FK_ZHUYIN_STANDARD = 0u, /* 大千標準 41 鍵 */
  FK_ZHUYIN_ETEN26 = 1u,   /* 倚天 26 鍵 */
  FK_ZHUYIN_HSU = 2u,      /* 許氏 26 鍵 */
};

enum fk_fuzzy_flags {
  FK_FUZZY_NONE = 0u,
  FK_FUZZY_Z_ZH = 1u << 0,
  FK_FUZZY_C_CH = 1u << 1,
  FK_FUZZY_S_SH = 1u << 2,
  FK_FUZZY_N_L = 1u << 3,
  FK_FUZZY_F_H = 1u << 4,
  FK_FUZZY_R_L = 1u << 5,
  FK_FUZZY_AN_ANG = 1u << 6,
  FK_FUZZY_EN_ENG = 1u << 7,
  FK_FUZZY_IN_ING = 1u << 8,
  FK_FUZZY_IAN_IANG = 1u << 9,
  FK_FUZZY_UAN_UANG = 1u << 10,
};

enum fk_candidate_source {
  FK_CAND_ZHUYIN_FULL = 0,
  FK_CAND_ZHUYIN_SHORTHAND = 1,
  FK_CAND_ENGLISH_EXACT = 2,
  FK_CAND_ENGLISH_FUZZY = 3,
  FK_CAND_RAW_FALLBACK = 4,
  FK_CAND_PINYIN = 5,
  FK_CAND_CONTEXT_ASSOC = 6,
};

/* Describes either a file path OR a pre-opened (fd, offset, length) slice (for APK asset mmap). */
typedef struct fk_asset_ref {
  const char* path;  /* Nullable if fd >= 0 */
  int fd;            /* -1 if using path */
  uint64_t offset;   /* Must be page-aligned (16KB on Android 15) when fd >= 0 */
  uint64_t length;   /* Byte length when fd >= 0 */
} fk_asset_ref_t;

typedef struct fk_config {
  uint32_t struct_size; /* Must equal sizeof(fk_config_t) */
  uint32_t abi_version; /* Must equal FK_ABI_VERSION */
  fk_asset_ref_t mcb_data;
  fk_asset_ref_t shorthand_dict;
  fk_asset_ref_t symspell_en_dict;
  fk_asset_ref_t assoc_phrases; /* Optional zero-copy mmap associated-phrases-v2.txt */
  const char* opencc_data_dir;  /* Nullable; lazy-loaded only when OpenCC mode != OFF */
  uint32_t armor_mode_init;     /* 1 = start with learning frozen (e.g. Direct Boot BFU) */
} fk_config_t;

typedef struct fk_key_event {
  uint32_t struct_size;    /* Must equal sizeof(fk_key_event_t) */
  uint32_t event_type;     /* fk_key_event_type_t */
  uint32_t keycode;        /* ASCII Daqian key ('1'..'/', 'a'..'z') or candidate index */
  uint32_t bpmf_symbol_id; /* Optional explicit Bopomofo ID 1..41, or 0 */
  float norm_x;            /* Normalized [0, 1] touch X (Stage 0B) */
  float norm_y;            /* Normalized [0, 1] touch Y (Stage 0B) */
  uint64_t ts_ms;          /* Monotonic event timestamp (ms) */
  uint32_t flags;          /* Bitmask of fk_key_flags */
} fk_key_event_t;

typedef struct fk_candidate {
  const char* text;     /* UTF-8, engine-arena owned until next call */
  uint32_t text_len;
  uint32_t source;      /* fk_candidate_source */
  float score;
  uint16_t span_start;      /* 0-based start syllable index in ReadingGrid */
  uint16_t span_end;        /* exclusive end syllable index in ReadingGrid */
  uint8_t is_full_sentence; /* 1 = commit full text; 0 = override segment [span_start, span_end) */
  uint8_t _pad[3];
} fk_candidate_t;

typedef struct fk_response {
  const char* committed_text; /* UTF-8 text to commit to editor (empty if none) */
  uint32_t committed_len;
  const char* composing_text; /* UTF-8 preedit preview (empty if none) */
  uint32_t composing_len;
  const char* reading_text;   /* UTF-8 raw Bopomofo reading (e.g. "ㄕㄥㄉㄢ") for floating indicator */
  uint32_t reading_len;
  uint32_t cursor_utf16;      /* Cursor position within composing_text in UTF-16 code units */
  uint32_t consumed;          /* 1 if engine handled the key, 0 if platform should pass through */
  uint32_t armor_active;      /* 1 if learning is frozen */
  uint32_t candidate_count;
  fk_candidate_t candidates[FK_MAX_CANDIDATES];
  uint16_t syllable_count;             /* Active ReadingGrid syllable count */
  uint16_t active_syllable_cursor;     /* Active syllable cursor (0..syllable_count) */
  uint16_t active_segment_utf16_start; /* Active segment UTF-16 start in composing_text */
  uint16_t active_segment_utf16_end;   /* Active segment UTF-16 end in composing_text */
  const char* segmented_reading_text;  /* '|'-separated readings, e.g. "ㄐㄧㄣ|ㄊㄧㄢ|ㄊㄧㄢ|ㄑㄧˋ" */
  uint32_t segmented_reading_len;
  uint8_t segment_edit_active;         /* 1 if user is actively editing a segment */
  uint8_t invalid_syllable_alert;      /* 1 if completed Zhuyin syllable had no valid char (one-shot) */
  uint8_t neighbor_repaired;           /* 1 if neighbor mis-tap repair rescued/improved a syllable */
  uint8_t _resp_pad[1];
} fk_response_t;

typedef enum fk_style_profile {
  FK_STYLE_BALANCED = 0, /* Neutral default weights */
  FK_STYLE_CHAT = 1,     /* Colloquial messaging bias */
  FK_STYLE_FORMAL = 2,   /* Formal writing / docs / email bias */
} fk_style_profile_t;

typedef struct fk_nbest_entry {
  const char* text; /* UTF-8, engine-owned buffer valid until next call */
  uint32_t text_len;
  float score;
} fk_nbest_entry_t;

/* Pure numeric, zero-PII diagnostic metrics (safe for local ring buffer & debug report). */
typedef struct fk_metrics {
  uint32_t struct_size;
  uint32_t abi_version;
  uint64_t cold_start_us;
  uint64_t total_keystrokes;
  uint64_t decode_p50_us;
  uint64_t decode_p95_us;
  uint64_t decode_p99_us;
  uint64_t mapped_dict_bytes;
  uint64_t arena_capacity_bytes;
  uint64_t arena_peak_bytes;
  uint32_t opencc_loaded;
  uint32_t armor_active;
  uint32_t user_db_mode; /* 0 = MEMORY, 1 = READONLY, 2 = READWRITE_ENCRYPTED */
  uint32_t error_count;
  uint32_t active_packs_count;
  uint32_t dictpatch_loaded;
  uint32_t style_profile;
  uint32_t ngram_loaded;
  uint32_t ngram_hit_rate_permille;
} fk_metrics_t;

/* Returns FK_ABI_VERSION. */
uint32_t fk_abi_version(void);

/* Single-threaded per handle; caller serializes access. */
fk_status_t fk_engine_create(const fk_config_t* config, fk_engine_t** out_engine);
void fk_engine_destroy(fk_engine_t* engine);

/* Processes one input event. Pointers inside out_resp stay valid until the next call on engine. */
fk_status_t fk_engine_process_key(
    fk_engine_t* engine,
    const fk_key_event_t* event,
    fk_response_t* out_resp);

/* Resets active composing buffer (e.g. on cursor tap / field switch). */
void fk_engine_reset(fk_engine_t* engine);

/* Password / OTP / incognito armor mode: freezes all in-memory & persistent learning (<1ms). */
void fk_engine_set_armor_mode(fk_engine_t* engine, int enabled);

/* Switches OpenCC conversion profile (lazy-loads dictionary only when mode != OFF). */
fk_status_t fk_engine_set_opencc_mode(fk_engine_t* engine, fk_opencc_mode_t mode);

/* Converts arbitrary UTF-8 text (e.g. offline voice transcript) using OpenCC.
   Returns bytes written (excluding NUL) or negative fk_status_t on error. */
int32_t fk_engine_convert_text(
    fk_engine_t* engine,
    fk_opencc_mode_t mode,
    const char* utf8_in,
    size_t in_len,
    char* utf8_out,
    size_t out_capacity);

/* Hot-mount/detach user DB hook (Stage 1 Android CE SQLCipher & Stage 2 iOS hasFullAccess). */
fk_status_t fk_engine_attach_user_db(
    fk_engine_t* engine,
    const char* base_path,
    const char* delta_path,
    int read_only);
void fk_engine_detach_user_db(fk_engine_t* engine);

/* Updates reported user DB persistence mode (0=MEMORY, 1=READONLY, 2=READWRITE_ENCRYPTED). */
void fk_engine_set_user_db_mode(fk_engine_t* engine, uint32_t mode);

/* Hydrates one persisted encrypted user frequency entry into the in-memory boost index. */
fk_status_t fk_engine_import_user_boost(
    fk_engine_t* engine,
    const char* ns,
    const char* key,
    const char* phrase,
    uint32_t count);

/* Removes one learned user boost entry from memory (e.g. user clicked "forget"). */
fk_status_t fk_engine_remove_user_boost(
    fk_engine_t* engine,
    const char* ns,
    const char* key,
    const char* phrase);

/* Clears all in-memory user frequency boosts (e.g. user cleared learned dictionary). */
void fk_engine_clear_user_boosts(fk_engine_t* engine);

/* Loads encrypted-origin personal user phrases strictly in RAM (format: "phrase reading\n",
   reading separated by '-'). Engine owns a private copy wiped on clear/destroy/trimMemory(2)
   and hidden whenever armor mode is active. Max 2 MiB; rejects embedded NUL bytes. */
fk_status_t fk_engine_set_user_phrases(
    fk_engine_t* engine,
    const char* utf8_lines,
    size_t len);

/* Unbinds and securely zeroes the in-memory personal user phrase buffer. */
void fk_engine_clear_user_phrases(fk_engine_t* engine);

/* Pops the last non-frozen learned (ns\x1fkey\x1fphrase) tuple for async encrypted SQLCipher persistence.
   Returns bytes written (0 if none pending) or negative fk_status_t on error. */
int32_t fk_engine_pop_learned_event(
    fk_engine_t* engine,
    char* utf8_out,
    size_t out_capacity);

/* Releases optional caches & lazy OpenCC tables under OS memory pressure (iOS Jetsam / Android onTrimMemory). */
void fk_engine_trim_memory(fk_engine_t* engine, int level);

/* Predicts next-word / associated-phrase candidates from text immediately preceding cursor.
   Pointers inside out_resp stay valid until the next call on engine. */
fk_status_t fk_engine_predict_next(
    fk_engine_t* engine,
    const char* preceding_utf8,
    size_t in_len,
    fk_response_t* out_resp);

/* Sets 1-2 CJK preceding context chars captured before the 1st composing key.
   Pass nullptr/0 in password or Offline Armor fields to guarantee zero context read/write. */
void fk_engine_set_preceding_context(
    fk_engine_t* engine,
    const char* preceding_utf8,
    size_t in_len);

/* Looks up the primary Taiwan Bopomofo reading for a single UTF-8 Hanzi character
   (lazily indexed from mmap'd McBopomofo data.txt, released on trim_memory).
   Returns bytes written (0 if not found) or negative fk_status_t on error. */
int32_t fk_engine_lookup_reading(
    fk_engine_t* engine,
    const char* utf8_char,
    size_t in_len,
    char* utf8_out,
    size_t out_capacity);

/* Loads optional fk_pinyin.fkdict via zero-copy mmap for Full Pinyin & Double-Pinyin decoding. */
fk_status_t fk_engine_load_pinyin_dict(
    fk_engine_t* engine,
    const fk_asset_ref_t* pinyin_dict);

/* Configures active Pinyin / Double-Pinyin scheme and Fuzzy Pinyin bitmask. */
void fk_engine_set_pinyin_config(
    fk_engine_t* engine,
    uint32_t scheme,
    uint32_t fuzzy_mask);

/* Configures active Zhuyin physical layout (0 = Standard Daqian 41, 1 = ETen 26, 2 = Hsu 26). */
void fk_engine_set_zhuyin_layout(
    fk_engine_t* engine,
    uint32_t layout);

/* Decodes an English QWERTY glide gesture over the 3-row letter grid (normalized [0,1] coords).
   sensitivity: 0 = precise, 1 = standard, 2 = sensitive. */
fk_status_t fk_engine_decode_glide(
    fk_engine_t* engine,
    const float* xs,
    const float* ys,
    size_t point_count,
    uint32_t sensitivity,
    uint32_t flags,
    fk_response_t* out_resp);

/* Decodes a Zhuyin single-syllable glide gesture over the active Zhuyin grid (4x10 Daqian or 3-row
   ETen26/Hsu26) and appends the decoded syllable into the live McBopomofo sentence buffer. */
fk_status_t fk_engine_decode_zhuyin_glide(
    fk_engine_t* engine,
    const float* xs,
    const float* ys,
    size_t point_count,
    uint32_t sensitivity,
    uint32_t flags,
    fk_response_t* out_resp);

/* Looks up primary Hanyu Pinyin reading for a single UTF-8 Hanzi character. */
int32_t fk_engine_lookup_pinyin(
    fk_engine_t* engine,
    const char* utf8_char,
    size_t in_len,
    char* utf8_out,
    size_t out_capacity);

/* Retrieves zero-PII numeric performance and memory telemetry. */
fk_status_t fk_engine_get_metrics(const fk_engine_t* engine, fk_metrics_t* out_metrics);

/* Phase 2A (ABI v3): Declarative zero-copy TopicPack (kind=4) & DictPatch (kind=5) mounting,
   writing-style profile bias, and N-best extraction for optional :offline_ai reranking. */
fk_status_t fk_engine_mount_pack(
    fk_engine_t* engine,
    const char* pack_id,
    const fk_asset_ref_t* pack_ref,
    int32_t priority,
    int32_t weight_x100);
fk_status_t fk_engine_unmount_pack(fk_engine_t* engine, const char* pack_id);
fk_status_t fk_engine_apply_dictpatch(fk_engine_t* engine, const fk_asset_ref_t* patch_ref);
void fk_engine_clear_dictpatch(fk_engine_t* engine);
void fk_engine_set_style_profile(fk_engine_t* engine, fk_style_profile_t style);
fk_status_t fk_engine_load_ngram_table(fk_engine_t* engine, const fk_asset_ref_t* ngram_ref);
void fk_engine_clear_ngram_table(fk_engine_t* engine);
fk_status_t fk_engine_get_nbest(
    const fk_engine_t* engine,
    uint32_t max_n,
    fk_nbest_entry_t* out_entries,
    uint32_t* out_count);

/* =========================================================================
   libsodium (ISC) Native Backup & Signature Primitives (Zero Network Symbols)
   ========================================================================= */

#define FK_BACKUP_OVERHEAD_BYTES 72u /* 56-byte FKBAK01 header (AAD) + 16-byte Poly1305 MAC */

/* Encrypts a .keyboardwanderbak payload with Argon2id (crypto_pwhash) + XChaCha20-Poly1305.
   out_cap must be >= plain_len + FK_BACKUP_OVERHEAD_BYTES. */
fk_status_t fk_backup_encrypt(
    const uint8_t* plaintext,
    size_t plain_len,
    const char* password,
    size_t pass_len,
    uint8_t* out_buf,
    size_t out_cap,
    size_t* out_len);

/* Decrypts & authenticates a .keyboardwanderbak blob. Returns FK_ERR_LOAD_FAILED on wrong password or tamper. */
fk_status_t fk_backup_decrypt(
    const uint8_t* blob,
    size_t blob_len,
    const char* password,
    size_t pass_len,
    uint8_t* out_buf,
    size_t out_cap,
    size_t* out_len);

/* Verifies a detached 64-byte Ed25519 signature over msg using a 32-byte public key.
   Returns FK_OK if valid, FK_ERR_LOAD_FAILED if invalid. */
fk_status_t fk_ed25519_verify(
    const uint8_t* msg,
    size_t msg_len,
    const uint8_t sig64[64],
    const uint8_t pk32[32]);

/* =========================================================================
   Stage 1C: 512-bit BLAKE3 + SHA-512 & NIST FIPS 204 ML-DSA-65 Hybrid PQC
   ========================================================================= */

#define FK_ED25519_PK_BYTES 32u
#define FK_ED25519_SK_BYTES 64u
#define FK_ED25519_SIG_BYTES 64u
#define FK_MLDSA65_PK_BYTES 1952u
#define FK_MLDSA65_SK_BYTES 4032u
#define FK_MLDSA65_SIG_BYTES 3309u

/* Computes 512-bit (64-byte) BLAKE3 XOF digest of buffer or streaming file. */
fk_status_t fk_blake3_512(const uint8_t* data, size_t len, uint8_t out64[64]);
fk_status_t fk_blake3_512_file(const char* path, uint8_t out64[64]);

/* Computes 512-bit (64-byte) SHA-512 digest of buffer or streaming file. */
fk_status_t fk_sha512(const uint8_t* data, size_t len, uint8_t out64[64]);
fk_status_t fk_sha512_file(const char* path, uint8_t out64[64]);

/* Ed25519 keygen & sign (for offline maintainer fk_signer tool & self-tests). */
fk_status_t fk_ed25519_keypair(uint8_t pk32[32], uint8_t sk64[64]);
fk_status_t fk_ed25519_sign(
    const uint8_t* msg,
    size_t msg_len,
    const uint8_t sk64[64],
    uint8_t sig64[64]);

/* NIST FIPS 204 ML-DSA-65 (liboqs MIT) keygen, sign, and verify. */
fk_status_t fk_mldsa65_keypair(uint8_t pk[FK_MLDSA65_PK_BYTES], uint8_t sk[FK_MLDSA65_SK_BYTES]);
fk_status_t fk_mldsa65_sign(
    const uint8_t* msg,
    size_t msg_len,
    const uint8_t sk[FK_MLDSA65_SK_BYTES],
    uint8_t sig_out[FK_MLDSA65_SIG_BYTES],
    size_t* sig_len_out);
fk_status_t fk_mldsa65_verify(
    const uint8_t* msg,
    size_t msg_len,
    const uint8_t* sig,
    size_t sig_len,
    const uint8_t* pk,
    size_t pk_len);

/* Compiler-barrier-safe zeroization backed by sodium_memzero (prevents -O2 DSE on keys/passwords). */
void fk_secure_zero(void* ptr, size_t len);

/* Hybrid Post-Quantum Dual Verification: returns FK_OK ONLY when BOTH Ed25519 AND ML-DSA-65 pass. */
fk_status_t fk_hybrid_verify(
    const uint8_t* msg,
    size_t msg_len,
    const uint8_t ed_sig64[64],
    const uint8_t ed_pk32[32],
    const uint8_t* pq_sig,
    size_t pq_sig_len,
    const uint8_t* pq_pk,
    size_t pq_pk_len);

#ifdef __cplusplus
}
#endif

#endif /* KEYBOARD_WANDER_CORE_H_ */
