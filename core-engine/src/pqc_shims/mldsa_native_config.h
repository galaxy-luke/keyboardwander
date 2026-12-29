/* Keyboard-Wander minimal configuration for liboqs 0.17.0 mldsa-native (ML-DSA-65, FIPS 204).
 * Zero heap allocation, zero external RNG/Keccak dependencies (uses libsodium + local fips202.c). */
#ifndef KEYBOARD_WANDER_MLDSA_NATIVE_CONFIG_H_
#define KEYBOARD_WANDER_MLDSA_NATIVE_CONFIG_H_

#define MLD_CONFIG_PARAMETER_SET 65
#define MLD_CONFIG_NAMESPACE_PREFIX kw_mldsa65
#define MLD_CONFIG_SERIAL_FIPS202_ONLY
#define MLD_CONFIG_NO_ASM
#define MLD_CONFIG_FIPS202_CUSTOM_HEADER "mldsa_fips202_glue.h"

#if !defined(__ASSEMBLER__)
#include <stddef.h>
#include <stdint.h>
#include <sodium/randombytes.h>
#include <sodium/utils.h>

#define MLD_CONFIG_CUSTOM_RANDOMBYTES
static inline int mld_randombytes(uint8_t *out, size_t outlen) {
  randombytes_buf(out, outlen);
  return 0;
}

#define MLD_CONFIG_CUSTOM_ZEROIZE
static inline void mld_zeroize(void *ptr, size_t len) {
  sodium_memzero(ptr, len);
}
#endif /* !__ASSEMBLER__ */

#endif /* KEYBOARD_WANDER_MLDSA_NATIVE_CONFIG_H_ */
