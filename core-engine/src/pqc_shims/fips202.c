/* Standard FIPS 202 Keccak-f[1600] SHAKE128 / SHAKE256 portable C implementation (MIT/CC0).
 * Zero heap allocations, zero external dependencies, endian-safe across ARM64 & x86_64. */
#include "fips202.h"

#include <string.h>

#define ROL(a, offset) (((a) << (offset)) ^ ((a) >> (64 - (offset))))

static uint64_t load64(const uint8_t x[8]) {
  uint64_t r = 0;
  for (unsigned int i = 0; i < 8; ++i) {
    r |= (uint64_t)x[i] << (8 * i);
  }
  return r;
}

static void store64(uint8_t x[8], uint64_t u) {
  for (unsigned int i = 0; i < 8; ++i) {
    x[i] = (uint8_t)(u >> (8 * i));
  }
}

static const uint64_t KeccakF_RoundConstants[24] = {
    0x0000000000000001ULL, 0x0000000000008082ULL, 0x800000000000808aULL,
    0x8000000080008000ULL, 0x000000000000808bULL, 0x0000000080000001ULL,
    0x8000000080008081ULL, 0x8000000000008009ULL, 0x000000000000008aULL,
    0x0000000000000088ULL, 0x0000000080008009ULL, 0x000000008000000aULL,
    0x000000008000808bULL, 0x800000000000008bULL, 0x8000000000008089ULL,
    0x8000000000008003ULL, 0x8000000000008002ULL, 0x8000000000000080ULL,
    0x000000000000800aULL, 0x800000008000000aULL, 0x8000000080008081ULL,
    0x8000000000008080ULL, 0x0000000080000001ULL, 0x8000000080008008ULL,
};

static void KeccakF1600_StatePermute(uint64_t state[25]) {
  uint64_t Aba = state[0], Abe = state[1], Abi = state[2], Abo = state[3], Abu = state[4];
  uint64_t Aga = state[5], Age = state[6], Agi = state[7], Ago = state[8], Agu = state[9];
  uint64_t Aka = state[10], Ake = state[11], Aki = state[12], Ako = state[13], Aku = state[14];
  uint64_t Ama = state[15], Ame = state[16], Ami = state[17], Amo = state[18], Amu = state[19];
  uint64_t Asa = state[20], Ase = state[21], Asi = state[22], Aso = state[23], Asu = state[24];

  for (int round = 0; round < 24; round += 2) {
    uint64_t BCa = Aba ^ Aga ^ Aka ^ Ama ^ Asa;
    uint64_t BCe = Abe ^ Age ^ Ake ^ Ame ^ Ase;
    uint64_t BCi = Abi ^ Agi ^ Aki ^ Ami ^ Asi;
    uint64_t BCo = Abo ^ Ago ^ Ako ^ Amo ^ Aso;
    uint64_t BCu = Abu ^ Agu ^ Aku ^ Amu ^ Asu;

    uint64_t Da = BCu ^ ROL(BCe, 1);
    uint64_t De = BCa ^ ROL(BCi, 1);
    uint64_t Di = BCe ^ ROL(BCo, 1);
    uint64_t Do = BCi ^ ROL(BCu, 1);
    uint64_t Du = BCo ^ ROL(BCa, 1);

    Aba ^= Da; BCa = Aba;
    Age ^= De; BCe = ROL(Age, 44);
    Aki ^= Di; BCi = ROL(Aki, 43);
    Amo ^= Do; BCo = ROL(Amo, 21);
    Asu ^= Du; BCu = ROL(Asu, 14);
    uint64_t Eba = BCa ^ ((~BCe) & BCi) ^ KeccakF_RoundConstants[round];
    uint64_t Ebe = BCe ^ ((~BCi) & BCo);
    uint64_t Ebi = BCi ^ ((~BCo) & BCu);
    uint64_t Ebo = BCo ^ ((~BCu) & BCa);
    uint64_t Ebu = BCu ^ ((~BCa) & BCe);

    Abo ^= Do; BCa = ROL(Abo, 28);
    Agu ^= Du; BCe = ROL(Agu, 20);
    Aka ^= Da; BCi = ROL(Aka, 3);
    Ame ^= De; BCo = ROL(Ame, 45);
    Asi ^= Di; BCu = ROL(Asi, 61);
    uint64_t Ega = BCa ^ ((~BCe) & BCi);
    uint64_t Ege = BCe ^ ((~BCi) & BCo);
    uint64_t Egi = BCi ^ ((~BCo) & BCu);
    uint64_t Ego = BCo ^ ((~BCu) & BCa);
    uint64_t Egu = BCu ^ ((~BCa) & BCe);

    Abe ^= De; BCa = ROL(Abe, 1);
    Agi ^= Di; BCe = ROL(Agi, 6);
    Ako ^= Do; BCi = ROL(Ako, 25);
    Amu ^= Du; BCo = ROL(Amu, 8);
    Asa ^= Da; BCu = ROL(Asa, 18);
    uint64_t Eka = BCa ^ ((~BCe) & BCi);
    uint64_t Eke = BCe ^ ((~BCi) & BCo);
    uint64_t Eki = BCi ^ ((~BCo) & BCu);
    uint64_t Eko = BCo ^ ((~BCu) & BCa);
    uint64_t Eku = BCu ^ ((~BCa) & BCe);

    Abu ^= Du; BCa = ROL(Abu, 27);
    Aga ^= Da; BCe = ROL(Aga, 36);
    Ake ^= De; BCi = ROL(Ake, 10);
    Ami ^= Di; BCo = ROL(Ami, 15);
    Aso ^= Do; BCu = ROL(Aso, 56);
    uint64_t Ema = BCa ^ ((~BCe) & BCi);
    uint64_t Eme = BCe ^ ((~BCi) & BCo);
    uint64_t Emi = BCi ^ ((~BCo) & BCu);
    uint64_t Emo = BCo ^ ((~BCu) & BCa);
    uint64_t Emu = BCu ^ ((~BCa) & BCe);

    Abi ^= Di; BCa = ROL(Abi, 62);
    Ago ^= Do; BCe = ROL(Ago, 55);
    Aku ^= Du; BCi = ROL(Aku, 39);
    Ama ^= Da; BCo = ROL(Ama, 41);
    Ase ^= De; BCu = ROL(Ase, 2);
    uint64_t Esa = BCa ^ ((~BCe) & BCi);
    uint64_t Ese = BCe ^ ((~BCi) & BCo);
    uint64_t Esi = BCi ^ ((~BCo) & BCu);
    uint64_t Eso = BCo ^ ((~BCu) & BCa);
    uint64_t Esu = BCu ^ ((~BCa) & BCe);

    BCa = Eba ^ Ega ^ Eka ^ Ema ^ Esa;
    BCe = Ebe ^ Ege ^ Eke ^ Eme ^ Ese;
    BCi = Ebi ^ Egi ^ Eki ^ Emi ^ Esi;
    BCo = Ebo ^ Ego ^ Eko ^ Emo ^ Eso;
    BCu = Ebu ^ Egu ^ Eku ^ Emu ^ Esu;

    Da = BCu ^ ROL(BCe, 1);
    De = BCa ^ ROL(BCi, 1);
    Di = BCe ^ ROL(BCo, 1);
    Do = BCi ^ ROL(BCu, 1);
    Du = BCo ^ ROL(BCa, 1);

    Eba ^= Da; BCa = Eba;
    Ege ^= De; BCe = ROL(Ege, 44);
    Eki ^= Di; BCi = ROL(Eki, 43);
    Emo ^= Do; BCo = ROL(Emo, 21);
    Esu ^= Du; BCu = ROL(Esu, 14);
    Aba = BCa ^ ((~BCe) & BCi) ^ KeccakF_RoundConstants[round + 1];
    Abe = BCe ^ ((~BCi) & BCo);
    Abi = BCi ^ ((~BCo) & BCu);
    Abo = BCo ^ ((~BCu) & BCa);
    Abu = BCu ^ ((~BCa) & BCe);

    Ebo ^= Do; BCa = ROL(Ebo, 28);
    Egu ^= Du; BCe = ROL(Egu, 20);
    Eka ^= Da; BCi = ROL(Eka, 3);
    Eme ^= De; BCo = ROL(Eme, 45);
    Esi ^= Di; BCu = ROL(Esi, 61);
    Aga = BCa ^ ((~BCe) & BCi);
    Age = BCe ^ ((~BCi) & BCo);
    Agi = BCi ^ ((~BCo) & BCu);
    Ago = BCo ^ ((~BCu) & BCa);
    Agu = BCu ^ ((~BCa) & BCe);

    Ebe ^= De; BCa = ROL(Ebe, 1);
    Egi ^= Di; BCe = ROL(Egi, 6);
    Eko ^= Do; BCi = ROL(Eko, 25);
    Emu ^= Du; BCo = ROL(Emu, 8);
    Esa ^= Da; BCu = ROL(Esa, 18);
    Aka = BCa ^ ((~BCe) & BCi);
    Ake = BCe ^ ((~BCi) & BCo);
    Aki = BCi ^ ((~BCo) & BCu);
    Ako = BCo ^ ((~BCu) & BCa);
    Aku = BCu ^ ((~BCa) & BCe);

    Ebu ^= Du; BCa = ROL(Ebu, 27);
    Ega ^= Da; BCe = ROL(Ega, 36);
    Eke ^= De; BCi = ROL(Eke, 10);
    Emi ^= Di; BCo = ROL(Emi, 15);
    Eso ^= Do; BCu = ROL(Eso, 56);
    Ama = BCa ^ ((~BCe) & BCi);
    Ame = BCe ^ ((~BCi) & BCo);
    Ami = BCi ^ ((~BCo) & BCu);
    Amo = BCo ^ ((~BCu) & BCa);
    Amu = BCu ^ ((~BCa) & BCe);

    Ebi ^= Di; BCa = ROL(Ebi, 62);
    Ego ^= Do; BCe = ROL(Ego, 55);
    Eku ^= Du; BCi = ROL(Eku, 39);
    Ema ^= Da; BCo = ROL(Ema, 41);
    Ese ^= De; BCu = ROL(Ese, 2);
    Asa = BCa ^ ((~BCe) & BCi);
    Ase = BCe ^ ((~BCi) & BCo);
    Asi = BCi ^ ((~BCo) & BCu);
    Aso = BCo ^ ((~BCu) & BCa);
    Asu = BCu ^ ((~BCa) & BCe);
  }

  state[0] = Aba; state[1] = Abe; state[2] = Abi; state[3] = Abo; state[4] = Abu;
  state[5] = Aga; state[6] = Age; state[7] = Agi; state[8] = Ago; state[9] = Agu;
  state[10] = Aka; state[11] = Ake; state[12] = Aki; state[13] = Ako; state[14] = Aku;
  state[15] = Ama; state[16] = Ame; state[17] = Ami; state[18] = Amo; state[19] = Amu;
  state[20] = Asa; state[21] = Ase; state[22] = Asi; state[23] = Aso; state[24] = Asu;
}

static void keccak_absorb(uint64_t s[25], size_t *pos, size_t r, const uint8_t *m, size_t mlen) {
  size_t p = *pos;
  while (mlen > 0) {
    if (p == 0 && mlen >= r) {
      for (size_t i = 0; i < r / 8; ++i) {
        s[i] ^= load64(m + 8 * i);
      }
      KeccakF1600_StatePermute(s);
      m += r;
      mlen -= r;
    } else {
      size_t take = r - p;
      if (take > mlen) take = mlen;
      for (size_t i = 0; i < take; ++i) {
        size_t idx = p + i;
        s[idx / 8] ^= ((uint64_t)m[i]) << (8 * (idx % 8));
      }
      p += take;
      m += take;
      mlen -= take;
      if (p == r) {
        KeccakF1600_StatePermute(s);
        p = 0;
      }
    }
  }
  *pos = p;
}

static void keccak_finalize(uint64_t s[25], size_t *pos, size_t r, uint8_t domain) {
  size_t p = *pos;
  s[p / 8] ^= ((uint64_t)domain) << (8 * (p % 8));
  s[(r - 1) / 8] ^= 1ULL << 63;
  KeccakF1600_StatePermute(s);
  *pos = 0;
}

static void keccak_squeeze(uint8_t *out, size_t outlen, uint64_t s[25], size_t *pos, size_t r) {
  size_t p = *pos;
  while (outlen > 0) {
    if (p == r) {
      KeccakF1600_StatePermute(s);
      p = 0;
    }
    if (p == 0 && outlen >= r) {
      for (size_t i = 0; i < r / 8; ++i) {
        store64(out + 8 * i, s[i]);
      }
      out += r;
      outlen -= r;
      p = r;
    } else {
      size_t take = r - p;
      if (take > outlen) take = outlen;
      for (size_t i = 0; i < take; ++i) {
        size_t idx = p + i;
        out[i] = (uint8_t)(s[idx / 8] >> (8 * (idx % 8)));
      }
      p += take;
      out += take;
      outlen -= take;
    }
  }
  *pos = p;
}

void shake128_inc_init(shake128incctx *state) {
  memset(state->s, 0, sizeof(state->s));
  state->pos = 0;
}

void shake128_inc_absorb(shake128incctx *state, const uint8_t *in, size_t inlen) {
  keccak_absorb(state->s, &state->pos, SHAKE128_RATE, in, inlen);
}

void shake128_inc_finalize(shake128incctx *state) {
  keccak_finalize(state->s, &state->pos, SHAKE128_RATE, 0x1F);
}

void shake128_inc_squeeze(uint8_t *out, size_t outlen, shake128incctx *state) {
  keccak_squeeze(out, outlen, state->s, &state->pos, SHAKE128_RATE);
}

void shake128_squeezeblocks(uint8_t *out, size_t nblocks, shake128incctx *state) {
  keccak_squeeze(out, nblocks * SHAKE128_RATE, state->s, &state->pos, SHAKE128_RATE);
}

static void volatile_zero(void *ptr, size_t len) {
  volatile uint8_t *p = (volatile uint8_t *)ptr;
  while (len--) {
    *p++ = 0;
  }
}

void shake128_inc_ctx_release(shake128incctx *state) {
  volatile_zero(state, sizeof(*state));
}

void shake128_absorb_once(shake128incctx *state, const uint8_t *in, size_t inlen) {
  shake128_inc_init(state);
  shake128_inc_absorb(state, in, inlen);
  shake128_inc_finalize(state);
}

void shake256_inc_init(shake256incctx *state) {
  memset(state->s, 0, sizeof(state->s));
  state->pos = 0;
}

void shake256_inc_absorb(shake256incctx *state, const uint8_t *in, size_t inlen) {
  keccak_absorb(state->s, &state->pos, SHAKE256_RATE, in, inlen);
}

void shake256_inc_finalize(shake256incctx *state) {
  keccak_finalize(state->s, &state->pos, SHAKE256_RATE, 0x1F);
}

void shake256_inc_squeeze(uint8_t *out, size_t outlen, shake256incctx *state) {
  keccak_squeeze(out, outlen, state->s, &state->pos, SHAKE256_RATE);
}

void shake256_squeezeblocks(uint8_t *out, size_t nblocks, shake256incctx *state) {
  keccak_squeeze(out, nblocks * SHAKE256_RATE, state->s, &state->pos, SHAKE256_RATE);
}

void shake256_inc_ctx_release(shake256incctx *state) {
  volatile_zero(state, sizeof(*state));
}

void shake256_absorb_once(shake256incctx *state, const uint8_t *in, size_t inlen) {
  shake256_inc_init(state);
  shake256_inc_absorb(state, in, inlen);
  shake256_inc_finalize(state);
}

void shake256(uint8_t *out, size_t outlen, const uint8_t *in, size_t inlen) {
  shake256incctx st;
  shake256_absorb_once(&st, in, inlen);
  shake256_inc_squeeze(out, outlen, &st);
  shake256_inc_ctx_release(&st);
}
