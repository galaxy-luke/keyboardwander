#ifndef FONGKEY_CORE_H_
#define FONGKEY_CORE_H_

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define FK_ABI_VERSION 1u
#define FK_MAX_CANDIDATES 32u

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
} fk_key_event_type_t;

enum fk_key_flags {
  FK_FLAG_NONE = 0u,
  FK_FLAG_ENGLISH_MODE = 1u << 0,     /* Explicit [EN] layout active */
  FK_FLAG_SHIFT = 1u << 1,            /* Shift/Caps active */
  FK_FLAG_HAS_COORDS = 1u << 2,       /* norm_x / norm_y valid (Stage 0B 2D spatial) */
  FK_FLAG_NO_MIXED_ENGLISH = 1u << 3, /* Pure Zhuyin: disable auto CN/EN fallback, output Bopomofo */
};

enum fk_candidate_source {
  FK_CAND_ZHUYIN_FULL = 0,
  FK_CAND_ZHUYIN_SHORTHAND = 1,
  FK_CAND_ENGLISH_EXACT = 2,
  FK_CAND_ENGLISH_FUZZY = 3,
  FK_CAND_RAW_FALLBACK = 4,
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
} fk_candidate_t;

typedef struct fk_response {
  const char* committed_text; /* UTF-8 text to commit to editor (empty if none) */
  uint32_t committed_len;
  const char* composing_text; /* UTF-8 preedit preview (empty if none) */
  uint32_t composing_len;
  uint32_t cursor_utf16;      /* Cursor position within composing_text in UTF-16 code units */
  uint32_t consumed;          /* 1 if engine handled the key, 0 if platform should pass through */
  uint32_t armor_active;      /* 1 if learning is frozen */
  uint32_t candidate_count;
  fk_candidate_t candidates[FK_MAX_CANDIDATES];
} fk_response_t;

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

/* Releases optional caches & lazy OpenCC tables under OS memory pressure (iOS Jetsam / Android onTrimMemory). */
void fk_engine_trim_memory(fk_engine_t* engine, int level);

/* Predicts next-word / associated-phrase candidates from text immediately preceding cursor.
   Pointers inside out_resp stay valid until the next call on engine. */
fk_status_t fk_engine_predict_next(
    fk_engine_t* engine,
    const char* preceding_utf8,
    size_t in_len,
    fk_response_t* out_resp);

/* Looks up the primary Taiwan Bopomofo reading for a single UTF-8 Hanzi character
   (lazily indexed from mmap'd McBopomofo data.txt, released on trim_memory).
   Returns bytes written (0 if not found) or negative fk_status_t on error. */
int32_t fk_engine_lookup_reading(
    fk_engine_t* engine,
    const char* utf8_char,
    size_t in_len,
    char* utf8_out,
    size_t out_capacity);

/* Retrieves zero-PII numeric performance and memory telemetry. */
fk_status_t fk_engine_get_metrics(const fk_engine_t* engine, fk_metrics_t* out_metrics);

#ifdef __cplusplus
}
#endif

#endif /* FONGKEY_CORE_H_ */
