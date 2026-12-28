/**
 * Spec-compliant pure-JS BLAKE3 (512-bit / 64-byte XOF output) for Cloudflare Workers.
 * Matches third_party/BLAKE3 (blake3_hasher_finalize(..., 64)) byte-for-byte with zero dependencies.
 */

const IV = new Uint32Array([
  0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
  0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
]);

const MSG_PERM = [2, 6, 3, 10, 7, 0, 4, 13, 1, 11, 12, 5, 9, 14, 15, 8];

const CHUNK_START = 1;
const CHUNK_END = 2;
const PARENT = 4;
const ROOT = 8;
const BLOCK_LEN = 64;
const CHUNK_LEN = 1024;

function rotr32(x, n) {
  return (x >>> n) | (x << (32 - n));
}

function g(state, a, b, c, d, mx, my) {
  state[a] = (state[a] + state[b] + mx) >>> 0;
  state[d] = rotr32(state[d] ^ state[a], 16) >>> 0;
  state[c] = (state[c] + state[d]) >>> 0;
  state[b] = rotr32(state[b] ^ state[c], 12) >>> 0;
  state[a] = (state[a] + state[b] + my) >>> 0;
  state[d] = rotr32(state[d] ^ state[a], 8) >>> 0;
  state[c] = (state[c] + state[d]) >>> 0;
  state[b] = rotr32(state[b] ^ state[c], 7) >>> 0;
}

function round(state, m) {
  g(state, 0, 4, 8, 12, m[0], m[1]);
  g(state, 1, 5, 9, 13, m[2], m[3]);
  g(state, 2, 6, 10, 14, m[4], m[5]);
  g(state, 3, 7, 11, 15, m[6], m[7]);
  g(state, 0, 5, 10, 15, m[8], m[9]);
  g(state, 1, 6, 11, 12, m[10], m[11]);
  g(state, 2, 7, 8, 13, m[12], m[13]);
  g(state, 3, 4, 9, 14, m[14], m[15]);
}

function compress(cv, blockWords, counterLo, counterHi, blockLen, flags) {
  const state = new Uint32Array([
    cv[0], cv[1], cv[2], cv[3],
    cv[4], cv[5], cv[6], cv[7],
    IV[0], IV[1], IV[2], IV[3],
    counterLo >>> 0, counterHi >>> 0, blockLen >>> 0, flags >>> 0,
  ]);
  let m = new Uint32Array(blockWords);
  for (let r = 0; r < 7; r++) {
    round(state, m);
    if (r < 6) {
      const next = new Uint32Array(16);
      for (let i = 0; i < 16; i++) next[i] = m[MSG_PERM[i]];
      m = next;
    }
  }
  for (let i = 0; i < 8; i++) {
    state[i] = (state[i] ^ state[i + 8]) >>> 0;
    state[i + 8] = (state[i + 8] ^ cv[i]) >>> 0;
  }
  return state;
}

function bytesToWords(bytes, offset, len) {
  const words = new Uint32Array(16);
  const end = offset + len;
  for (let i = 0; i < len; i++) {
    words[i >>> 2] |= (bytes[offset + i] << ((i & 3) * 8)) >>> 0;
  }
  void end;
  return words;
}

function parentOutput(leftCv, rightCv) {
  const blockWords = new Uint32Array(16);
  blockWords.set(leftCv, 0);
  blockWords.set(rightCv, 8);
  return {
    inputCv: IV,
    blockWords,
    counterLo: 0,
    counterHi: 0,
    blockLen: BLOCK_LEN,
    flags: PARENT,
  };
}

function chunkOutput(bytes, chunkStart, chunkLen, chunkCounter) {
  let cv = new Uint32Array(IV);
  const counterLo = chunkCounter >>> 0;
  const counterHi = Math.floor(chunkCounter / 0x100000000) >>> 0;

  let offset = chunkStart;
  let remaining = chunkLen;
  let blocksCompressed = 0;

  while (remaining > BLOCK_LEN) {
    const blockWords = bytesToWords(bytes, offset, BLOCK_LEN);
    const flags = blocksCompressed === 0 ? CHUNK_START : 0;
    const out = compress(cv, blockWords, counterLo, counterHi, BLOCK_LEN, flags);
    cv = out.slice(0, 8);
    offset += BLOCK_LEN;
    remaining -= BLOCK_LEN;
    blocksCompressed++;
  }

  const blockWords = bytesToWords(bytes, offset, remaining);
  const flags = (blocksCompressed === 0 ? CHUNK_START : 0) | CHUNK_END;
  return {
    inputCv: cv,
    blockWords,
    counterLo,
    counterHi,
    blockLen: remaining,
    flags,
  };
}

function outputCv(out) {
  return compress(
    out.inputCv,
    out.blockWords,
    out.counterLo,
    out.counterHi,
    out.blockLen,
    out.flags,
  ).slice(0, 8);
}

/**
 * Computes BLAKE3 with arbitrary output byte length (default 64 bytes = 512 bits).
 * @param {Uint8Array} input
 * @param {number} [outLen=64]
 * @returns {Uint8Array}
 */
export function blake3Bytes(input, outLen = 64) {
  const bytes = input instanceof Uint8Array ? input : new Uint8Array(input);
  const cvStack = [];
  let totalChunks = 0;

  let pos = 0;
  if (bytes.length === 0) {
    const rootOut = chunkOutput(bytes, 0, 0, 0);
    return finalizeRoot(rootOut, outLen);
  }

  while (bytes.length - pos > CHUNK_LEN) {
    const out = chunkOutput(bytes, pos, CHUNK_LEN, totalChunks);
    let newCv = outputCv(out);
    totalChunks++;
    let mergeCount = totalChunks;
    while ((mergeCount & 1) === 0) {
      const leftCv = cvStack.pop();
      newCv = outputCv(parentOutput(leftCv, newCv));
      mergeCount >>>= 1;
    }
    cvStack.push(newCv);
    pos += CHUNK_LEN;
  }

  let rootOut = chunkOutput(bytes, pos, bytes.length - pos, totalChunks);
  while (cvStack.length > 0) {
    const leftCv = cvStack.pop();
    const rightCv = outputCv(rootOut);
    rootOut = parentOutput(leftCv, rightCv);
  }
  return finalizeRoot(rootOut, outLen);
}

function finalizeRoot(rootOut, outLen) {
  const result = new Uint8Array(outLen);
  let outOffset = 0;
  let outBlockCounter = 0;
  while (outOffset < outLen) {
    const words = compress(
      rootOut.inputCv,
      rootOut.blockWords,
      outBlockCounter >>> 0,
      Math.floor(outBlockCounter / 0x100000000) >>> 0,
      rootOut.blockLen,
      rootOut.flags | ROOT,
    );
    for (let i = 0; i < 16 && outOffset < outLen; i++) {
      const w = words[i];
      if (outOffset < outLen) result[outOffset++] = w & 0xff;
      if (outOffset < outLen) result[outOffset++] = (w >>> 8) & 0xff;
      if (outOffset < outLen) result[outOffset++] = (w >>> 16) & 0xff;
      if (outOffset < outLen) result[outOffset++] = (w >>> 24) & 0xff;
    }
    outBlockCounter++;
  }
  return result;
}

/**
 * Computes 512-bit (128 lowercase hex chars) BLAKE3 digest.
 * @param {Uint8Array} input
 * @returns {string}
 */
export function blake3Hex512(input) {
  const digest = blake3Bytes(input, 64);
  let hex = "";
  for (let i = 0; i < digest.length; i++) {
    hex += digest[i].toString(16).padStart(2, "0");
  }
  return hex;
}
