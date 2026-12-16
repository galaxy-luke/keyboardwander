#ifndef KEYBOARD_WANDER_PQC_FIPS202_H_
#define KEYBOARD_WANDER_PQC_FIPS202_H_

#include <stddef.h>
#include <stdint.h>

#define SHAKE128_RATE 168
#define SHAKE256_RATE 136

typedef struct {
  uint64_t s[25];
  size_t pos;
} shake128incctx;

typedef struct {
  uint64_t s[25];
  size_t pos;
} shake256incctx;

void shake128_inc_init(shake128incctx *state);
void shake128_inc_absorb(shake128incctx *state, const uint8_t *in, size_t inlen);
void shake128_inc_finalize(shake128incctx *state);
void shake128_inc_squeeze(uint8_t *out, size_t outlen, shake128incctx *state);
void shake128_squeezeblocks(uint8_t *out, size_t nblocks, shake128incctx *state);
void shake128_inc_ctx_release(shake128incctx *state);
void shake128_absorb_once(shake128incctx *state, const uint8_t *in, size_t inlen);
#define shake128_inc_ctx_reset(st) shake128_inc_init(st)

void shake256_inc_init(shake256incctx *state);
void shake256_inc_absorb(shake256incctx *state, const uint8_t *in, size_t inlen);
void shake256_inc_finalize(shake256incctx *state);
void shake256_inc_squeeze(uint8_t *out, size_t outlen, shake256incctx *state);
void shake256_squeezeblocks(uint8_t *out, size_t nblocks, shake256incctx *state);
void shake256_inc_ctx_release(shake256incctx *state);
void shake256_absorb_once(shake256incctx *state, const uint8_t *in, size_t inlen);
#define shake256_inc_ctx_reset(st) shake256_inc_init(st)

void shake256(uint8_t *out, size_t outlen, const uint8_t *in, size_t inlen);

#endif
