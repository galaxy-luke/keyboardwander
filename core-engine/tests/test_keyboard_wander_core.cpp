#include <algorithm>
#include <cassert>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <limits>
#include <string>
#include <tuple>
#include <vector>

#include "../src/fkdict_reader.hpp"
#include "keyboard_wander_core.h"
#include "../src/ngram_table.hpp"
#include "../src/overlay_dict.hpp"

namespace {

int g_failures = 0;

void check(bool cond, const char* msg) {
  if (!cond) {
    std::fprintf(stderr, "[FAIL] %s\n", msg);
    ++g_failures;
  } else {
    std::printf("[PASS] %s\n", msg);
  }
}

fk_response_t sendChar(fk_engine_t* eng, char c, uint32_t flags = FK_FLAG_NONE) {
  fk_key_event_t ev{};
  ev.struct_size = sizeof(ev);
  ev.event_type = FK_KEY_CHAR;
  ev.keycode = static_cast<uint32_t>(static_cast<unsigned char>(c));
  ev.flags = flags;
  fk_response_t resp{};
  fk_status_t st = fk_engine_process_key(eng, &ev, &resp);
  assert(st == FK_OK);
  return resp;
}

fk_response_t sendKey(fk_engine_t* eng, fk_key_event_type_t type, uint32_t code = 0,
                      uint32_t flags = FK_FLAG_NONE) {
  fk_key_event_t ev{};
  ev.struct_size = sizeof(ev);
  ev.event_type = type;
  ev.keycode = code;
  ev.flags = flags;
  fk_response_t resp{};
  fk_status_t st = fk_engine_process_key(eng, &ev, &resp);
  assert(st == FK_OK);
  return resp;
}

fk_response_t typeKeys(fk_engine_t* eng, const std::string& keys, uint32_t flags = FK_FLAG_NONE) {
  fk_response_t last{};
  for (char c : keys) {
    if (c == ' ') {
      last = sendKey(eng, FK_KEY_SPACE, ' ', flags);
    } else {
      last = sendChar(eng, c, flags);
    }
  }
  return last;
}

bool hasCandidate(const fk_response_t& resp, const char* needle) {
  for (uint32_t i = 0; i < resp.candidate_count; ++i) {
    if (std::strcmp(resp.candidates[i].text, needle) == 0) return true;
  }
  return false;
}

int findCandidateIndex(const fk_response_t& resp, const char* needle) {
  for (uint32_t i = 0; i < resp.candidate_count; ++i) {
    if (std::strcmp(resp.candidates[i].text, needle) == 0) return static_cast<int>(i);
  }
  return -1;
}

}  // namespace

int main(int argc, char** argv) {
  std::string out_dir = (argc >= 2) ? argv[1] : "../lexicon-pipeline/out";
  std::string mcb_path = out_dir + "/data.txt";
  std::string sh_path = out_dir + "/fk_shorthand.fkdict";
  std::string en_path = out_dir + "/fk_symspell_en.fkdict";
  std::string assoc_path = out_dir + "/associated-phrases-v2.txt";
  std::string opencc_dir = out_dir + "/opencc";

  fk_config_t cfg{};
  cfg.struct_size = sizeof(cfg);
  cfg.abi_version = FK_ABI_VERSION;
  cfg.mcb_data = fk_asset_ref_t{mcb_path.c_str(), -1, 0, 0};
  cfg.shorthand_dict = fk_asset_ref_t{sh_path.c_str(), -1, 0, 0};
  cfg.symspell_en_dict = fk_asset_ref_t{en_path.c_str(), -1, 0, 0};
  cfg.assoc_phrases = fk_asset_ref_t{assoc_path.c_str(), -1, 0, 0};
  cfg.opencc_data_dir = opencc_dir.c_str();

  fk_engine_t* eng = nullptr;
  check(fk_engine_create(&cfg, &eng) == FK_OK && eng != nullptr, "engine create");
  if (!eng) return 1;

  // 1. Personal learning boost MUST preserve Rank #1 multi-char sentence after typing it once (#7)
  // "今天天氣": ㄐㄧㄣ(ru p space) ㄊㄧㄢ(w u 0 space) ㄊㄧㄢ(w u 0 space) ㄑㄧˋ(f u 4)
  {
    fk_engine_reset(eng);
    const std::string keys = "rup wu0 wu0 fu4";
    auto r1 = typeKeys(eng, keys);
    check(r1.candidate_count > 0 && std::strcmp(r1.candidates[0].text, "今天天氣") == 0,
          "Today's weather initial Top-1 == 今天天氣");
    // Verify tail candidates preserve full sentence prefix (never single-char tail "氣"/"汽")
    bool allFullPrefix = true;
    for (uint32_t i = 0; i < r1.candidate_count && i < 8; ++i) {
      if (r1.candidates[i].source == FK_CAND_ZHUYIN_FULL && r1.candidates[i].text_len < 12) {
        allFullPrefix = false;
      }
    }
    check(allFullPrefix, "Multi-char sentence tail candidates preserve full prefix (#7)");

    // Commit Top-1 once -> records user_db_ selection boost
    sendKey(eng, FK_KEY_ENTER);
    // Re-type exact same keys -> MUST STILL be Rank #1 "今天天氣"!
    auto r2 = typeKeys(eng, keys);
    check(r2.candidate_count > 0 && std::strcmp(r2.candidates[0].text, "今天天氣") == 0,
          "Repeat typing 今天天氣 keeps Rank #1 after user_db boost (#7)");
    fk_engine_reset(eng);
  }

  // 2. lookupReading: 十 MUST return ㄕˊ (NOT _punctuation_list), 怪 -> ㄍㄨㄞˋ (#8)
  {
    char buf[64] = {};
    int32_t n1 = fk_engine_lookup_reading(eng, "十", std::strlen("十"), buf, sizeof(buf));
    check(n1 > 0 && std::strcmp(buf, "ㄕˊ") == 0, "lookupReading(十) == ㄕˊ (#8)");
    int32_t n2 = fk_engine_lookup_reading(eng, "怪", std::strlen("怪"), buf, sizeof(buf));
    check(n2 > 0 && std::strcmp(buf, "ㄍㄨㄞˋ") == 0, "lookupReading(怪) == ㄍㄨㄞˋ (#8)");
    fk_engine_trim_memory(eng, 1);
    int32_t n3 = fk_engine_lookup_reading(eng, "十", std::strlen("十"), buf, sizeof(buf));
    check(n3 > 0 && std::strcmp(buf, "ㄕˊ") == 0, "lookupReading(十) works after trimMemory(1)");
  }

  // 3. Bare consonant + Spacebar commits top word (not raw Bopomofo ㄋ) (#14)
  {
    fk_engine_reset(eng);
    auto r = sendChar(eng, 's');  // ㄋ
    std::printf("  [debug] bare 's'(ㄋ) top1='%s' count=%u\n",
                r.candidate_count > 0 ? r.candidates[0].text : "", r.candidate_count);
    check(r.candidate_count > 0 && std::strcmp(r.candidates[0].text, "ㄋ") != 0,
          "Bare consonant ㄋ Top-1 is a real Hanzi (not raw ㄋ)");
    auto rSpace = sendKey(eng, FK_KEY_SPACE, ' ');
    std::printf("  [debug] bare 's'(ㄋ)+Space committed='%s'\n", rSpace.committed_text);
    check(rSpace.committed_len > 0 && std::strcmp(rSpace.committed_text, "ㄋ") != 0,
          "Bare consonant ㄋ + Space commits Hanzi (not raw ㄋ) (#14)");
  }

  // 4. Multi-syllable toneless prediction works even when 1st syllable has 0 Tone-1 entries (#14)
  {
    fk_engine_reset(eng);
    auto rNiHao = typeKeys(eng, "sucl");  // ㄋㄧㄏㄠ
    std::printf("  [debug] sucl(ㄋㄧㄏㄠ) top1='%s' count=%u\n",
                rNiHao.candidate_count > 0 ? rNiHao.candidates[0].text : "", rNiHao.candidate_count);
    check(hasCandidate(rNiHao, "你好"), "Toneless ㄋㄧㄏㄠ predicts 你好 (#14)");
    fk_engine_reset(eng);
    auto rMeiYou = typeKeys(eng, "aou.");  // ㄇㄟㄧㄡ
    check(hasCandidate(rMeiYou, "沒有"), "Toneless ㄇㄟㄧㄡ predicts 沒有 (#14)");

    // 4b. Toneless multi-syllable exact rhyme matching & live reading_text (SwiftKey parity)
    fk_engine_reset(eng);
    auto rXmas = typeKeys(eng, "g/20");  // ㄕㄥㄉㄢ -> 聖誕 / 生蛋 (NOT 受到/時代!)
    std::printf("  [debug] g/20(ㄕㄥㄉㄢ) reading='%s' top1='%s' count=%u\n",
                rXmas.reading_text ? rXmas.reading_text : "",
                rXmas.candidate_count > 0 ? rXmas.candidates[0].text : "", rXmas.candidate_count);
    check(rXmas.reading_text && std::strcmp(rXmas.reading_text, "ㄕㄥㄉㄢ") == 0,
          "Toneless g/20 reading_text == ㄕㄥㄉㄢ");
    check(rXmas.candidate_count > 0 && std::strcmp(rXmas.candidates[0].text, "聖誕") == 0,
          "Toneless ㄕㄥㄉㄢ Top-1 == 聖誕 (not 受到/時代)");

    // Backspace once -> ㄕㄥㄉ -> reading_text immediately shrinks and keeps ㄕㄥ-matched words
    auto rXmasBs = sendKey(eng, FK_KEY_BACKSPACE, 0);
    std::printf("  [debug] g/2(ㄕㄥㄉ) reading='%s' top1='%s' count=%u\n",
                rXmasBs.reading_text ? rXmasBs.reading_text : "",
                rXmasBs.candidate_count > 0 ? rXmasBs.candidates[0].text : "", rXmasBs.candidate_count);
    check(rXmasBs.reading_text && std::strcmp(rXmasBs.reading_text, "ㄕㄥㄉ") == 0,
          "Backspace from ㄕㄥㄉㄢ immediately updates reading_text == ㄕㄥㄉ");
    check(rXmasBs.candidate_count > 0 &&
              std::strcmp(rXmasBs.candidates[0].text, "受到") != 0 &&
              std::strcmp(rXmasBs.candidates[0].text, "時代") != 0,
          "Partial ㄕㄥㄉ rejects unrelated 受到/時代 as Top-1");

    fk_engine_reset(eng);
    auto rXmasDay = typeKeys(eng, "g/20ru,");  // ㄕㄥㄉㄢㄐㄧㄝ -> 聖誕節
    std::printf("  [debug] g/20ru,(ㄕㄥㄉㄢㄐㄧㄝ) reading='%s' top1='%s'\n",
                rXmasDay.reading_text ? rXmasDay.reading_text : "",
                rXmasDay.candidate_count > 0 ? rXmasDay.candidates[0].text : "");
    check(rXmasDay.reading_text && std::strcmp(rXmasDay.reading_text, "ㄕㄥㄉㄢㄐㄧㄝ") == 0,
          "Toneless 3-syllable reading_text == ㄕㄥㄉㄢㄐㄧㄝ");
    check(rXmasDay.candidate_count > 0 && std::strcmp(rXmasDay.candidates[0].text, "聖誕節") == 0,
          "Toneless ㄕㄥㄉㄢㄐㄧㄝ Top-1 == 聖誕節");
    fk_engine_reset(eng);
  }

  // 5. SymSpell exact English word "hi" is NOT evicted to "his" (#14)
  {
    fk_engine_reset(eng);
    auto rHi = typeKeys(eng, "hi", FK_FLAG_ENGLISH_MODE);
    std::printf("  [debug] EN 'hi' top1='%s' count=%u\n",
                rHi.candidate_count > 0 ? rHi.candidates[0].text : "", rHi.candidate_count);
    check(rHi.candidate_count > 0 && std::strcmp(rHi.candidates[0].text, "hi") == 0,
          "SymSpell English exact word 'hi' is Top-1 (not 'his') (#14)");
    fk_engine_reset(eng);
  }

  // 6. Armor Mode survives attachUserDb(read_only=false) and truly blocks learning (#9)
  {
    fk_engine_reset(eng);
    fk_engine_set_armor_mode(eng, 1);
    fk_engine_attach_user_db(eng, nullptr, nullptr, 0);
    auto r = typeKeys(eng, "su3");
    check(r.armor_active == 1u, "Armor Mode survives attachUserDb(read_only=false) (#9)");
    fk_engine_set_armor_mode(eng, 0);
    fk_engine_reset(eng);
  }

  // 7. Invalid event_type rejected cleanly (A3)
  {
    fk_key_event_t bad{};
    bad.struct_size = sizeof(bad);
    bad.event_type = 99u;
    bad.keycode = 'a';
    fk_response_t resp{};
    check(fk_engine_process_key(eng, &bad, &resp) == FK_ERR_INVALID_ARG,
          "Invalid event_type returns FK_ERR_INVALID_ARG (A3)");
  }

  // 8. Stage 1A: Full Pinyin, Xiaohe Double-Pinyin, Fuzzy Pinyin, lookupPinyin & UserDb sync
  {
    std::string py_path = out_dir + "/fk_pinyin.fkdict";
    fk_asset_ref_t py_ref{py_path.c_str(), -1, 0, 0};
    check(fk_engine_load_pinyin_dict(eng, &py_ref) == FK_OK, "load fk_pinyin.fkdict");

    fk_engine_set_pinyin_config(eng, FK_PINYIN_FULL, FK_FUZZY_NONE);
    fk_engine_reset(eng);
    auto rNiHao = typeKeys(eng, "nihao", FK_FLAG_PINYIN_MODE);
    check(rNiHao.candidate_count > 0 && hasCandidate(rNiHao, "你好"),
          "Full Pinyin 'nihao' contains 你好");
    fk_engine_reset(eng);
    auto rZg = typeKeys(eng, "zhongguo", FK_FLAG_PINYIN_MODE);
    check(rZg.candidate_count > 0 && hasCandidate(rZg, "中國"),
          "Full Pinyin 'zhongguo' contains 中國");
    fk_engine_reset(eng);
    auto rSh = typeKeys(eng, "tw", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rSh, "台灣"), "Pinyin initial shorthand 'tw' contains 台灣");

    // Full Pinyin lue/lve & nue/nve normalization (略/虐)
    fk_engine_set_pinyin_config(eng, FK_PINYIN_FULL, FK_FUZZY_NONE);
    fk_engine_reset(eng);
    auto rLue = typeKeys(eng, "lue", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rLue, "略"), "Full Pinyin 'lue' normalizes to 'lve' and contains 略");
    fk_engine_reset(eng);
    auto rLve = typeKeys(eng, "lve", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rLve, "略"), "Full Pinyin 'lve' contains 略");

    // Xiaohe Double-Pinyin: ni(ni) + hc(hao) -> 你好; vs(zhong) + go(guo) -> 中國;
    // trailing Double-Pinyin initial key 'u' (sh) after 'vs' (zhong) -> 中山/重視/中時
    fk_engine_set_pinyin_config(eng, FK_PINYIN_XIAOHE, FK_FUZZY_NONE);
    fk_engine_reset(eng);
    auto rXh = typeKeys(eng, "nihc", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rXh, "你好"), "Xiaohe Double-Pinyin 'nihc' contains 你好");
    fk_engine_reset(eng);
    auto rXh2 = typeKeys(eng, "vsgo", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rXh2, "中國"), "Xiaohe Double-Pinyin 'vsgo' contains 中國");
    fk_engine_reset(eng);
    auto rXh3 = typeKeys(eng, "vsu", FK_FLAG_PINYIN_MODE);
    check(rXh3.candidate_count > 0 && (hasCandidate(rXh3, "中山") || hasCandidate(rXh3, "重視") || hasCandidate(rXh3, "中文") || hasCandidate(rXh3, "中")),
          "Xiaohe Double-Pinyin partial 'vsu' (zhong+sh) maps 'u'->'s' shorthand cleanly");

    // Ziranma / MSPY / Guobiao Double-Pinyin smoke verification
    fk_engine_set_pinyin_config(eng, FK_PINYIN_ZIRANMA, FK_FUZZY_NONE);
    fk_engine_reset(eng);
    auto rZr = typeKeys(eng, "nihk", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rZr, "你好"), "Ziranma Double-Pinyin 'nihk' contains 你好");

    fk_engine_set_pinyin_config(eng, FK_PINYIN_MSPY, FK_FUZZY_NONE);
    fk_engine_reset(eng);
    auto rMs = typeKeys(eng, "nihk", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rMs, "你好"), "MSPY Double-Pinyin 'nihk' contains 你好");

    fk_engine_set_pinyin_config(eng, FK_PINYIN_GUOBIAO, FK_FUZZY_NONE);
    fk_engine_reset(eng);
    auto rGb = typeKeys(eng, "nihk", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rGb, "你好"), "Guobiao Double-Pinyin 'nihk' contains 你好");

    // Fuzzy Pinyin z<->zh: 'zongguo' -> 中國
    fk_engine_set_pinyin_config(eng, FK_PINYIN_FULL, FK_FUZZY_Z_ZH);
    fk_engine_reset(eng);
    auto rFuz = typeKeys(eng, "zongguo", FK_FLAG_PINYIN_MODE);
    check(hasCandidate(rFuz, "中國"), "Fuzzy Pinyin (z<->zh) 'zongguo' contains 中國");

    // lookupPinyin
    char py_buf[64] = {};
    int32_t pyn = fk_engine_lookup_pinyin(eng, "好", std::strlen("好"), py_buf, sizeof(py_buf));
    check(pyn > 0 && std::strcmp(py_buf, "hao") == 0, "lookupPinyin(好) == hao");

    // UserDb encrypted write-through pop event
    fk_engine_set_user_db_mode(eng, 2u);
    fk_engine_reset(eng);
    typeKeys(eng, "nihao", FK_FLAG_PINYIN_MODE);
    sendKey(eng, FK_KEY_ENTER);
    char ev_buf[256] = {};
    int32_t evn = fk_engine_pop_learned_event(eng, ev_buf, sizeof(ev_buf));
    check(evn > 0 && std::strstr(ev_buf, "py\x1f" "nihao\x1f") != nullptr,
          "popLearnedEvent emits py\\x1fnihao\\x1f<phrase>");
  }

  // 9. Stage 1A: libsodium .keyboardwanderbak Argon2id + XChaCha20-Poly1305 round-trip + tamper reject
  {
    const char* msg = "{\"schemaVersion\":1,\"hello\":\"Keyboard-Wander台灣\"}";
    const size_t msg_len = std::strlen(msg);
    const char* pw = "SuperSecret2026!";
    std::vector<uint8_t> enc(msg_len + FK_BACKUP_OVERHEAD_BYTES);
    size_t enc_len = 0;
    fk_status_t st_e = fk_backup_encrypt(reinterpret_cast<const uint8_t*>(msg), msg_len,
                                         pw, std::strlen(pw), enc.data(), enc.size(), &enc_len);
    check(st_e == FK_OK && enc_len == msg_len + FK_BACKUP_OVERHEAD_BYTES,
          "fk_backup_encrypt Argon2id+XChaCha20-Poly1305 succeeds");

    std::vector<uint8_t> dec(msg_len + 1, 0);
    size_t dec_len = 0;
    fk_status_t st_d = fk_backup_decrypt(enc.data(), enc_len, pw, std::strlen(pw),
                                         dec.data(), dec.size(), &dec_len);
    check(st_d == FK_OK && dec_len == msg_len && std::memcmp(dec.data(), msg, msg_len) == 0,
          "fk_backup_decrypt round-trip matches plaintext");

    // Wrong password rejected
    fk_status_t st_bad_pw = fk_backup_decrypt(enc.data(), enc_len, "WrongPassword!", 14,
                                              dec.data(), dec.size(), &dec_len);
    check(st_bad_pw != FK_OK, "fk_backup_decrypt rejects wrong password");

    // 1-bit tamper rejected
    enc[enc_len - 1] ^= 0x01u;
    fk_status_t st_tamper = fk_backup_decrypt(enc.data(), enc_len, pw, std::strlen(pw),
                                              dec.data(), dec.size(), &dec_len);
    check(st_tamper != FK_OK, "fk_backup_decrypt rejects 1-bit tampered blob");

    // Multi-byte UTF-8 password (ASCII + CJK + 4-byte emoji) byte-exact parity
    const char* utf8_pw = "Pw\xe5\xaf\x86\xe7\xa2\xbc\xf0\x9f\x94\x90!";
    const size_t utf8_pw_len = std::strlen(utf8_pw);
    std::vector<uint8_t> enc_u(msg_len + FK_BACKUP_OVERHEAD_BYTES);
    size_t enc_u_len = 0;
    fk_status_t st_eu = fk_backup_encrypt(reinterpret_cast<const uint8_t*>(msg), msg_len,
                                          utf8_pw, utf8_pw_len, enc_u.data(), enc_u.size(), &enc_u_len);
    check(st_eu == FK_OK && enc_u_len == msg_len + FK_BACKUP_OVERHEAD_BYTES,
          "fk_backup_encrypt supports multi-byte UTF-8 password");
    std::vector<uint8_t> dec_u(msg_len + 1, 0);
    size_t dec_u_len = 0;
    fk_status_t st_du = fk_backup_decrypt(enc_u.data(), enc_u_len, utf8_pw, utf8_pw_len,
                                          dec_u.data(), dec_u.size(), &dec_u_len);
    check(st_du == FK_OK && dec_u_len == msg_len && std::memcmp(dec_u.data(), msg, msg_len) == 0,
          "fk_backup_decrypt round-trips multi-byte UTF-8 password");
  }

  // 10. Stage 1B: ETen26 & Hsu 26-key Zhuyin layouts + Offline English Glide typing
  {
    // ETen26: ㄋㄧˇ ㄏㄠˇ -> n e j h z j -> 你好
    fk_engine_set_zhuyin_layout(eng, FK_ZHUYIN_ETEN26);
    fk_engine_reset(eng);
    auto rEt = typeKeys(eng, "nejhzj", FK_FLAG_NO_MIXED_ENGLISH);
    check(hasCandidate(rEt, "你好"), "ETen26 'nejhzj' contains 你好");

    // Hsu 26-key: ㄋㄧˇ ㄏㄠˇ -> n e f h w f -> 你好
    fk_engine_set_zhuyin_layout(eng, FK_ZHUYIN_HSU);
    fk_engine_reset(eng);
    auto rHsu = typeKeys(eng, "nefhwf", FK_FLAG_NO_MIXED_ENGLISH);
    check(hasCandidate(rHsu, "你好"), "Hsu 26-key 'nefhwf' contains 你好");

    // Restore standard Daqian 41
    fk_engine_set_zhuyin_layout(eng, FK_ZHUYIN_STANDARD);

    // Offline QWERTY Glide: "hello" (h->e->l->o)
    const float hello_x[] = {0.60f, 0.45f, 0.25f, 0.55f, 0.90f, 0.88f, 0.85f};
    const float hello_y[] = {0.50f, 0.35f, 0.17f, 0.35f, 0.50f, 0.35f, 0.17f};
    fk_response_t rGlide{};
    fk_status_t st_g = fk_engine_decode_glide(eng, hello_x, hello_y, 7, 1u, FK_FLAG_NONE, &rGlide);
    check(st_g == FK_OK && rGlide.candidate_count > 0 && hasCandidate(rGlide, "hello"),
          "Glide path h->e->l->o decodes 'hello'");

    // Offline QWERTY Glide with Shift: "world" (w->o->r->l->d)
    const float world_x[] = {0.15f, 0.50f, 0.85f, 0.60f, 0.35f, 0.62f, 0.90f, 0.60f, 0.30f};
    const float world_y[] = {0.17f, 0.17f, 0.17f, 0.17f, 0.17f, 0.33f, 0.50f, 0.50f, 0.50f};
    fk_response_t rGlide2{};
    fk_status_t st_g2 = fk_engine_decode_glide(eng, world_x, world_y, 9, 1u, FK_FLAG_SHIFT, &rGlide2);
    check(st_g2 == FK_OK && rGlide2.candidate_count > 0 && hasCandidate(rGlide2, "World"),
          "Glide path w->o->r->l->d with SHIFT decodes 'World'");

    // English literal safety: typing 'fo' must stay 'fo' in composing & Top-1 (never auto-flip to 'of')
    fk_engine_reset(eng);
    auto rFo = typeKeys(eng, "fo", FK_FLAG_ENGLISH_MODE | FK_FLAG_NO_AUTO_CORRECT);
    check(rFo.composing_text && std::strcmp(rFo.composing_text, "fo") == 0,
          "English 'fo' composing preview stays literal 'fo' (not 'of')");
    check(rFo.candidate_count > 0 && std::strcmp(rFo.candidates[0].text, "fo") == 0,
          "English 'fo' Top-1 stays 'fo' when auto-correct is off");

    // Zhuyin strict-tone mode (FK_FLAG_NO_TONELESS_SHORTHAND):
    // 1) Bare symbol '1' (ㄅ) and toneless 'ji' (ㄨㄛ) / shorthand 'sg1g' (ㄋㄕㄅㄕ) must NOT show Chinese guesses
    const uint32_t kStrictZh = FK_FLAG_NO_MIXED_ENGLISH | FK_FLAG_NO_TONELESS_SHORTHAND;
    fk_engine_set_zhuyin_layout(eng, FK_ZHUYIN_STANDARD);
    fk_engine_reset(eng);
    auto rStrict1 = typeKeys(eng, "ji", kStrictZh);
    check(rStrict1.composing_text && std::strcmp(rStrict1.composing_text, "ㄨㄛ") == 0,
          "Strict Zhuyin 'ㄨㄛ' without tone keeps literal composing 'ㄨㄛ'");
    check(!hasCandidate(rStrict1, "我") && !hasCandidate(rStrict1, "窩"),
          "Strict Zhuyin 'ㄨㄛ' without tone suppresses toneless/Tone-1 guesses");
    // Adding 3rd tone '3' immediately surfaces '我'
    auto rStrict1Tone = typeKeys(eng, "3", kStrictZh);
    check(hasCandidate(rStrict1Tone, "我"),
          "Strict Zhuyin 'ㄨㄛˇ' surfaces '我' once tone is typed");

    fk_engine_reset(eng);
    auto rStrictSh = typeKeys(eng, "sg1g", kStrictZh);
    check(!hasCandidate(rStrictSh, "你是不是"),
          "Strict Zhuyin suppresses initial-only shorthand 'ㄋㄕㄅㄕ' -> '你是不是'");

    fk_engine_reset(eng);
    auto rStrictMid = typeKeys(eng, "su3cl", kStrictZh);
    check(rStrictMid.composing_text && std::strcmp(rStrictMid.composing_text, "你ㄏㄠ") == 0,
          "Strict Zhuyin mid-syllable 'ㄋㄧˇㄏㄠ' shows '你ㄏㄠ' without guessing '蒿'");
    auto rStrictDone = typeKeys(eng, "3", kStrictZh);
    check(hasCandidate(rStrictDone, "你好"),
          "Strict Zhuyin 'ㄋㄧˇㄏㄠˇ' composes '你好' cleanly");

    // Regression: Strict Zhuyin with mixed English ON (app default) must NOT leak raw 'tj' or fuzzy 'jimㄨㄛ'
    // and Tone-1 Spacebar must cleanly produce 出 / 彈出 without losing unfinished trailing ㄔㄨ on prefix select.
    const uint32_t kStrictMixed = FK_FLAG_NO_TONELESS_SHORTHAND;
    fk_engine_reset(eng);
    auto rChuRaw = typeKeys(eng, "tj", kStrictMixed);
    check(rChuRaw.composing_text && std::strcmp(rChuRaw.composing_text, "ㄔㄨ") == 0,
          "Strict Zhuyin mixed-EN 'tj' keeps composing 'ㄔㄨ' (not 'tj')");
    check(rChuRaw.candidate_count == 0,
          "Strict Zhuyin mixed-EN 'tj' does not show bogus raw 'tj' chip");
    auto rChuSp = typeKeys(eng, " ", kStrictMixed);
    check(hasCandidate(rChuSp, "出"),
          "Strict Zhuyin mixed-EN 'tj'+SPACE surfaces '出'");

    fk_engine_reset(eng);
    auto rWoRaw = typeKeys(eng, "ji", kStrictMixed);
    check(rWoRaw.composing_text && std::strcmp(rWoRaw.composing_text, "ㄨㄛ") == 0,
          "Strict Zhuyin mixed-EN 'ji' keeps composing 'ㄨㄛ' (not 'jimㄨㄛ')");
    check(!hasCandidate(rWoRaw, "jim") && !hasCandidate(rWoRaw, "jig"),
          "Strict Zhuyin mixed-EN 'ji' suppresses fuzzy English suggestions");

    fk_engine_reset(eng);
    auto rTanChuRaw = typeKeys(eng, "w06tj", kStrictMixed);
    check(rTanChuRaw.reading_text && std::strcmp(rTanChuRaw.reading_text, "ㄊㄢˊㄔㄨ") == 0,
          "Strict Zhuyin 'w06tj' keeps reading 'ㄊㄢˊㄔㄨ'");
    auto rTanChuSp = typeKeys(eng, " ", kStrictMixed);
    check(hasCandidate(rTanChuSp, "彈出"),
          "Strict Zhuyin 'w06tj'+SPACE surfaces '彈出'");

    fk_engine_reset(eng);
    typeKeys(eng, "w06tj", kStrictMixed);
    fk_key_event_t selEv{};
    selEv.struct_size = sizeof(selEv);
    selEv.event_type = FK_KEY_SELECT_CANDIDATE;
    selEv.keycode = 0u;
    fk_response_t rSelPrefix{};
    fk_engine_process_key(eng, &selEv, &rSelPrefix);
    check(rSelPrefix.committed_text && std::strlen(rSelPrefix.committed_text) > 0,
          "Strict Zhuyin 'w06tj' selecting prefix commits prefix char");
    check(rSelPrefix.composing_text && std::strcmp(rSelPrefix.composing_text, "ㄔㄨ") == 0,
          "Strict Zhuyin 'w06tj' selecting prefix preserves unfinished 'ㄔㄨ'");
    auto rAfterSelSp = typeKeys(eng, " ", kStrictMixed);
    check(hasCandidate(rAfterSelSp, "出"),
          "Strict Zhuyin preserved 'ㄔㄨ'+SPACE surfaces '出'");

    // Zhuyin Daqian 41-key Glide: ㄋ(s:0.15,0.625)->ㄧ(u:0.65,0.375)->ˇ(3:0.25,0.125)
    // followed by ㄏ(c:0.25,0.875)->ㄠ(l:0.85,0.625)->ˇ(3:0.25,0.125) => 你好!
    fk_engine_set_zhuyin_layout(eng, FK_ZHUYIN_STANDARD);
    fk_engine_reset(eng);
    const float ni_x[] = {0.15f, 0.40f, 0.65f, 0.45f, 0.25f};
    const float ni_y[] = {0.625f, 0.50f, 0.375f, 0.25f, 0.125f};
    fk_response_t rZg1{};
    check(fk_engine_decode_zhuyin_glide(eng, ni_x, ni_y, 5, 1u, FK_FLAG_NO_MIXED_ENGLISH, &rZg1) == FK_OK &&
              hasCandidate(rZg1, "你"),
          "Daqian Zhuyin Glide ㄋ->ㄧ->ˇ decodes 你");
    const float hao_x[] = {0.25f, 0.55f, 0.85f, 0.55f, 0.25f};
    const float hao_y[] = {0.875f, 0.75f, 0.625f, 0.375f, 0.125f};
    fk_response_t rZg2{};
    check(fk_engine_decode_zhuyin_glide(eng, hao_x, hao_y, 5, 1u, FK_FLAG_NO_MIXED_ENGLISH, &rZg2) == FK_OK &&
              hasCandidate(rZg2, "你好"),
          "Daqian Zhuyin Glide ㄋㄧˇ + ㄏㄠˇ composes 你好");

    // Daqian Tone-1 Glide: ㄊ(w:0.15,0.375)->ㄧ(u:0.65,0.375)->ㄢ(0:0.95,0.125) = 天
    // + ㄑ(f:0.35,0.625)->ㄧ(u:0.65,0.375)->ˋ(4:0.35,0.125) = 氣 => 天氣!
    fk_engine_reset(eng);
    const float tian_x[] = {0.15f, 0.40f, 0.65f, 0.80f, 0.95f};
    const float tian_y[] = {0.375f, 0.375f, 0.375f, 0.25f, 0.125f};
    fk_response_t rZg3{};
    fk_engine_decode_zhuyin_glide(eng, tian_x, tian_y, 5, 1u, FK_FLAG_NO_MIXED_ENGLISH, &rZg3);
    const float qi_x[] = {0.35f, 0.50f, 0.65f, 0.50f, 0.35f};
    const float qi_y[] = {0.625f, 0.50f, 0.375f, 0.25f, 0.125f};
    fk_response_t rZg4{};
    check(fk_engine_decode_zhuyin_glide(eng, qi_x, qi_y, 5, 1u, FK_FLAG_NO_MIXED_ENGLISH, &rZg4) == FK_OK &&
              hasCandidate(rZg4, "天氣"),
          "Daqian Zhuyin Glide Tone-1 ㄊㄧㄢ + ㄑㄧˋ composes 天氣");
  }

  // 11. Stage 1C: 512-bit BLAKE3 + SHA-512 & Hybrid Post-Quantum (Ed25519 + NIST ML-DSA-65)
  {
    const char* sample = "{\"manifest_version\":2026121501,\"app\":\"Keyboard-Wander\"}";
    const auto* bytes = reinterpret_cast<const uint8_t*>(sample);
    const size_t slen = std::strlen(sample);

    uint8_t b3_a[64] = {}, b3_b[64] = {};
    uint8_t s512[64] = {};
    check(fk_blake3_512(bytes, slen, b3_a) == FK_OK &&
              fk_blake3_512(bytes, slen, b3_b) == FK_OK &&
              std::memcmp(b3_a, b3_b, 64) == 0,
          "BLAKE3-512 deterministic 64-byte digest succeeds");
    check(fk_sha512(bytes, slen, s512) == FK_OK && std::memcmp(b3_a, s512, 64) != 0,
          "SHA-512 64-byte digest succeeds");

    uint8_t ed_pk[FK_ED25519_PK_BYTES] = {}, ed_sk[FK_ED25519_SK_BYTES] = {};
    uint8_t ed_sig[FK_ED25519_SIG_BYTES] = {};
    std::vector<uint8_t> pq_pk(FK_MLDSA65_PK_BYTES), pq_sk(FK_MLDSA65_SK_BYTES);
    std::vector<uint8_t> pq_sig(FK_MLDSA65_SIG_BYTES);
    size_t pq_sig_len = 0;

    check(fk_ed25519_keypair(ed_pk, ed_sk) == FK_OK &&
              fk_ed25519_sign(bytes, slen, ed_sk, ed_sig) == FK_OK,
          "Ed25519 keygen + sign succeeds");
    check(fk_mldsa65_keypair(pq_pk.data(), pq_sk.data()) == FK_OK &&
              fk_mldsa65_sign(bytes, slen, pq_sk.data(), pq_sig.data(), &pq_sig_len) == FK_OK &&
              pq_sig_len == FK_MLDSA65_SIG_BYTES,
          "NIST FIPS 204 ML-DSA-65 keygen + sign (3309B) succeeds");
    check(fk_hybrid_verify(bytes, slen, ed_sig, ed_pk, pq_sig.data(), pq_sig_len, pq_pk.data(),
                           pq_pk.size()) == FK_OK,
          "Hybrid dual verification (Ed25519 + ML-DSA-65) PASSES valid manifest");

    // 1-bit tamper in ML-DSA-65 signature MUST fail hybrid check even while Ed25519 is valid!
    pq_sig[100] ^= 0x01u;
    check(fk_hybrid_verify(bytes, slen, ed_sig, ed_pk, pq_sig.data(), pq_sig_len, pq_pk.data(),
                           pq_pk.size()) != FK_OK,
          "Hybrid verification REJECTS tampered ML-DSA-65 signature");
    pq_sig[100] ^= 0x01u;

    // 1-bit tamper in Ed25519 signature MUST fail hybrid check even while ML-DSA-65 is valid!
    ed_sig[10] ^= 0x01u;
    check(fk_hybrid_verify(bytes, slen, ed_sig, ed_pk, pq_sig.data(), pq_sig_len, pq_pk.data(),
                           pq_pk.size()) != FK_OK,
          "Hybrid verification REJECTS tampered Ed25519 signature");
  }

  // 12. V1.1 Core Upgrades: ABI v2, Track R, Interactive Segment Editing & 1st-Symbol Context Assoc
  {
    check(fk_abi_version() == FK_ABI_VERSION, "Phase 3C: fk_abi_version() == FK_ABI_VERSION");

    // 12a. Track R: Daqian 41-key out-of-order transposition tolerance
    fk_engine_reset(eng);
    auto rZhe = typeKeys(eng, "k54");  // ㄜㄓˋ -> 這
    check(rZhe.candidate_count > 0 && std::strcmp(rZhe.candidates[0].text, "這") == 0,
          "V1.1 Track R: k54(ㄜㄓˋ) -> Top-1 == 這");
    check(rZhe.reading_text && std::strcmp(rZhe.reading_text, "ㄓㄜˋ") == 0,
          "V1.1 Track R: k54(ㄜㄓˋ) -> reading_text == ㄓㄜˋ");

    fk_engine_reset(eng);
    auto rHao = typeKeys(eng, "lc3");  // ㄠㄏˇ -> 好
    check(rHao.candidate_count > 0 && std::strcmp(rHao.candidates[0].text, "好") == 0,
          "V1.1 Track R: lc3(ㄠㄏˇ) -> Top-1 == 好");
    check(rHao.reading_text && std::strcmp(rHao.reading_text, "ㄏㄠˇ") == 0,
          "V1.1 Track R: lc3(ㄠㄏˇ) -> reading_text == ㄏㄠˇ");

    fk_engine_reset(eng);
    auto rGuang = typeKeys(eng, "e;j");  // ㄍㄤㄨ -> 光
    check(rGuang.candidate_count > 0 && std::strcmp(rGuang.candidates[0].text, "光") == 0,
          "V1.1 Track R: e;j(ㄍㄤㄨ) -> Top-1 == 光");
    check(rGuang.reading_text && std::strcmp(rGuang.reading_text, "ㄍㄨㄤ") == 0,
          "V1.1 Track R: e;j(ㄍㄤㄨ) -> reading_text == ㄍㄨㄤ");
    auto rGuangSpace = sendKey(eng, FK_KEY_SPACE, ' ');
    check(rGuangSpace.committed_len > 0 && std::strcmp(rGuangSpace.committed_text, "光") == 0,
          "V1.1 Track R: e;j + Space commits 光");

    fk_engine_reset(eng);
    auto rXiao = typeKeys(eng, "uvl3");  // ㄧㄒㄠˇ -> 小 & 一小 coexist
    check(rXiao.candidate_count > 0 && std::strcmp(rXiao.candidates[0].text, "小") == 0,
          "V1.1 Track R: uvl3(ㄧㄒㄠˇ) -> Top-1 == 小");
    check(hasCandidate(rXiao, "一小"),
          "V1.1 Track R: uvl3(ㄧㄒㄠˇ) preserves 一小 alongside 小");

    fk_engine_reset(eng);
    auto rWoZhe = typeKeys(eng, "ji3k54");  // ㄨㄛˇㄜㄓˋ -> 我這
    check(rWoZhe.candidate_count > 0 && std::strcmp(rWoZhe.candidates[0].text, "我這") == 0,
          "V1.1 Track R: ji3k54(ㄨㄛˇㄜㄓˋ) -> Top-1 == 我這");

    fk_engine_reset(eng);
    auto rNoTol = typeKeys(eng, "k54", FK_FLAG_NO_ORDER_TOLERANCE);
    check(rNoTol.candidate_count == 0 || std::strcmp(rNoTol.candidates[0].text, "這") != 0,
          "V1.1 Track R: FK_FLAG_NO_ORDER_TOLERANCE disables reordering for k54");

    // Track R vs toneless multi-syllable phrases (2-5 syllables): typing ㄨㄛ + ㄕ (no tone) must
    // prefer 我是 (not 說), commit 我是 on first Space, and keep 說 available as a Top-3 fallback.
    auto checkTonelessBeatsTrackR = [&](const char* keys, const char* expect_reading,
                                        const char* expect_top1, const char* expect_fallback,
                                        const char* label) {
      fk_engine_reset(eng);
      auto r = typeKeys(eng, keys);
      check(r.reading_text && std::strcmp(r.reading_text, expect_reading) == 0,
            (std::string(label) + " reading_text").c_str());
      check(r.candidate_count > 0 && std::strcmp(r.candidates[0].text, expect_top1) == 0,
            (std::string(label) + " Top-1").c_str());
      int fb_idx = findCandidateIndex(r, expect_fallback);
      check(fb_idx >= 1 && fb_idx < 3,
            (std::string(label) + " Track R fallback in Top-3").c_str());
      auto rSpace = sendKey(eng, FK_KEY_SPACE, ' ');
      check(rSpace.committed_len > 0 && std::strcmp(rSpace.committed_text, expect_top1) == 0,
            (std::string(label) + " Space commits Top-1").c_str());
    };
    checkTonelessBeatsTrackR("jig", "ㄨㄛㄕ", "我是", "說", "Track R guard: jig(ㄨㄛㄕ)->我是/說");
    checkTonelessBeatsTrackR("ji2", "ㄨㄛㄉ", "我的", "多", "Track R guard: ji2(ㄨㄛㄉ)->我的/多");
    checkTonelessBeatsTrackR("jie", "ㄨㄛㄍ", "我國", "國", "Track R guard: jie(ㄨㄛㄍ)->我國/國");
    checkTonelessBeatsTrackR("u,v", "ㄧㄝㄒ", "也許", "些", "Track R guard: u,v(ㄧㄝㄒ)->也許/些");
    checkTonelessBeatsTrackR("u0r", "ㄧㄢㄐ", "研究", "間", "Track R guard: u0r(ㄧㄢㄐ)->研究/間");
    checkTonelessBeatsTrackR("05j", "ㄢㄓㄨ", "按住", "專", "Track R guard: 05j(ㄢㄓㄨ)->按住/專");

    // Half-toned typing (omitted tone on leading syllable + explicit tone on trailing syllable):
    // Track R must NEVER hijack 2-symbol medial+vowel + consonant + tone (e.g. ㄨㄛㄕˋ -> 碩/ㄕㄨㄛˋ),
    // and half-toned rescue must surface exact multi-char phrases (我是/我的/也許/你好/按住) at Top-1.
    auto checkHalfTonedPhrase = [&](const char* keys, const char* expect_reading,
                                    const char* expect_top1, uint32_t flags, const char* label) {
      fk_engine_reset(eng);
      auto r = typeKeys(eng, keys, flags);
      check(r.reading_text && std::strcmp(r.reading_text, expect_reading) == 0,
            (std::string(label) + " keeps literal reading_text").c_str());
      check(r.candidate_count > 0 && std::strcmp(r.candidates[0].text, expect_top1) == 0,
            (std::string(label) + " Top-1").c_str());
      auto rSp = sendKey(eng, FK_KEY_SPACE, ' ', flags);
      check(rSp.committed_len > 0 && std::strcmp(rSp.committed_text, expect_top1) == 0,
            (std::string(label) + " Space commits Top-1").c_str());
    };
    const uint32_t kHalfTonedLv2 =
        FK_FLAG_NO_MIXED_ENGLISH | (FK_ZHUYIN_REPAIR_BALANCED << FK_FLAG_REPAIR_LEVEL_SHIFT);
    checkHalfTonedPhrase("jig4", "ㄨㄛㄕˋ", "我是", 0u, "Half-toned: jig4(ㄨㄛㄕˋ)->我是 (not 碩)");
    checkHalfTonedPhrase("jig4", "ㄨㄛㄕˋ", "我是", kHalfTonedLv2,
                         "Half-toned Lv2: jig4(ㄨㄛㄕˋ)->我是 without neighbor swap");
    checkHalfTonedPhrase("ji2k7", "ㄨㄛㄉㄜ˙", "我的", 0u, "Half-toned: ji2k7(ㄨㄛㄉㄜ˙)->我的");
    checkHalfTonedPhrase("u,vm3", "ㄧㄝㄒㄩˇ", "也許", 0u, "Half-toned: u,vm3(ㄧㄝㄒㄩˇ)->也許");
    checkHalfTonedPhrase("sucl3", "ㄋㄧㄏㄠˇ", "你好", 0u, "Half-toned: sucl3(ㄋㄧㄏㄠˇ)->你好");
    // 05j4 (ㄢㄓㄨˋ): ㄢ-ㄓㄨˋ (安住) is itself a valid Tone-1 compound -> keeps literal 安住, not Track R 賺
    checkHalfTonedPhrase("05j4", "ㄢㄓㄨˋ", "安住", 0u, "Half-toned: 05j4(ㄢㄓㄨˋ)->安住 (not Track R 賺)");

    // Strict-tone mode (FK_FLAG_NO_TONELESS_SHORTHAND) must NOT expand omitted tones into 我是,
    // and strict-tone jig + Space must enter Tone-1 ㄕ (NOT prematurely commit 窩ㄕ).
    {
      fk_engine_reset(eng);
      const uint32_t kStrictFlags = FK_FLAG_NO_MIXED_ENGLISH | FK_FLAG_NO_TONELESS_SHORTHAND;
      auto rStrictHalf = typeKeys(eng, "jig4", kStrictFlags);
      check(rStrictHalf.reading_text && std::strcmp(rStrictHalf.reading_text, "ㄨㄛㄕˋ") == 0,
            "Strict-tone jig4 keeps literal reading ㄨㄛㄕˋ (Track R does not hijack to ㄕㄨㄛˋ)");
      check(rStrictHalf.candidate_count == 0 || std::strcmp(rStrictHalf.candidates[0].text, "我是") != 0,
            "Strict-tone jig4 does not run toneless/half-toned expansion");

      fk_engine_reset(eng);
      typeKeys(eng, "jig", kStrictFlags);
      auto rStrictSp = sendKey(eng, FK_KEY_SPACE, ' ', kStrictFlags);
      check(rStrictSp.committed_len == 0u && rStrictSp.syllable_count == 2u,
            "Strict-tone jig + Space inserts Tone-1 ㄕ into grid instead of committing 窩ㄕ");
    }

    // Mid-syllable continuation (jig42 = ㄨㄛㄕˋㄉ) keeps 我是 prefix smoothly without reverting to 窩事ㄉ
    {
      fk_engine_reset(eng);
      auto rMid = typeKeys(eng, "jig42");
      check(rMid.composing_text && std::strcmp(rMid.composing_text, "我是ㄉ") == 0,
            "Half-toned mid-syllable: jig42(ㄨㄛㄕˋㄉ) preserves 我是ㄉ preview");
    }

    // 3-syllable & 4-syllable half-toned phrases (ReadingGrid branch with n >= 3)
    {
      fk_engine_reset(eng);
      auto r3Half = typeKeys(eng, "sucl32k7");  // ㄋㄧㄏㄠˇㄉㄜ˙ (track_a_broken_ + n=3)
      check(r3Half.candidate_count > 0 && std::strcmp(r3Half.candidates[0].text, "你好的") == 0,
            "Half-toned 3-syl: sucl32k7(ㄋㄧㄏㄠˇㄉㄜ˙) -> Top-1 == 你好的");

      fk_engine_reset(eng);
      typeKeys(eng, "jig4w96j0");  // ㄨㄛㄕˋㄊㄞˊㄨㄢ
      auto r4Half = sendKey(eng, FK_KEY_SPACE, ' ');  // Tone-1 ㄨㄢ -> 我是台灣
      check(r4Half.candidate_count > 0 && std::strcmp(r4Half.candidates[0].text, "我是台灣") == 0,
            "Half-toned 4-syl: jig4w96j0<Space>(ㄨㄛㄕˋㄊㄞˊㄨㄢ) -> Top-1 == 我是台灣");
    }

    // Impossible consonant+tone after medial+vowel (ji24 = ㄨㄛㄉˋ): fires alert & keeps literal Top-1,
    // while keeping Track R (墮) as candidate #2 (never contradicting alert with Track R Top-1).
    {
      fk_engine_reset(eng);
      auto rBad = typeKeys(eng, "ji24", FK_FLAG_NO_MIXED_ENGLISH);
      check(rBad.invalid_syllable_alert == 1u,
            "Half-toned guard: ji24(ㄨㄛㄉˋ) fires invalid_syllable_alert");
      check(rBad.candidate_count >= 2u &&
                std::strcmp(rBad.candidates[0].text, "ㄨㄛㄉˋ") == 0 &&
                std::strcmp(rBad.candidates[1].text, "墮") == 0,
            "Half-toned guard: ji24 keeps literal ㄨㄛㄉˋ at #1 and Track R 墮 at #2");
    }

    // 3-syllable toneless phrase vs Track R consonant reversal
    {
      fk_engine_reset(eng);
      auto r3 = typeKeys(eng, "-ji2k");  // ㄦㄨㄛㄉㄜ -> 而我的
      check(r3.reading_text && std::strcmp(r3.reading_text, "ㄦㄨㄛㄉㄜ") == 0,
            "Track R guard 3-syl: -ji2k reading_text == ㄦㄨㄛㄉㄜ");
      check(r3.candidate_count > 0 && std::strcmp(r3.candidates[0].text, "而我的") == 0,
            "Track R guard 3-syl: -ji2k Top-1 == 而我的");
      auto r3Space = sendKey(eng, FK_KEY_SPACE, ' ');
      check(r3Space.committed_len > 0 && std::strcmp(r3Space.committed_text, "而我的") == 0,
            "Track R guard 3-syl: -ji2k Space commits 而我的");
    }

    // Tone-1 Spacebar non-regression: narrow Track R suppression exemption MUST NOT break normal Tone-1 typing
    {
      fk_engine_reset(eng);
      typeKeys(eng, "rupwu0");  // 今天 (auto-committed ㄐㄧㄣ + uncommitted ㄊㄧㄢ)
      auto rSp = sendKey(eng, FK_KEY_SPACE, ' ');
      check(rSp.committed_len == 0u,
            "Tone-1 Space non-regression: rupwu0 + Space does not commit");
      auto rCont = typeKeys(eng, "wu0 fu4");
      check(rCont.candidate_count > 0 && std::strcmp(rCont.candidates[0].text, "今天天氣") == 0,
            "Tone-1 Space non-regression: rupwu0<Space>wu0 fu4 -> 今天天氣");

      fk_engine_reset(eng);
      auto rSd = typeKeys(eng, "g/20");  // ㄕㄥㄉㄢ -> 聖誕 (strong_toneless_b2, no Track R)
      check(rSd.candidate_count > 0 && std::strcmp(rSd.candidates[0].text, "聖誕") == 0,
            "Tone-1 Space non-regression: g/20(ㄕㄥㄉㄢ) Top-1 == 聖誕");
      auto rSdSp = sendKey(eng, FK_KEY_SPACE, ' ');
      check(rSdSp.committed_len == 0u,
            "Tone-1 Space non-regression: g/20(ㄕㄥㄉㄢ) + Space keeps Tone-1 ㄉㄢ (does not commit 聖誕)");
    }

    // Mixed-English arbitration lock (default flags = 0, mixed-English enabled):
    // low-frequency exact words yield to strong verified toneless Chinese; high-frequency exact words lead.
    {
      fk_engine_reset(eng);
      auto rCob = typeKeys(eng, "cob");
      check(rCob.candidate_count > 0 && std::strcmp(rCob.candidates[0].text, "黑人") == 0,
            "Mixed-EN arbitration: cob -> Top-1 == 黑人");
      int cob_idx = findCandidateIndex(rCob, "cob");
      check(cob_idx >= 1 && cob_idx < 3,
            "Mixed-EN arbitration: cob kept in Top-3");

      fk_engine_reset(eng);
      auto rJob = typeKeys(eng, "job");
      check(rJob.candidate_count > 0 && std::strcmp(rJob.candidates[0].text, "job") == 0,
            "Mixed-EN arbitration: job -> Top-1 == job");
    }

    // Regression checks: normal connected typing & shorthand stay untouched
    fk_engine_reset(eng);
    auto rZhiDao = typeKeys(eng, "52l4");
    check(rZhiDao.candidate_count > 0 && std::strcmp(rZhiDao.candidates[0].text, "知道") == 0,
          "V1.1 regression: 52l4(ㄓㄉㄠˋ) -> Top-1 == 知道");
    fk_engine_reset(eng);
    auto rYiDing = typeKeys(eng, "u2u/4");
    check(rYiDing.candidate_count > 0 && std::strcmp(rYiDing.candidates[0].text, "一定") == 0,
          "V1.1 regression: u2u/4(ㄧㄉㄧㄥˋ) -> Top-1 == 一定");
    fk_engine_reset(eng);
    auto rSh = typeKeys(eng, "sg1g");
    int idxNiShiBuShi = findCandidateIndex(rSh, "你是不是");
    check(idxNiShiBuShi >= 0 && idxNiShiBuShi < 3,
          "V1.1 regression: sg1g(ㄋㄕㄅㄕ) -> Top-3 contains 你是不是");

    // 12b. Interactive Segment Editing (ReadingGrid cursor + local override)
    {
      char drain_buf[256];
      while (fk_engine_pop_learned_event(eng, drain_buf, sizeof(drain_buf)) > 0) {}
    }
    fk_engine_set_user_db_mode(eng, 2u);
    fk_engine_reset(eng);
    auto rSent = typeKeys(eng, "rup wu0 wu0 fu45p cl3");  // 今天天氣真好 (6 syls)
    check(rSent.syllable_count == 6u, "V1.1 Segment: 今天天氣真好 syllable_count == 6");
    check(rSent.segmented_reading_text && std::strchr(rSent.segmented_reading_text, '|') != nullptr,
          "V1.1 Segment: segmented_reading_text contains '|'");

    auto rJump0 = sendKey(eng, FK_KEY_MOVE_CURSOR, 0x100u + 0u);
    int idxJin = findCandidateIndex(rJump0, "金");
    check(rJump0.segment_edit_active == 1u && rJump0.active_syllable_cursor == 0u,
          "V1.1 Segment: jump to cursor 0 activates segment edit");
    check(rJump0.candidate_count > 0 && rJump0.candidates[0].is_full_sentence == 1u,
          "V1.1 Segment: candidates[0] is full-sentence confirm item");
    check(idxJin > 0 && rJump0.candidates[idxJin].is_full_sentence == 0u,
          "V1.1 Segment: local candidate 金 exists with is_full_sentence == 0");

    auto rPickJin = sendKey(eng, FK_KEY_SELECT_CANDIDATE, static_cast<uint32_t>(idxJin));
    check(rPickJin.committed_len == 0u &&
              rPickJin.composing_text && std::strcmp(rPickJin.composing_text, "金天天氣真好") == 0,
          "V1.1 Segment: selecting 金 overrides segment 0 without committing -> 金天天氣真好");
    check(rPickJin.active_syllable_cursor == 1u,
          "V1.1 Segment: selecting 金 advances cursor to syllable 1");

    auto rJump4 = sendKey(eng, FK_KEY_MOVE_CURSOR, 0x100u + 4u);
    int idxZhen = findCandidateIndex(rJump4, "珍");
    check(idxZhen > 0 && rJump4.candidates[idxZhen].is_full_sentence == 0u,
          "V1.1 Segment: jump to cursor 4 finds local candidate 珍");

    auto rPickZhen = sendKey(eng, FK_KEY_SELECT_CANDIDATE, static_cast<uint32_t>(idxZhen));
    check(rPickZhen.committed_len == 0u &&
              rPickZhen.composing_text && std::strcmp(rPickZhen.composing_text, "金天天氣珍好") == 0,
          "V1.1 Segment: selecting 珍 updates composing_text -> 金天天氣珍好");

    auto rCommitSeg = sendKey(eng, FK_KEY_ENTER);
    check(rCommitSeg.committed_len > 0u && std::strcmp(rCommitSeg.committed_text, "金天天氣珍好") == 0,
          "V1.1 Segment: Enter commits final edited sentence 金天天氣珍好");
    {
      char ev_buf[256];
      bool saw_jin = false;
      bool saw_zhen = false;
      while (fk_engine_pop_learned_event(eng, ev_buf, sizeof(ev_buf)) > 0) {
        if (std::strstr(ev_buf, "zh\x1f" "ㄐㄧㄣ\x1f" "金") != nullptr) saw_jin = true;
        if (std::strstr(ev_buf, "zh\x1f" "ㄓㄣ\x1f" "珍") != nullptr) saw_zhen = true;
      }
      check(saw_jin && saw_zhen,
            "V1.1 Segment: Enter emits learned boost events for overridden segments 金 & 珍");
    }

    // 12c. Context-Aware First-Symbol Association (prev2/prev1 + ctx2/ctx1 + AssociatedPhrasesV2)
    fk_engine_reset(eng);
    const char* kTaipei = "台北";
    fk_engine_set_preceding_context(eng, kTaipei, std::strlen(kTaipei));
    auto rCtxH = sendChar(eng, 'c');  // ㄏ after "台北"
    int idxTrain = findCandidateIndex(rCtxH, "火車站");
    check(idxTrain >= 0 && idxTrain < 3 &&
              rCtxH.candidates[idxTrain].source == FK_CAND_CONTEXT_ASSOC,
          "V1.1 CtxAssoc: preceding 台北 + 1st key ㄏ surfaces 火車站 in Top-3");
    check(hasCandidate(rCtxH, "好") || hasCandidate(rCtxH, "很") || hasCandidate(rCtxH, "會"),
          "V1.1 CtxAssoc: single-symbol fallback chars remain present after ctx assocs");

    auto rCtxHao = sendChar(eng, 'l');  // ㄏㄠ exits context assoc cleanly
    check(rCtxHao.candidate_count > 0 && std::strcmp(rCtxHao.candidates[0].text, "好") == 0,
          "V1.1 CtxAssoc: 2nd key ㄠ exits ctx assoc cleanly -> Top-1 == 好");

    // Personal ctx2 habit boost
    fk_engine_reset(eng);
    fk_engine_import_user_boost(eng, "ctx2", "台北\x1fㄐ", "捷運", 2u);
    fk_engine_set_preceding_context(eng, kTaipei, std::strlen(kTaipei));
    auto rCtxJ = sendChar(eng, 'r');  // ㄐ
    check(rCtxJ.candidate_count > 0 && std::strcmp(rCtxJ.candidates[0].text, "捷運") == 0 &&
              rCtxJ.candidates[0].source == FK_CAND_CONTEXT_ASSOC,
          "V1.1 CtxAssoc: personal ctx2 boost puts 捷運 at Top-1 for 台北 + ㄐ");

    // Armor mode strict isolation: NO context read & NO learning write
    fk_engine_reset(eng);
    {
      char drain_buf[256];
      while (fk_engine_pop_learned_event(eng, drain_buf, sizeof(drain_buf)) > 0) {}
    }
    fk_engine_set_armor_mode(eng, 1);
    fk_engine_set_preceding_context(eng, kTaipei, std::strlen(kTaipei));
    auto rArmorJ = sendChar(eng, 'r');
    check(rArmorJ.candidate_count > 0 && std::strcmp(rArmorJ.candidates[0].text, "捷運") != 0,
          "V1.1 CtxAssoc: armor mode disables ctx2 habit association");
    typeKeys(eng, "u,6mp4");  // 捷運
    sendKey(eng, FK_KEY_ENTER);
    {
      char ev_buf[256];
      check(fk_engine_pop_learned_event(eng, ev_buf, sizeof(ev_buf)) == 0,
            "V1.1 CtxAssoc: armor mode emits 0 learned events");
    }
    fk_engine_set_armor_mode(eng, 0);

    // 12d. Batch 6 Hardening Regressions (P0 #1, P0 #4, P1 #5, P1 #6)
    // (1) P0 #4: Editing the last segment MUST NOT be overwritten by prior full-sentence user_db boost.
    fk_engine_reset(eng);
    typeKeys(eng, "rup wu0 wu0 fu4");  // 今天天氣
    sendKey(eng, FK_KEY_ENTER);        // records ("zh", "rup wu0 wu0 fu4", "今天天氣")
    fk_engine_reset(eng);
    typeKeys(eng, "rup wu0 wu0 fu4");  // 今天天氣 again
    auto rJumpLast = sendKey(eng, FK_KEY_MOVE_CURSOR, 0x100u + 3u);
    int idxQiAlt = findCandidateIndex(rJumpLast, "汽");
    check(idxQiAlt > 0 && rJumpLast.candidates[idxQiAlt].is_full_sentence == 0u,
          "Batch 6 P0#4: cursor at last syllable exposes 汽");
    if (idxQiAlt > 0) {
      auto rPickQiAlt = sendKey(eng, FK_KEY_SELECT_CANDIDATE, static_cast<uint32_t>(idxQiAlt));
      check(rPickQiAlt.segment_edit_active == 0u &&
                rPickQiAlt.composing_text && std::strcmp(rPickQiAlt.composing_text, "今天天汽") == 0,
            "Batch 6 P0#4: editing last segment keeps 今天天汽 despite prior 今天天氣 boost");
    }

    // (2) P1 #6: Backspace splitting last syllable during segment edit exits segment edit cleanly.
    fk_engine_reset(eng);
    typeKeys(eng, "rup wu0 wu0 fu45p cl3");  // 今天天氣真好
    sendKey(eng, FK_KEY_MOVE_CURSOR, 0x100u + 0u);
    auto rBsSeg = sendKey(eng, FK_KEY_BACKSPACE);  // removes tone ˇ from 好 -> ㄏㄠ remains in reading_buf_
    check(rBsSeg.segment_edit_active == 0u,
          "Batch 6 P1#6: backspace into partial syllable exits segment_edit_active");
    check(rBsSeg.reading_text && std::strstr(rBsSeg.reading_text, "ㄏㄠ") != nullptr,
          "Batch 6 P1#6: unfinished ㄏㄠ remains in reading_text");

    // (3) P1 #5: Selecting FK_CAND_CONTEXT_ASSOC candidate MUST NOT pollute global "zh" single-key boost.
    fk_engine_reset(eng);
    {
      char drain_buf[256];
      while (fk_engine_pop_learned_event(eng, drain_buf, sizeof(drain_buf)) > 0) {}
    }
    fk_engine_set_preceding_context(eng, kTaipei, std::strlen(kTaipei));
    auto rCtxPick = sendChar(eng, 'c');  // ㄏ after 台北
    int idxTrain2 = findCandidateIndex(rCtxPick, "火車站");
    check(idxTrain2 >= 0 && rCtxPick.candidates[idxTrain2].source == FK_CAND_CONTEXT_ASSOC,
          "Batch 6 P1#5: 火車站 available as FK_CAND_CONTEXT_ASSOC");
    if (idxTrain2 >= 0) {
      sendKey(eng, FK_KEY_SELECT_CANDIDATE, static_cast<uint32_t>(idxTrain2));
      char ev_buf[256];
      bool saw_global_zh_c = false;
      bool saw_ctx2 = false;
      while (fk_engine_pop_learned_event(eng, ev_buf, sizeof(ev_buf)) > 0) {
        if (std::strstr(ev_buf, "zh\x1f" "c\x1f" "火車站") != nullptr) saw_global_zh_c = true;
        if (std::strstr(ev_buf, "ctx2\x1f" "台北\x1f" "ㄏ\x1f" "火車站") != nullptr) saw_ctx2 = true;
      }
      check(!saw_global_zh_c && saw_ctx2,
            "Batch 6 P1#5: selecting ctx assoc records ctx2 without polluting global zh single-key boost");
    }

    // (4) P0 #1: InMemoryUserDb eviction (> 4096 entries) MUST rebuild ctx1/ctx2 index with rfind('\x1f').
    fk_engine_reset(eng);
    fk_engine_import_user_boost(eng, "ctx2", "新竹\x1fㄎ", "科學園區", 5u);
    for (int i = 0; i < 4200; ++i) {
      std::string dummy_key = "k" + std::to_string(i);
      fk_engine_import_user_boost(eng, "zh", dummy_key.c_str(), "測", 1u);
    }
    const char* kHsinchu = "新竹";
    fk_engine_set_preceding_context(eng, kHsinchu, std::strlen(kHsinchu));
    auto rAfterEvict = sendChar(eng, 'd');  // ㄎ
    check(rAfterEvict.candidate_count > 0 &&
              std::strcmp(rAfterEvict.candidates[0].text, "科學園區") == 0 &&
              rAfterEvict.candidates[0].source == FK_CAND_CONTEXT_ASSOC,
          "Batch 6 P0#1: ctx2 index survives >4096 eviction rebuild cleanly");
  }

  // 13. Phase 2A Upgrades: Numeric+Classifier Context, TopicPack (kind=4), DictPatch (kind=5), Style & N-Best
  {
    // 13a. Numeric + classifier context scoring
    fk_engine_reset(eng);
    fk_engine_set_preceding_context(eng, "216", 3);
    auto rXiang = typeKeys(eng, "vu;4");  // ㄒㄧㄤˋ after "216" -> 巷
    check(rXiang.candidate_count > 0 && std::strcmp(rXiang.candidates[0].text, "巷") == 0,
          "Phase 2A Numeric: 216 + ㄒㄧㄤˋ -> Top-1 == 巷");

    fk_engine_reset(eng);
    const char* kGong3 = "共3";
    fk_engine_set_preceding_context(eng, kGong3, std::strlen(kGong3));
    auto rXiangItem = typeKeys(eng, "vu;4");  // ㄒㄧㄤˋ after "共3" -> 項
    check(rXiangItem.candidate_count > 0 && std::strcmp(rXiangItem.candidates[0].text, "項") == 0,
          "Phase 2A Numeric: 共3 + ㄒㄧㄤˋ -> Top-1 == 項");

    fk_engine_reset(eng);
    fk_engine_set_preceding_context(eng, "3", 1);
    auto rScoreBi = typeKeys(eng, "1u3");  // ㄅㄧˇ after single digit "3" -> 比
    check(rScoreBi.candidate_count > 0 && std::strcmp(rScoreBi.candidates[0].text, "比") == 0,
          "Phase 2A Numeric: 3 + ㄅㄧˇ -> Top-1 == 比");

    fk_engine_reset(eng);
    const char* kGong5 = "共5";
    fk_engine_set_preceding_context(eng, kGong5, std::strlen(kGong5));
    auto rCountBi = typeKeys(eng, "1u3");  // ㄅㄧˇ after "共5" -> 筆
    check(rCountBi.candidate_count > 0 && std::strcmp(rCountBi.candidates[0].text, "筆") == 0,
          "Phase 2A Numeric: 共5 + ㄅㄧˇ -> Top-1 == 筆");

    fk_engine_reset(eng);
    const char* kDi2 = "第2";
    fk_engine_set_preceding_context(eng, kDi2, std::strlen(kDi2));
    auto rBan = typeKeys(eng, "103");  // ㄅㄢˇ after "第2" -> 版
    check(rBan.candidate_count > 0 && std::strcmp(rBan.candidates[0].text, "版") == 0,
          "Phase 2A Numeric: 第2 + ㄅㄢˇ -> Top-1 == 版");

    // Armor mode MUST suppress numeric context reading
    fk_engine_reset(eng);
    fk_engine_set_armor_mode(eng, 1);
    fk_engine_set_preceding_context(eng, "216", 3);
    auto rArmorXiang = typeKeys(eng, "vu;4");
    check(rArmorXiang.candidate_count > 0 && std::strcmp(rArmorXiang.candidates[0].text, "巷") != 0,
          "Phase 2A Numeric: armor mode disables numeric classifier boost");
    fk_engine_set_armor_mode(eng, 0);

    // Helper to write a valid FKDICT01 overlay file in /tmp for TopicPack / DictPatch tests
    auto writeOverlayFile = [](const char* path, uint32_t kind,
                               const std::vector<std::tuple<std::string, std::string, int16_t, uint8_t, uint8_t>>& items) {
      std::string pool;
      std::vector<keyboard_wander::OverlayEntry> rows;
      for (const auto& [reading, text, delta_x100, action, style_mask] : items) {
        keyboard_wander::OverlayEntry e{};
        e.key_hash = keyboard_wander::fnv1a64(reading.data(), reading.size());
        e.text_off = static_cast<uint32_t>(pool.size());
        e.text_len = static_cast<uint16_t>(text.size());
        e.score_delta_x100 = delta_x100;
        e.action = action;
        e.style_mask = style_mask;
        e.flags = 0;
        pool.append(text);
        rows.push_back(e);
      }
      std::sort(rows.begin(), rows.end(), [](const auto& a, const auto& b) {
        return a.key_hash < b.key_hash;
      });
      uint32_t table0_off = 64u;
      uint32_t raw_end = table0_off + static_cast<uint32_t>(rows.size() * sizeof(keyboard_wander::OverlayEntry));
      uint32_t strpool_off = (raw_end + 63u) & ~63u;
      keyboard_wander::FkDictHeader hdr{};
      std::memcpy(hdr.magic, keyboard_wander::kFkDictMagic, 8);
      hdr.format_version = keyboard_wander::kFkDictFormatVersion;
      hdr.min_abi_version = 3u;
      hdr.kind = kind;
      hdr.table0_offset = table0_off;
      hdr.table0_count = static_cast<uint32_t>(rows.size());
      hdr.strpool_offset = strpool_off;
      hdr.strpool_size = static_cast<uint32_t>(pool.size());

      std::ofstream out(path, std::ios::binary);
      out.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
      out.write(reinterpret_cast<const char*>(rows.data()),
                static_cast<std::streamsize>(rows.size() * sizeof(keyboard_wander::OverlayEntry)));
      std::vector<char> pad(strpool_off - raw_end, 0);
      if (!pad.empty()) out.write(pad.data(), static_cast<std::streamsize>(pad.size()));
      out.write(pool.data(), static_cast<std::streamsize>(pool.size()));
    };

    const char* kTopicPath = "/tmp/fk_test_topic_pack.fkdict";
    const char* kPatchPath = "/tmp/fk_test_dictpatch.fkdict";
    writeOverlayFile(kTopicPath, keyboard_wander::kFkDictKindTopicPack, {
        {"ㄐㄧˋ-ㄌㄨˋ", "會議紀錄", 900, keyboard_wander::kOverlayActionProtectTop1, 2u},  // formal only
        {"ㄐㄧㄣ-ㄊㄧㄢ", "金天", 900, keyboard_wander::kOverlayActionProtectTop1, 1u},     // chat only
    });
    writeOverlayFile(kPatchPath, keyboard_wander::kFkDictKindDictPatch, {
        {"ㄐㄧㄣ-ㄊㄧㄢ", "今天", 0, keyboard_wander::kOverlayActionBlock, 0u},
        {"ㄐㄧㄣ-ㄊㄧㄢ", "筋天", 900, keyboard_wander::kOverlayActionProtectTop1, 0u},
    });

    // 13b. TopicPack mount, style filtering & unmount
    fk_asset_ref_t topic_ref{kTopicPath, -1, 0, 0};
    check(fk_engine_mount_pack(eng, "test_pack", &topic_ref, 10, 100) == FK_OK,
          "Phase 2A TopicPack: mount kind=4 returns FK_OK");
    fk_engine_set_style_profile(eng, FK_STYLE_CHAT);
    fk_engine_reset(eng);
    auto rChatPack = typeKeys(eng, "rup wu0");  // ㄐㄧㄣㄊㄧㄢ
    check(rChatPack.candidate_count > 0 && std::strcmp(rChatPack.candidates[0].text, "金天") == 0,
          "Phase 2A TopicPack: FK_STYLE_CHAT promotes chat-only entry 金天 to Top-1");
    fk_engine_set_style_profile(eng, FK_STYLE_FORMAL);
    fk_engine_reset(eng);
    auto rFormalPack = typeKeys(eng, "rup wu0");
    check(rFormalPack.candidate_count > 0 && std::strcmp(rFormalPack.candidates[0].text, "今天") == 0,
          "Phase 2A TopicPack: FK_STYLE_FORMAL skips chat-only entry 金天");

    // 13c. DictPatch block + protect + clear
    fk_asset_ref_t patch_ref{kPatchPath, -1, 0, 0};
    check(fk_engine_apply_dictpatch(eng, &patch_ref) == FK_OK,
          "Phase 2A DictPatch: apply kind=5 returns FK_OK");
    fk_engine_reset(eng);
    auto rPatched = typeKeys(eng, "rup wu0");
    check(rPatched.candidate_count > 0 && std::strcmp(rPatched.candidates[0].text, "筋天") == 0,
          "Phase 2A DictPatch: protects 筋天 at Top-1");
    check(!hasCandidate(rPatched, "今天"),
          "Phase 2A DictPatch: blocks 今天 from candidates");

    // 13d. Get N-Best & metrics telemetry
    fk_nbest_entry_t nbest[4] = {};
    uint32_t nb_count = 0;
    check(fk_engine_get_nbest(eng, 4u, nbest, &nb_count) == FK_OK && nb_count >= 1u &&
              std::strcmp(nbest[0].text, "筋天") == 0,
          "Phase 2A N-Best: returns top ranked candidates for :offline_ai reranking");

    fk_metrics_t m3{};
    m3.struct_size = sizeof(m3);
    check(fk_engine_get_metrics(eng, &m3) == FK_OK &&
              m3.active_packs_count == 1u && m3.dictpatch_loaded == 1u &&
              m3.style_profile == static_cast<uint32_t>(FK_STYLE_FORMAL),
          "Phase 2A Metrics: reports active_packs=1, dictpatch=1, style=FORMAL");

    fk_engine_clear_dictpatch(eng);
    check(fk_engine_unmount_pack(eng, "test_pack") == FK_OK,
          "Phase 2A TopicPack: unmount returns FK_OK");
    fk_engine_set_style_profile(eng, FK_STYLE_BALANCED);
    std::remove(kTopicPath);
    std::remove(kPatchPath);
  }

  // 14. Phase 2B Upgrades: Zero-Copy NgramTable (kind=6) Bigram Lattice DP & Style Switching
  {
    const char* kNgramPath = "/tmp/fk_test_ngram.fkdict";
    {
      std::vector<keyboard_wander::NgramEdge> edges;
      auto pushEdge = [&](const char* prev, const char* cur, int16_t chat_q, int16_t formal_q) {
        keyboard_wander::NgramEdge e{};
        e.prev_hash = keyboard_wander::fnv1a64(prev, std::strlen(prev));
        e.cur_hash = keyboard_wander::fnv1a64(cur, std::strlen(cur));
        e.chat_x100 = chat_q;
        e.formal_x100 = formal_q;
        e.flags = 0;
        edges.push_back(e);
      };
      // Under FORMAL style, prefer 權利 after 基本; under CHAT style, prefer 權力 after 基本.
      pushEdge("基本", "權利", -300, 600);
      pushEdge("基本", "權力", 600, -300);
      // Cross-boundary preceding_prev1_ test: "先" + "在" vs "再"
      pushEdge("先", "再", 500, 500);
      std::sort(edges.begin(), edges.end(), [](const auto& a, const auto& b) {
        if (a.prev_hash != b.prev_hash) return a.prev_hash < b.prev_hash;
        return a.cur_hash < b.cur_hash;
      });
      keyboard_wander::FkDictHeader hdr{};
      std::memcpy(hdr.magic, keyboard_wander::kFkDictMagic, 8);
      hdr.format_version = keyboard_wander::kFkDictFormatVersion;
      hdr.min_abi_version = 4u;
      hdr.kind = keyboard_wander::kFkDictKindNgram;
      hdr.table0_offset = 64u;
      hdr.table0_count = static_cast<uint32_t>(edges.size());
      hdr.strpool_offset = 64u + static_cast<uint32_t>(edges.size() * sizeof(keyboard_wander::NgramEdge));
      hdr.strpool_size = 0u;
      std::ofstream out(kNgramPath, std::ios::binary);
      out.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
      out.write(reinterpret_cast<const char*>(edges.data()),
                static_cast<std::streamsize>(edges.size() * sizeof(keyboard_wander::NgramEdge)));
    }

    fk_asset_ref_t ng_ref{kNgramPath, -1, 0, 0};
    check(fk_engine_load_ngram_table(eng, &ng_ref) == FK_OK,
          "Phase 2B Ngram: load kind=6 returns FK_OK");

    fk_metrics_t m4{};
    m4.struct_size = sizeof(m4);
    check(fk_engine_get_metrics(eng, &m4) == FK_OK && m4.ngram_loaded == 1u,
          "Phase 2B Ngram: metrics reports ngram_loaded == 1");

    fk_engine_set_style_profile(eng, FK_STYLE_FORMAL);
    fk_engine_reset(eng);
    auto rFormalNg = typeKeys(eng, "ru 1p3fm06xu4");  // ㄐㄧㄅㄣˇㄑㄩㄢˊㄌㄧˋ -> 基本權利
    check(rFormalNg.candidate_count > 0 && std::strcmp(rFormalNg.candidates[0].text, "基本權利") == 0,
          "Phase 2B Ngram: FK_STYLE_FORMAL selects 基本權利 via bigram DP");

    fk_engine_set_style_profile(eng, FK_STYLE_CHAT);
    fk_engine_reset(eng);
    auto rChatNg = typeKeys(eng, "ru 1p3fm06xu4");  // ㄐㄧㄅㄣˇㄑㄩㄢˊㄌㄧˋ -> 基本權力
    check(rChatNg.candidate_count > 0 && std::strcmp(rChatNg.candidates[0].text, "基本權力") == 0,
          "Phase 2B Ngram: FK_STYLE_CHAT selects 基本權力 via bigram DP");

    fk_metrics_t m4b{};
    m4b.struct_size = sizeof(m4b);
    check(fk_engine_get_metrics(eng, &m4b) == FK_OK && m4b.ngram_hit_rate_permille > 0u,
          "Phase 3C Ngram: ngram_hit_rate_permille > 0 after bigram DP");

    // 2D spatial neighbor-key fallback (FK_FLAG_HAS_COORDS): "gello" with 'g' touch drifted
    // strongly right toward 'h' (0.56 vs g=0.50, h=0.60) must rank "hello" Top-1.
    fk_engine_reset(eng);
    const char* gello = "gello";
    fk_response_t rSp{};
    for (size_t i = 0; gello[i] != '\0'; ++i) {
      fk_key_event_t ev{};
      ev.struct_size = sizeof(ev);
      ev.event_type = FK_KEY_CHAR;
      ev.keycode = static_cast<uint32_t>(gello[i]);
      ev.flags = FK_FLAG_ENGLISH_MODE | ((i == 0u) ? FK_FLAG_HAS_COORDS : 0u);
      if (i == 0u) {
        ev.norm_x = 0.56f;  // between g(0.50) and h(0.60), closer to h
        ev.norm_y = 0.50f;
      }
      fk_engine_process_key(eng, &ev, &rSp);
    }
    check(rSp.candidate_count > 0 && std::strcmp(rSp.candidates[0].text, "hello") == 0,
          "Phase 3C Spatial: off-center 'g' toward 'h' rescues 'gello' -> 'hello' Top-1");

    // Exact English word must NEVER be hijacked by spatial coordinates
    fk_engine_reset(eng);
    const char* jello = "jello";
    fk_response_t rExact{};
    for (size_t i = 0; jello[i] != '\0'; ++i) {
      fk_key_event_t ev{};
      ev.struct_size = sizeof(ev);
      ev.event_type = FK_KEY_CHAR;
      ev.keycode = static_cast<uint32_t>(jello[i]);
      ev.flags = FK_FLAG_ENGLISH_MODE | ((i == 0u) ? FK_FLAG_HAS_COORDS : 0u);
      if (i == 0u) {
        ev.norm_x = 0.64f;
        ev.norm_y = 0.50f;
      }
      fk_engine_process_key(eng, &ev, &rExact);
    }
    check(rExact.candidate_count > 0 && std::strcmp(rExact.candidates[0].text, "jello") == 0,
          "Phase 3C Spatial: exact word 'jello' stays Top-1");

    // Cross-boundary preceding_prev1_ test must NOT fire in Armor Mode
    fk_engine_reset(eng);
    fk_engine_set_armor_mode(eng, 1);
    const char* kXian = "先";
    fk_engine_set_preceding_context(eng, kXian, std::strlen(kXian));
    auto rArmorNg = typeKeys(eng, "y94ru04");  // ㄗㄞˋㄐㄧㄢˋ
    check(rArmorNg.candidate_count > 0, "Phase 2B Ngram: armor mode decodes safely without context");
    fk_engine_set_armor_mode(eng, 0);

    fk_engine_clear_ngram_table(eng);
    fk_engine_set_style_profile(eng, FK_STYLE_BALANCED);
    std::remove(kNgramPath);

    // Review fixes: malformed unaligned Ngram offset (65) must be rejected cleanly
    {
      const char* kBadNg = "/tmp/fk_test_bad_ngram.fkdict";
      keyboard_wander::FkDictHeader hdr{};
      std::memcpy(hdr.magic, keyboard_wander::kFkDictMagic, 8);
      hdr.format_version = keyboard_wander::kFkDictFormatVersion;
      hdr.min_abi_version = 4u;
      hdr.kind = keyboard_wander::kFkDictKindNgram;
      hdr.table0_offset = 65u;
      hdr.table0_count = 1u;
      hdr.strpool_offset = 89u;
      hdr.strpool_size = 0u;
      std::vector<uint8_t> buf(96u, 0u);
      std::memcpy(buf.data(), &hdr, sizeof(hdr));
      std::ofstream out(kBadNg, std::ios::binary);
      out.write(reinterpret_cast<const char*>(buf.data()), static_cast<std::streamsize>(buf.size()));
      out.close();
      fk_asset_ref_t bad_ref{kBadNg, -1, 0, 0};
      check(fk_engine_load_ngram_table(eng, &bad_ref) != FK_OK,
            "Review H1: unaligned Ngram table0_offset=65 rejected");
      std::remove(kBadNg);
    }

    // Review fix M4: DictPatch negative score_delta must demote Top-1 below Top-2
    {
      const char* kDemotePath = "/tmp/fk_test_demote.fkdict";
      std::string s_today = "今天";
      std::string s_jintian = "金天";
      uint64_t h_key = keyboard_wander::fnv1a64("ㄐㄧㄣ-ㄊㄧㄢ", std::strlen("ㄐㄧㄣ-ㄊㄧㄢ"));
      std::vector<keyboard_wander::OverlayEntry> rows;
      rows.push_back(keyboard_wander::OverlayEntry{
          h_key, 0u, static_cast<uint16_t>(s_today.size()), -5000,
          keyboard_wander::kOverlayActionBoostOrAdd, 0u, 0u});
      rows.push_back(keyboard_wander::OverlayEntry{
          h_key, static_cast<uint32_t>(s_today.size()), static_cast<uint16_t>(s_jintian.size()), 0,
          keyboard_wander::kOverlayActionBoostOrAdd, 0u, 0u});
      rows.push_back(keyboard_wander::OverlayEntry{
          h_key + 1ull, static_cast<uint32_t>(s_today.size()), static_cast<uint16_t>(s_jintian.size()), 0,
          keyboard_wander::kOverlayActionBoostOrAdd, 0u, 0u});
      // Test odd index (3 entries, 20 bytes each -> index 1 starts at offset 84)
      std::string pool = s_today + s_jintian;
      keyboard_wander::FkDictHeader hdr{};
      std::memcpy(hdr.magic, keyboard_wander::kFkDictMagic, 8);
      hdr.format_version = keyboard_wander::kFkDictFormatVersion;
      hdr.min_abi_version = 3u;
      hdr.kind = keyboard_wander::kFkDictKindDictPatch;
      hdr.table0_offset = 64u;
      hdr.table0_count = static_cast<uint32_t>(rows.size());
      hdr.strpool_offset = 64u + static_cast<uint32_t>(rows.size() * sizeof(keyboard_wander::OverlayEntry));
      hdr.strpool_size = static_cast<uint32_t>(pool.size());
      std::ofstream out(kDemotePath, std::ios::binary);
      out.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
      out.write(reinterpret_cast<const char*>(rows.data()),
                static_cast<std::streamsize>(rows.size() * sizeof(keyboard_wander::OverlayEntry)));
      out.write(pool.data(), static_cast<std::streamsize>(pool.size()));
      out.close();

      fk_asset_ref_t dm_ref{kDemotePath, -1, 0, 0};
      check(fk_engine_apply_dictpatch(eng, &dm_ref) == FK_OK,
            "Review H1/M4: load 3-entry demote DictPatch (odd-index 20B safe)");
      fk_engine_reset(eng);
      auto rDm = typeKeys(eng, "rup wu0");  // ㄐㄧㄣㄊㄧㄢ
      check(rDm.candidate_count > 1 && std::strcmp(rDm.candidates[0].text, "今天") != 0,
            "Review M4: negative score_delta demotes 今天 below Top-1");
      fk_engine_clear_dictpatch(eng);
      std::remove(kDemotePath);
    }

    // Review fix M4b/M4c: protect_top1 must survive user boost reorder AND overlapping TopicPack adds
    {
      const char* kProtPath = "/tmp/fk_test_prot_boost.fkdict";
      const char* kOverlapPath = "/tmp/fk_test_prot_overlap.fkdict";
      auto writeSingleOverlay = [](const char* path, uint32_t kind, const char* key,
                                   const char* phrase, int16_t delta, uint8_t action) {
        std::string p(phrase);
        keyboard_wander::OverlayEntry row{
            keyboard_wander::fnv1a64(key, std::strlen(key)), 0u,
            static_cast<uint16_t>(p.size()), delta, action, 0u, 0u};
        keyboard_wander::FkDictHeader hdr{};
        std::memcpy(hdr.magic, keyboard_wander::kFkDictMagic, 8);
        hdr.format_version = keyboard_wander::kFkDictFormatVersion;
        hdr.min_abi_version = 3u;
        hdr.kind = kind;
        hdr.table0_offset = 64u;
        hdr.table0_count = 1u;
        hdr.strpool_offset = 64u + static_cast<uint32_t>(sizeof(keyboard_wander::OverlayEntry));
        hdr.strpool_size = static_cast<uint32_t>(p.size());
        std::ofstream out(path, std::ios::binary);
        out.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
        out.write(reinterpret_cast<const char*>(&row), sizeof(row));
        out.write(p.data(), static_cast<std::streamsize>(p.size()));
      };

      writeSingleOverlay(kProtPath, keyboard_wander::kFkDictKindTopicPack,
                         "ㄐㄧㄣ-ㄊㄧㄢ", "筋天", 900, keyboard_wander::kOverlayActionProtectTop1);
      writeSingleOverlay(kOverlapPath, keyboard_wander::kFkDictKindTopicPack,
                         "ㄐㄧㄣ-ㄊㄧㄢ", "盡天", 5000, keyboard_wander::kOverlayActionBoostOrAdd);

      fk_asset_ref_t p1{kOverlapPath, -1, 0, 0};
      fk_asset_ref_t p2{kProtPath, -1, 0, 0};
      check(fk_engine_mount_pack(eng, "overlap_add", &p1, 2, 100) == FK_OK,
            "Review M4c: mount overlapping TopicPack add");
      check(fk_engine_mount_pack(eng, "prot_pin", &p2, 1, 100) == FK_OK,
            "Review M4b/M4c: mount protect_top1 TopicPack");

      // Import high user boost on rival 今天 while protected 筋天 has 0 boost
      fk_engine_import_user_boost(eng, "zh", "rup wu0", "今天", 10u);
      fk_engine_reset(eng);
      auto rProt = typeKeys(eng, "rup wu0");  // ㄐㄧㄣㄊㄧㄢ
      check(rProt.candidate_count > 1 && std::strcmp(rProt.candidates[0].text, "筋天") == 0,
            "Review M4b/M4c: protect_top1 survives user boost reorder & overlapping TopicPack add");

      fk_engine_unmount_pack(eng, "prot_pin");
      fk_engine_unmount_pack(eng, "overlap_add");
      fk_engine_remove_user_boost(eng, "zh", "rup wu0", "今天");
      std::remove(kProtPath);
      std::remove(kOverlapPath);
    }

    // Review fix M6: NaN/Inf coords passed directly to processKey never break spatial fallback
    {
      fk_engine_reset(eng);
      const char* w = "gello";
      fk_response_t rNan{};
      for (size_t i = 0; w[i] != '\0'; ++i) {
        fk_key_event_t ev{};
        ev.struct_size = sizeof(ev);
        ev.event_type = FK_KEY_CHAR;
        ev.keycode = static_cast<uint32_t>(w[i]);
        ev.flags = FK_FLAG_ENGLISH_MODE | FK_FLAG_HAS_COORDS;
        ev.norm_x = (i == 0u) ? std::numeric_limits<float>::quiet_NaN()
                              : std::numeric_limits<float>::infinity();
        ev.norm_y = 0.5f;
        fk_engine_process_key(eng, &ev, &rNan);
      }
      check(rNan.candidate_count > 0, "Review M6: NaN/Inf coords safely ignored");
    }
  }

  // 15. Phase 3 Upgrades: Single-Entry Forget (zh + ctx2) & Armor Freeze Guard
  {
    fk_engine_reset(eng);
    fk_engine_import_user_boost(eng, "ctx2", "台中\x1fㄍ", "歌劇院", 5u);
    const char* kTaichung = "台中";
    fk_engine_set_preceding_context(eng, kTaichung, std::strlen(kTaichung));
    auto rBefore = sendChar(eng, 'e');  // ㄍ
    check(rBefore.candidate_count > 0 && std::strcmp(rBefore.candidates[0].text, "歌劇院") == 0,
          "Phase 3 Forget: imported ctx2 boost puts 歌劇院 at Top-1");

    // Armor mode MUST block removeUserBoost
    fk_engine_set_armor_mode(eng, 1);
    fk_engine_remove_user_boost(eng, "ctx2", "台中\x1fㄍ", "歌劇院");
    fk_engine_set_armor_mode(eng, 0);
    fk_engine_reset(eng);
    fk_engine_set_preceding_context(eng, kTaichung, std::strlen(kTaichung));
    auto rArmorKeep = sendChar(eng, 'e');
    check(rArmorKeep.candidate_count > 0 && std::strcmp(rArmorKeep.candidates[0].text, "歌劇院") == 0,
          "Phase 3 Forget: armor mode blocks mutating/removing user boosts");

    check(fk_engine_remove_user_boost(eng, "ctx2", "台中\x1fㄍ", "歌劇院") == FK_OK,
          "Phase 3 Forget: removeUserBoost returns FK_OK");
    fk_engine_reset(eng);
    fk_engine_set_preceding_context(eng, kTaichung, std::strlen(kTaichung));
    auto rAfter = sendChar(eng, 'e');
    check(rAfter.candidate_count == 0 || std::strcmp(rAfter.candidates[0].text, "歌劇院") != 0,
          "Phase 3 Forget: forgotten ctx2 boost no longer surfaces at Top-1");
  }

  // 16. ABI v7: In-memory encrypted-origin user phrases (McBopomofoLM::loadUserPhrases)
  {
    check(fk_abi_version() == 7u, "ABI v7: fk_abi_version() == 7");
    const char kCustomPhrase[] = "鍵漫測詞 ㄐㄧㄢˋ-ㄇㄢˋ-ㄘㄜˋ-ㄘˊ\n";
    // Reject embedded NUL byte
    const char kWithNul[] = {'a', ' ', 'b', '\0', '\n'};
    check(fk_engine_set_user_phrases(eng, kWithNul, sizeof(kWithNul)) == FK_ERR_INVALID_ARG,
          "ABI v7: set_user_phrases rejects embedded NUL");
    // Reject oversized buffer (> 2 MiB)
    std::string huge(2u * 1024u * 1024u + 1u, 'x');
    check(fk_engine_set_user_phrases(eng, huge.data(), huge.size()) == FK_ERR_INVALID_ARG,
          "ABI v7: set_user_phrases rejects > 2 MiB");

    check(fk_engine_set_user_phrases(eng, kCustomPhrase, std::strlen(kCustomPhrase)) == FK_OK,
          "ABI v7: set_user_phrases loads coined phrase");
    // Full sentence: 我用鍵漫測詞打字 (no spaces needed after toned syllables)
    // ㄨㄛˇ(ji3) ㄩㄥˋ(m/4) ㄐㄧㄢˋ(ru04) ㄇㄢˋ(a04) ㄘㄜˋ(hk4) ㄘˊ(h6) ㄉㄚˇ(283) ㄗˋ(y4)
    const std::string kSentKeys = "ji3m/4ru04a04hk4h6283y4";
    fk_engine_reset(eng);
    auto rLoaded = typeKeys(eng, kSentKeys);
    std::printf("  [debug] ABI v7 user phrase sentence top1='%s'\n",
                rLoaded.candidate_count > 0 ? rLoaded.candidates[0].text : "");
    check(rLoaded.candidate_count > 0 &&
              std::string(rLoaded.candidates[0].text).find("鍵漫測詞") != std::string::npos,
          "ABI v7: coined user phrase appears mid-sentence in ReadingGrid decode");

    // Armor mode hides user phrases immediately, and disabling armor restores them
    fk_engine_set_armor_mode(eng, 1);
    fk_engine_reset(eng);
    auto rArmor = typeKeys(eng, kSentKeys);
    check(rArmor.candidate_count == 0 ||
              std::string(rArmor.candidates[0].text).find("鍵漫測詞") == std::string::npos,
          "ABI v7: armor mode hides user phrases");
    fk_engine_set_armor_mode(eng, 0);
    fk_engine_reset(eng);
    auto rRestored = typeKeys(eng, kSentKeys);
    check(rRestored.candidate_count > 0 &&
              std::string(rRestored.candidates[0].text).find("鍵漫測詞") != std::string::npos,
          "ABI v7: disabling armor mode restores user phrases");

    // clear_user_phrases wipes and unbinds user phrases
    fk_engine_clear_user_phrases(eng);
    fk_engine_reset(eng);
    auto rCleared = typeKeys(eng, kSentKeys);
    check(rCleared.candidate_count == 0 ||
              std::string(rCleared.candidates[0].text).find("鍵漫測詞") == std::string::npos,
          "ABI v7: clear_user_phrases removes user phrase from decode");

    // trim_memory(2) clears user phrases cleanly
    check(fk_engine_set_user_phrases(eng, kCustomPhrase, std::strlen(kCustomPhrase)) == FK_OK,
          "ABI v7: reload user phrase before trim_memory(2)");
    fk_engine_trim_memory(eng, 2);
    fk_engine_reset(eng);
    auto rTrimmed = typeKeys(eng, kSentKeys);
    check(rTrimmed.candidate_count == 0 ||
              std::string(rTrimmed.candidates[0].text).find("鍵漫測詞") == std::string::npos,
          "ABI v7: trim_memory(2) clears user phrases");

    // detach_user_db clears user phrases cleanly (Review M2)
    check(fk_engine_set_user_phrases(eng, kCustomPhrase, std::strlen(kCustomPhrase)) == FK_OK,
          "ABI v7: reload user phrase before detach_user_db");
    fk_engine_detach_user_db(eng);
    fk_engine_reset(eng);
    auto rDetached = typeKeys(eng, kSentKeys);
    check(rDetached.candidate_count == 0 ||
              std::string(rDetached.candidates[0].text).find("鍵漫測詞") == std::string::npos,
          "Review M2: detach_user_db clears user phrases");
  }

  // 17. Issue #9 repro & regression: shorthand ON + context assoc ON while typing 自行車 (自 + ㄒ)
  {
    const char* kSelf = "自";
    const char* kRare = "㕭";
    for (uint32_t mixedFlag : {uint32_t(FK_FLAG_NO_MIXED_ENGLISH), uint32_t(FK_FLAG_NONE)}) {
      const char* tag = (mixedFlag == FK_FLAG_NO_MIXED_ENGLISH) ? "pureZh" : "mixedEn";

      // (a) 自 committed, then type ㄒ ('v')
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, kSelf, std::strlen(kSelf));
      auto rAfterSelf = sendChar(eng, 'v', mixedFlag);
      std::printf("  [debug #9] %s committed+'自' -> 'v'(ㄒ): count=%u comp='%s' top1='%s'\n",
                  tag, rAfterSelf.candidate_count, rAfterSelf.composing_text,
                  rAfterSelf.candidate_count > 0 ? rAfterSelf.candidates[0].text : "");
      check(rAfterSelf.candidate_count > 0,
            "Issue #9: committed 自 + ㄒ must always expose >= 1 candidate");

      // (b) Rare preceding char (no ctx_assoc hit), then type ㄒ ('v')
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, kRare, std::strlen(kRare));
      auto rRare = sendChar(eng, 'v', mixedFlag);
      std::printf("  [debug #9] %s committed+'㕭' -> 'v'(ㄒ): count=%u comp='%s' top1='%s'\n",
                  tag, rRare.candidate_count, rRare.composing_text,
                  rRare.candidate_count > 0 ? rRare.candidates[0].text : "");
      check(rRare.candidate_count > 0,
            "Issue #9: rare ctx + single initial ㄒ must still expose >= 1 candidate");

      // (c) 自 uncommitted ('y4'), then type ㄒ ('v')
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      auto rUncomm = typeKeys(eng, "y4v", mixedFlag);
      std::printf("  [debug #9] %s uncommitted 'y4v'(ㄗˋㄒ): count=%u comp='%s' top1='%s'\n",
                  tag, rUncomm.candidate_count, rUncomm.composing_text,
                  rUncomm.candidate_count > 0 ? rUncomm.candidates[0].text : "");
      check(rUncomm.candidate_count > 0 && std::strcmp(rUncomm.candidates[0].text, "自") == 0,
            "Issue #9: uncommitted ㄗˋ + ㄒ must keep '自' at Top-1");
      check(std::strcmp(rUncomm.composing_text, "自ㄒ") == 0,
            "Issue #9: uncommitted ㄗˋ + ㄒ composing text must be '自ㄒ'");

      // (d) Toneless shorthand 'yv' (ㄗㄒ) and 'yvt' (ㄗㄒㄔ)
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      auto rYv = typeKeys(eng, "yv", mixedFlag);
      std::printf("  [debug #9] %s toneless 'yv'(ㄗㄒ): count=%u comp='%s' top1='%s'\n",
                  tag, rYv.candidate_count, rYv.composing_text,
                  rYv.candidate_count > 0 ? rYv.candidates[0].text : "");
      check(rYv.candidate_count > 0,
            "Issue #9: toneless ㄗㄒ must always expose >= 1 candidate");

      auto rYvt = sendChar(eng, 't', mixedFlag);
      std::printf("  [debug #9] %s toneless 'yvt'(ㄗㄒㄔ): count=%u comp='%s' top1='%s'\n",
                  tag, rYvt.candidate_count, rYvt.composing_text,
                  rYvt.candidate_count > 0 ? rYvt.candidates[0].text : "");
      check(rYvt.candidate_count > 0,
            "Issue #9: toneless ㄗㄒㄔ must always expose >= 1 candidate");

      // (e) Uncommitted 'y4v' -> 'vu/6' (ㄗˋㄒㄧㄥˊ) and committed '自' -> 'vu/6' (ㄒㄧㄥˊ)
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      auto rUncommFull = typeKeys(eng, "y4vu/6", mixedFlag);
      check(rUncommFull.candidate_count > 0 && hasCandidate(rUncommFull, "自行"),
            "Issue #9: uncommitted y4vu/6 must include 自行");
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, kSelf, std::strlen(kSelf));
      auto rFull = typeKeys(eng, "vu/6", mixedFlag);
      check(rFull.candidate_count > 0 && std::strcmp(rFull.candidates[0].text, "行") == 0,
            "Issue #9: committed 自 + ㄒㄧㄥˊ must surface 行 at Top-1");

      // (f) '自' committed, then single key 'v' with NO_FIRST_SYMBOL_ASSOC
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, kSelf, std::strlen(kSelf));
      auto rNoCtx = sendChar(eng, 'v', mixedFlag | FK_FLAG_NO_FIRST_SYMBOL_ASSOC);
      check(rNoCtx.candidate_count > 0,
            "Issue #9: noCtxAssoc single initial ㄒ must always expose >= 1 candidate");

      // (g) Type '自' via Enter commit, assert committed == 自, then 'v' (ㄒ)
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      auto rY4 = typeKeys(eng, "y4", mixedFlag);
      check(rY4.candidate_count > 0 && std::strcmp(rY4.candidates[0].text, "自") == 0,
            "Issue #9: y4 previews 自");
      auto rCommit = sendKey(eng, FK_KEY_ENTER, 0);
      check(std::strcmp(rCommit.committed_text, "自") == 0,
            "Issue #9: Enter on y4 commits 自");
      fk_engine_set_preceding_context(eng, kSelf, std::strlen(kSelf));
      auto rAfterEnter = sendChar(eng, 'v', mixedFlag);
      check(rAfterEnter.candidate_count > 0 && std::strcmp(rAfterEnter.candidates[0].text, "行") == 0,
            "Issue #9: after Enter commit 自 + ㄒ surfaces 行");

      // (h) Typing '自'(y4) then 'ㄒ'(v) then 'ㄧ'(u) then 'ㄥ'(/) without committing 自
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      auto rY4vuSlash = typeKeys(eng, "y4vu/", mixedFlag);
      check(rY4vuSlash.candidate_count > 0 &&
                std::string(rY4vuSlash.candidates[0].text).find("自") == 0,
            "Issue #9: uncommitted ㄗˋㄒㄧㄥ keeps 自 prefix");

      // (i) Tail preservation on y4v (自ㄒ): Select/Enter/Space never drop trailing ㄒ; Backspace restores 自
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      typeKeys(eng, "y4v", mixedFlag);
      auto rSel = sendKey(eng, FK_KEY_SELECT_CANDIDATE, 0);
      check(std::strcmp(rSel.committed_text, "自") == 0 &&
                std::strcmp(rSel.reading_text, "ㄒ") == 0,
            "Issue #9: selecting 自 on y4v commits 自 and preserves trailing ㄒ");

      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      typeKeys(eng, "y4v", mixedFlag);
      auto rEntTail = sendKey(eng, FK_KEY_ENTER, 0);
      check(std::strcmp(rEntTail.committed_text, "自ㄒ") == 0,
            "Issue #9: Enter on y4v commits 自ㄒ without dropping ㄒ");

      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      typeKeys(eng, "y4v", mixedFlag);
      auto rSpTail = sendKey(eng, FK_KEY_SPACE, ' ');
      check(std::strcmp(rSpTail.committed_text, "自ㄒ") == 0,
            "Issue #9: Space on y4v commits 自ㄒ without dropping ㄒ");

      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      typeKeys(eng, "y4v", mixedFlag);
      auto rBs = sendKey(eng, FK_KEY_BACKSPACE, 0);
      check(rBs.candidate_count > 0 && std::strcmp(rBs.candidates[0].text, "自") == 0 &&
                std::strcmp(rBs.composing_text, "自") == 0,
            "Issue #9: Backspace from y4v cleanly restores 自");

      // (j) Hard invariant fallback when Track A breaks after a tone key (y4 + ㄒ + ㄑ)
      fk_engine_reset(eng);
      fk_engine_set_preceding_context(eng, "", 0);
      auto rBroken = typeKeys(eng, "y4vf", mixedFlag);
      check(rBroken.candidate_count > 0,
            "Issue #9: broken Track A after tone (y4vf) never returns 0 candidates");
    }
  }

  // ---------------------------------------------------------------------------
  // Issue #14: Daqian 4-level neighbor mis-tap repair & invalid-syllable alert
  // ---------------------------------------------------------------------------
  {
    const uint32_t lv0 = FK_FLAG_NO_MIXED_ENGLISH | (FK_ZHUYIN_REPAIR_OFF << FK_FLAG_REPAIR_LEVEL_SHIFT);
    const uint32_t lv1 = FK_FLAG_NO_MIXED_ENGLISH | (FK_ZHUYIN_REPAIR_CONSERVATIVE << FK_FLAG_REPAIR_LEVEL_SHIFT);
    const uint32_t lv2 = FK_FLAG_NO_MIXED_ENGLISH | (FK_ZHUYIN_REPAIR_BALANCED << FK_FLAG_REPAIR_LEVEL_SHIFT);
    const uint32_t lv3 = FK_FLAG_NO_MIXED_ENGLISH | (FK_ZHUYIN_REPAIR_AGGRESSIVE << FK_FLAG_REPAIR_LEVEL_SHIFT);

    // 1. Level 0 (OFF): ㄒ + ˙ (v7) has no Mandarin char -> invalid_syllable_alert=1, no repair
    fk_engine_reset(eng);
    auto rV = sendChar(eng, 'v', lv0);
    check(rV.invalid_syllable_alert == 0u, "Issue #14: mid-syllable consonant ㄒ never fires alert");
    auto rV7Off = sendChar(eng, '7', lv0);
    check(rV7Off.invalid_syllable_alert == 1u, "Issue #14: Level 0 v7 (ㄒ˙) fires invalid_syllable_alert");
    check(rV7Off.neighbor_repaired == 0u, "Issue #14: Level 0 v7 never repairs");
    // Alert must be strictly one-shot (Backspace does not re-fire alert)
    auto rBsOff = sendKey(eng, FK_KEY_BACKSPACE, 0);
    check(rBsOff.invalid_syllable_alert == 0u, "Issue #14: Backspace clears invalid_syllable_alert");

    // 2. Level 1 (CONSERVATIVE): v7 (ㄒ˙) rescues 7->u (ㄒㄧ) and stays open for Tone-1/4/ㄥ
    fk_engine_reset(eng);
    sendChar(eng, 'v', lv1);
    auto rV7Lv1 = sendChar(eng, '7', lv1);
    check(rV7Lv1.neighbor_repaired == 1u, "Issue #14: Level 1 rescues v7 (ㄒ˙) via neighbor");
    check(rV7Lv1.invalid_syllable_alert == 0u, "Issue #14: rescued v7 does not fire invalid alert");
    check(std::strcmp(rV7Lv1.reading_text, "ㄒㄧ") == 0,
          "Issue #14: rescued v7 updates reading pill to ㄒㄧ");
    // Can continue typing 4 (ˋ) -> 細/系!
    auto rV7Then4 = sendChar(eng, '4', lv1);
    check(rV7Then4.invalid_syllable_alert == 0u && rV7Then4.candidate_count > 0 &&
              rV7Then4.syllable_count == 1u,
          "Issue #14: rescued ㄒㄧ accepts follow-up tone 4 cleanly");

    // 3. Level 1 (CONSERVATIVE): dead-end toned syllable am3 (ㄇㄩˇ) rescues to 女 (ㄋㄩˇ) or 母 (ㄇㄨˇ)
    fk_engine_reset(eng);
    auto rAm3 = typeKeys(eng, "am3", lv1);
    check(rAm3.neighbor_repaired == 1u, "Issue #14: Level 1 rescues am3 (ㄇㄩˇ) via cardinal neighbor");
    check(rAm3.invalid_syllable_alert == 0u, "Issue #14: rescued am3 suppresses invalid alert");
    check(rAm3.candidate_count > 0 &&
              (std::strcmp(rAm3.candidates[0].text, "女") == 0 ||
               std::strcmp(rAm3.candidates[0].text, "母") == 0),
          "Issue #14: rescued am3 produces valid Mandarin char (女/母)");

    // 4. Level 1 (CONSERVATIVE): 0% false positive on valid syllables (2u04 dl3 = 電考 stays 電考)
    fk_engine_reset(eng);
    auto rDianKaoLv1 = typeKeys(eng, "2u04dl3", lv1);
    check(rDianKaoLv1.neighbor_repaired == 0u, "Issue #14: Level 1 never modifies valid 電考");
    check(rDianKaoLv1.candidate_count > 0 &&
              std::strcmp(rDianKaoLv1.candidates[0].text, "電考") == 0,
          "Issue #14: Level 1 keeps literal 電考 as #1");

    // 5. Level 2 (BALANCED): contextual repair promotes 電腦 to #1 while keeping 電考 at #2!
    fk_engine_reset(eng);
    auto rDianKaoLv2 = typeKeys(eng, "2u04dl3", lv2);
    check(rDianKaoLv2.neighbor_repaired == 1u, "Issue #14: Level 2 repairs 2u04dl3 contextually");
    check(rDianKaoLv2.candidate_count >= 2u &&
              std::strcmp(rDianKaoLv2.candidates[0].text, "電腦") == 0 &&
              std::strcmp(rDianKaoLv2.candidates[1].text, "電考") == 0,
          "Issue #14: Level 2 promotes 電腦 (#1) and preserves literal 電考 (#2)");

    // 6. Level 3 (AGGRESSIVE): adjacent tone slip (4 ˋ next to 3 ˇ: 2u04sl4 = 電鬧 -> 電腦),
    //    whereas Level 2 (BALANCED) does NOT rewrite tone keys!
    fk_engine_reset(eng);
    auto rDianNaoLv2 = typeKeys(eng, "2u04sl4", lv2);
    check(rDianNaoLv2.candidate_count > 0 &&
              std::strcmp(rDianNaoLv2.candidates[0].text, "電腦") != 0,
          "Issue #14: Level 2 does not rewrite valid tone key 4->3 on 2u04sl4");

    fk_engine_reset(eng);
    auto rDianNaoLv3 = typeKeys(eng, "2u04sl4", lv3);
    check(rDianNaoLv3.neighbor_repaired == 1u, "Issue #14: Level 3 repairs adjacent tone slip 2u04sl4");
    check(rDianNaoLv3.candidate_count >= 2u &&
              std::strcmp(rDianNaoLv3.candidates[0].text, "電腦") == 0,
          "Issue #14: Level 3 promotes 電腦 (#1) on adjacent tone slip 4->3 while keeping literal fallback");

    // 7. Space (Tone 1) on invalid completed syllable in Level 0 fires alert & keeps composing
    fk_engine_reset(eng);
    typeKeys(eng, "v8", lv0);
    auto rV8SpaceOff = sendKey(eng, FK_KEY_SPACE, ' ', lv0);
    check(rV8SpaceOff.invalid_syllable_alert == 1u,
          "Issue #14: Level 0 Space on ㄒㄚ fires invalid_syllable_alert");
    check(rV8SpaceOff.committed_len == 0u && std::strcmp(rV8SpaceOff.reading_text, "ㄒㄚ") == 0,
          "Issue #14: Level 0 Space on ㄒㄚ keeps composing so Bopomofo pill can flash red");

    // 8. Space (Tone 1) on invalid completed syllable in Level 1 rescues v8 (ㄒㄚ) -> valid Tone-1
    fk_engine_reset(eng);
    typeKeys(eng, "v8", lv1);
    auto rV8SpaceLv1 = sendKey(eng, FK_KEY_SPACE, ' ', lv1);
    check(rV8SpaceLv1.neighbor_repaired == 1u && rV8SpaceLv1.invalid_syllable_alert == 0u,
          "Issue #14: Level 1 Space on ㄒㄚ rescues via physical neighbor");
    check(rV8SpaceLv1.syllable_count == 1u && rV8SpaceLv1.candidate_count > 0,
          "Issue #14: Level 1 Space rescue commits valid syllable to grid");

    // 9. Unrepairable invalid syllable (1m/4 = ㄅㄩㄥˋ) fires invalid_syllable_alert even in Level 2
    fk_engine_reset(eng);
    auto rImpossibleLv2 = typeKeys(eng, "1m/4", lv2);
    check(rImpossibleLv2.neighbor_repaired == 0u && rImpossibleLv2.invalid_syllable_alert == 1u,
          "Issue #14: unrepairable ㄅㄩㄥˋ fires invalid_syllable_alert even in Level 2 Balanced");

    // 10. Broken double-consonant + tone (1q4 = ㄅㄆˋ) fires invalid_syllable_alert even in Level 2
    fk_engine_reset(eng);
    auto rDoubleConsLv2 = typeKeys(eng, "1q4", lv2);
    check(rDoubleConsLv2.invalid_syllable_alert == 1u,
          "Issue #14: broken consonant sequence + tone (ㄅㄆˋ) fires invalid_syllable_alert");
    auto rDoubleConsBs = sendKey(eng, FK_KEY_BACKSPACE, 0);
    check(rDoubleConsBs.invalid_syllable_alert == 0u,
          "Issue #14: Backspace after ㄅㄆˋ clears one-shot alert");

    // 11. Multi-syllable valid prefix + unrepairable tail (su3cl3 + 1m/ + Space) fires alert & keeps composing
    fk_engine_reset(eng);
    typeKeys(eng, "su3cl31m/", lv2);
    auto rMultiTailSpace = sendKey(eng, FK_KEY_SPACE, ' ', lv2);
    check(rMultiTailSpace.invalid_syllable_alert == 1u && rMultiTailSpace.committed_len == 0u,
          "Issue #14: multi-syllable impossible tail + Space fires alert without committing garbage");

    // 12. Multi-syllable valid prefix + valid non-Tone1 toneless tail (su3cl3cp + Space) does NOT falsely alert
    fk_engine_reset(eng);
    typeKeys(eng, "su3cl3cp", lv2);
    auto rMultiTonelessSpace = sendKey(eng, FK_KEY_SPACE, ' ', lv2);
    check(rMultiTonelessSpace.invalid_syllable_alert == 0u,
          "Issue #14: multi-syllable valid toneless tail (你好ㄏㄣ) + Space does not falsely alert");
  }

  // Contextual single-character bigram chain learning (蔡峰維 vs 菜封為, zero over-suggestion):
  {
    fk_engine_reset(eng);
    fk_engine_set_armor_mode(eng, 0);
    fk_engine_set_user_db_mode(eng, 2u);
    fk_engine_clear_user_boosts(eng);
    fk_engine_set_preceding_context(eng, "", 0);

    // Baseline BEFORE learning: ㄘㄞˋㄈㄥㄨㄟˊ (h94z/ jo6) falls back to 菜封為 (菜 + 封為)
    auto rBefore = typeKeys(eng, "h94z/ jo6");
    check(rBefore.candidate_count > 0 && std::strcmp(rBefore.candidates[0].text, "菜封為") == 0,
          "CtxChain baseline: ㄘㄞˋㄈㄥㄨㄟˊ initially yields 菜封為 before learning");

    // Helper to pick an exact candidate by text (without wiping preceding_prev1_!)
    auto selectText = [&](const char* keys, const char* target) -> bool {
      auto r = typeKeys(eng, keys);
      for (uint32_t i = 0; i < r.candidate_count; ++i) {
        if (std::strcmp(r.candidates[i].text, target) == 0) {
          auto sel = sendKey(eng, FK_KEY_SELECT_CANDIDATE, i);
          return sel.committed_len > 0 && std::strcmp(sel.committed_text, target) == 0;
        }
      }
      return false;
    };

    // User types 蔡, 峰, 維 one syllable at a time in the same field (exact real-world scenario!)
    fk_engine_reset(eng);
    check(selectText("h94", "蔡"), "CtxChain: commit single char 蔡 (ㄘㄞˋ)");
    check(selectText("z/ ", "峰"), "CtxChain: commit single char 峰 (ㄈㄥ)");
    check(selectText("jo6", "維"), "CtxChain: commit single char 維 (ㄨㄟˊ)");

    // Clear preceding context (simulating starting a brand-new message later)
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);

    // 1. Continuous ㄘㄞˋㄈㄥㄨㄟˊ now promotes 蔡峰維 to #1 and keeps 菜封為 as #2 fallback!
    auto rAfter = typeKeys(eng, "h94z/ jo6");
    check(rAfter.candidate_count >= 2u &&
              std::strcmp(rAfter.candidates[0].text, "蔡峰維") == 0 &&
              std::strcmp(rAfter.candidates[1].text, "菜封為") == 0,
          "CtxChain: continuous ㄘㄞˋㄈㄥㄨㄟˊ promotes 蔡峰維 (#1) and preserves 菜封為 (#2)");

    // 2. Embedded in a longer sentence: 我是蔡峰維 (ji3g4h94z/ jo6) resolves cleanly!
    fk_engine_reset(eng);
    auto rSentence = typeKeys(eng, "ji3g4h94z/ jo6");
    check(rSentence.candidate_count >= 2u &&
              std::strcmp(rSentence.candidates[0].text, "我是蔡峰維") == 0 &&
              std::strcmp(rSentence.candidates[1].text, "我是菜封為") == 0,
          "CtxChain: longer sentence 我是ㄘㄞˋㄈㄥㄨㄟˊ resolves to 我是蔡峰維 (#1) / 我是菜封為 (#2)");

    // 3. Zero over-suggestion: unrelated sentence 菜很好吃 (h94cp3cl3t ) MUST NOT become 蔡很好吃!
    fk_engine_reset(eng);
    auto rTasty = typeKeys(eng, "h94cp3cl3t ");
    check(rTasty.candidate_count > 0 &&
              std::strcmp(rTasty.candidates[0].text, "菜很好吃") == 0,
          "CtxChain anti-pollution: ㄘㄞˋㄏㄣˇㄏㄠˇㄔ stays 菜很好吃 (never mutates to 蔡很好吃)");

    // 4. Never breaks real 2-char dictionary words: 蔬菜 (gj h94), 颱風 (w96z/ ), 以為 (u3jo6), 封為 (z/ jo6)
    fk_engine_reset(eng);
    auto rVeg = typeKeys(eng, "gj h94");
    check(rVeg.candidate_count > 0 && std::strcmp(rVeg.candidates[0].text, "蔬菜") == 0,
          "CtxChain anti-pollution: ㄕㄨㄘㄞˋ stays 蔬菜");
    fk_engine_reset(eng);
    auto rTyphoon = typeKeys(eng, "w96z/ ");
    check(rTyphoon.candidate_count > 0 && std::strcmp(rTyphoon.candidates[0].text, "颱風") == 0,
          "CtxChain anti-pollution: ㄊㄞˊㄈㄥ stays 颱風");
    fk_engine_reset(eng);
    auto rThink = typeKeys(eng, "u3jo6");
    check(rThink.candidate_count > 0 && std::strcmp(rThink.candidates[0].text, "以為") == 0,
          "CtxChain anti-pollution: ㄧˇㄨㄟˊ stays 以為");
    fk_engine_reset(eng);
    auto rFengWei = typeKeys(eng, "z/ jo6");
    check(rFengWei.candidate_count >= 2u &&
              std::strcmp(rFengWei.candidates[0].text, "封為") == 0 &&
              std::strcmp(rFengWei.candidates[1].text, "峰維") == 0,
          "CtxChain anti-pollution: standalone ㄈㄥㄨㄟˊ keeps 封為 (#1) and offers 峰維 (#2)");

    // 5. Coexistence: even if user later picks 風 twice on standalone ㄈㄥ so 風 outranks 峰,
    //    continuous ㄘㄞˋㄈㄥㄨㄟˊ STILL produces 蔡峰維 via zh_ctx("蔡","ㄈㄥ") -> 峰!
    fk_engine_reset(eng);
    check(selectText("z/ ", "風"), "CtxChain coexistence: pick 風 #1");
    fk_engine_reset(eng);
    check(selectText("z/ ", "風"), "CtxChain coexistence: pick 風 #2");
    fk_engine_reset(eng);
    auto rStandaloneFeng = typeKeys(eng, "z/ ");
    check(rStandaloneFeng.candidate_count > 0 &&
              std::strcmp(rStandaloneFeng.candidates[0].text, "風") == 0,
          "CtxChain coexistence: standalone ㄈㄥ returns to 風 (#1)");
    fk_engine_reset(eng);
    auto rStillName = typeKeys(eng, "h94z/ jo6");
    check(rStillName.candidate_count > 0 &&
              std::strcmp(rStillName.candidates[0].text, "蔡峰維") == 0,
          "CtxChain coexistence: continuous ㄘㄞˋㄈㄥㄨㄟˊ STILL yields 蔡峰維 despite 風 leading ㄈㄥ");

    // 6. Armor Mode freezes both lookup and recording cleanly
    fk_engine_set_armor_mode(eng, 1);
    fk_engine_reset(eng);
    auto rArmor = typeKeys(eng, "h94z/ jo6");
    check(rArmor.candidate_count > 0 && std::strcmp(rArmor.candidates[0].text, "菜封為") == 0,
          "CtxChain privacy: Armor Mode disables contextual chain recall (reverts to 菜封為)");
    fk_engine_set_armor_mode(eng, 0);

    // 7. Competing-prefix backtracking: 蔡->封 (count=2) MUST NOT dead-end 蔡->峰->維 (count=1)
    fk_engine_clear_user_boosts(eng);
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    check(selectText("h94", "蔡") && selectText("z/ ", "封"), "CtxChain backtrack: commit 蔡+封 #1");
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    check(selectText("h94", "蔡") && selectText("z/ ", "封"), "CtxChain backtrack: commit 蔡+封 #2");
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    check(selectText("h94", "蔡") && selectText("z/ ", "峰") && selectText("jo6", "維"),
          "CtxChain backtrack: commit 蔡+峰+維 #1");
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    auto rBacktrack = typeKeys(eng, "h94z/ jo6");
    check(rBacktrack.candidate_count >= 2u &&
              std::strcmp(rBacktrack.candidates[0].text, "蔡峰維") == 0 &&
              std::strcmp(rBacktrack.candidates[1].text, "菜封為") == 0,
          "CtxChain backtrack: bounded DFS backtracks past dead-end 蔡->封 to recall 蔡峰維 (#1) & 菜封為 (#2)");

    // 8. Rare/uncommon character reachability (no over-rendering / no candidate truncation)
    fk_engine_reset(eng);
    auto rFengAfterCommon = typeKeys(eng, "z/ ");
    check(hasCandidate(rFengAfterCommon, "峯") && hasCandidate(rFengAfterCommon, "封") &&
              hasCandidate(rFengAfterCommon, "風") && hasCandidate(rFengAfterCommon, "峰"),
          "CtxChain rare-char: single-syllable ㄈㄥ keeps rare 峯 and all common chars reachable");
    fk_engine_reset(eng);
    auto rWeiAfterCommon = typeKeys(eng, "jo6");
    check(hasCandidate(rWeiAfterCommon, "幃") && hasCandidate(rWeiAfterCommon, "為") &&
              hasCandidate(rWeiAfterCommon, "維"),
          "CtxChain rare-char: single-syllable ㄨㄟˊ keeps rare 幃 and all common chars reachable");

    fk_engine_clear_user_boosts(eng);
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    check(selectText("h94", "蔡") && selectText("z/ ", "峯") && selectText("jo6", "幃"),
          "CtxChain rare-char: commit rare chain 蔡+峯+幃");
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    auto rRareChain = typeKeys(eng, "h94z/ jo6");
    check(rRareChain.candidate_count >= 2u &&
              std::strcmp(rRareChain.candidates[0].text, "蔡峯幃") == 0 &&
              std::strcmp(rRareChain.candidates[1].text, "菜封為") == 0,
          "CtxChain rare-char: continuous ㄘㄞˋㄈㄥㄨㄟˊ recalls rare 蔡峯幃 (#1) while preserving 菜封為 (#2)");

    // 9. Toneless non-Tone-1 single-char commits (ㄌㄞ -> 賴, ㄨㄟ -> 維) still record zh_syl/zh_ctx
    fk_engine_clear_user_boosts(eng);
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    check(selectText("x9", "賴") && selectText("z/ ", "峰") && selectText("jo", "維"),
          "CtxChain toneless: commit 賴(ㄌㄞ) + 峰(ㄈㄥ) + 維(ㄨㄟ) without explicit tones");
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    auto rTonelessChain = typeKeys(eng, "x94z/ jo6");
    check(rTonelessChain.candidate_count >= 2u &&
              std::strcmp(rTonelessChain.candidates[0].text, "賴峰維") == 0,
          "CtxChain toneless: continuous ㄌㄞˋㄈㄥㄨㄟˊ recalls 賴峰維 (#1)");

    // 10. OpenCC Simplified mode (FK_OPENCC_TW_TO_S): commit 张+伟+杰 -> continuous recalls 张伟杰
    fk_engine_clear_user_boosts(eng);
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_set_opencc_mode(eng, FK_OPENCC_TW_TO_S);
    fk_engine_reset(eng);
    check(selectText("5; ", "张") && selectText("jo3", "伟") && selectText("ru,6", "杰"),
          "CtxChain OpenCC Simp: commit 张 + 伟 + 杰 one-by-one in Simplified mode");
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    auto rSimpChain = typeKeys(eng, "5; jo3ru,6");
    check(rSimpChain.candidate_count >= 1u &&
              std::strcmp(rSimpChain.candidates[0].text, "张伟杰") == 0,
          "CtxChain OpenCC Simp: continuous ㄓㄤㄨㄟˇㄐㄧㄝˊ recalls 张伟杰 (#1)");
    fk_engine_set_opencc_mode(eng, FK_OPENCC_OFF);

    // 11. Mid-syllable no-flicker + removing zh_ctx immediately restores baseline
    fk_engine_clear_user_boosts(eng);
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    check(selectText("h94", "蔡") && selectText("z/ ", "峰") && selectText("jo6", "維"),
          "CtxChain mid-syl: commit 蔡+峰+維");
    fk_engine_set_preceding_context(eng, "", 0);
    fk_engine_reset(eng);
    auto rMidSyl = typeKeys(eng, "ji3g4h94z/ jo62");  // 我是蔡峰維 + incomplete ㄉ
    check(rMidSyl.candidate_count >= 1u &&
              std::string(rMidSyl.candidates[0].text).rfind("我是蔡峰維", 0) == 0,
          "CtxChain mid-syl: unfinished trailing ㄉ preserves 我是蔡峰維 prefix without flicker");
    fk_engine_remove_user_boost(eng, "zh_ctx", "蔡\x1fㄈㄥ", "峰");
    fk_engine_remove_user_boost(eng, "zh_ctx", "峰\x1fㄨㄟˊ", "維");
    fk_engine_reset(eng);
    auto rAfterForget = typeKeys(eng, "h94z/ jo6");
    check(rAfterForget.candidate_count >= 1u &&
              std::strcmp(rAfterForget.candidates[0].text, "菜封為") == 0,
          "CtxChain forget: removing zh_ctx links immediately restores 菜封為 (#1)");

    fk_engine_clear_user_boosts(eng);
  }

  // 22. Issue #17: Unified 9-Layer Weight Calibration & Mid-Sentence .fkdict Lattice Participation
  {
    std::printf("\n--- Suite 22: Issue #17 Unified Weight & Lattice Overlays ---\n");
    fk_engine_clear_user_boosts(eng);
    fk_engine_clear_user_phrases(eng);
    fk_engine_clear_dictpatch(eng);
    fk_engine_set_opencc_mode(eng, FK_OPENCC_OFF);
    fk_engine_set_style_profile(eng, FK_STYLE_BALANCED);
    fk_engine_set_preceding_context(eng, "", 0);

    // 22a. Issue #17 #1 exact repro: importing 4,600 external phrases including common 2-char "是的"
    // (even at maximum weight 1,000,000) MUST NEVER tear apart "星際戰士的" into "星際戰是的"!
    {
      std::string bulk;
      bulk.reserve(240000u);
      bulk += "是的 ㄕˋ-ㄉㄜ˙ 100 e\n";
      bulk += "可以 ㄎㄜˇ-ㄧˇ 500 e\n";
      bulk += "沒有 ㄇㄟˊ-ㄧㄡˇ 1000 e\n";
      for (int i = 0; i < 4600; ++i) {
        bulk += "測詞" + std::to_string(i) + " ㄘㄜˋ-ㄘˊ 100 e\n";
      }
      check(fk_engine_set_user_phrases(eng, bulk.data(), bulk.size()) == FK_OK,
            "Issue #17a: bulk-load 4,603 external phrases including 是的");
      fk_engine_reset(eng);
      auto rStar = typeKeys(eng, "vu/ ru4504g42k7");  // ㄒㄧㄥ-ㄐㄧˋ-ㄓㄢˋ-ㄕˋ-ㄉㄜ˙
      std::printf("  [debug] Issue #17a 4600-ext 星際戰士的 -> '%s'\n",
                  rStar.candidate_count > 0 ? rStar.candidates[0].text : "");
      check(rStar.candidate_count > 0 && std::strcmp(rStar.candidates[0].text, "星際戰士的") == 0,
            "Issue #17a: 4,600 external phrases with 是的(w=100) keep 星際戰士的 intact");

      // Even max-weight external 是的 (w=1,000,000) must NOT tear apart adjacent built-in 戰士+的
      const char kMaxExtShide[] = "是的 ㄕˋ-ㄉㄜ˙ 1000000 e\n";
      check(fk_engine_set_user_phrases(eng, kMaxExtShide, std::strlen(kMaxExtShide)) == FK_OK,
            "Issue #17a: load max-weight external 是的");
      fk_engine_reset(eng);
      auto rStarMax = typeKeys(eng, "vu/ ru4504g42k7");
      check(rStarMax.candidate_count > 0 && std::strcmp(rStarMax.candidates[0].text, "星際戰士的") == 0,
            "Issue #17a: max-weight external 是的 still keeps 星際戰士的 intact");
    }

    // 22b. External coined 4-char phrase wins cleanly mid-sentence
    {
      const char kExtCoined[] =
          "是的 ㄕˋ-ㄉㄜ˙ 100 e\n"
          "星際戰士 ㄒㄧㄥ-ㄐㄧˋ-ㄓㄢˋ-ㄕˋ 100 e\n";
      check(fk_engine_set_user_phrases(eng, kExtCoined, std::strlen(kExtCoined)) == FK_OK,
            "Issue #17b: load external coined 星際戰士 + 是的");
      fk_engine_reset(eng);
      // 我是星際戰士的隊長: ㄨㄛˇ(ji3) ㄕˋ(g4) ㄒㄧㄥ(vu/ ) ㄐㄧˋ(ru4) ㄓㄢˋ(504) ㄕˋ(g4) ㄉㄜ˙(2k7) ㄉㄨㄟˋ(2jo4) ㄓㄤˇ(5;3)
      auto rSent = typeKeys(eng, "ji3g4vu/ ru4504g42k72jo45;3");
      std::printf("  [debug] Issue #17b long sentence -> '%s'\n",
                  rSent.candidate_count > 0 ? rSent.candidates[0].text : "");
      check(rSent.candidate_count > 0 &&
                std::strcmp(rSent.candidates[0].text, "我是星際戰士的隊長") == 0,
            "Issue #17b: external coined 星際戰士 segments cleanly mid-sentence");
    }

    // 22c. Issue #17 #3: Weight & source-tier ranking + single-char non-disruption invariant
    {
      // Lower weight inserted FIRST, higher weight SECOND -> higher weight MUST rank #1!
      const char kWeightedHomophones[] =
          "戰槌 ㄓㄢˋ-ㄔㄨㄟˊ 20 e\n"
          "戰錘 ㄓㄢˋ-ㄔㄨㄟˊ 5000 e\n";
      check(fk_engine_set_user_phrases(eng, kWeightedHomophones, std::strlen(kWeightedHomophones)) == FK_OK,
            "Issue #17c: load two homophone external phrases with distinct weights");
      fk_engine_reset(eng);
      auto rHom = typeKeys(eng, "504tjo6");  // ㄓㄢˋ-ㄔㄨㄟˊ
      check(rHom.candidate_count >= 2u &&
                std::strcmp(rHom.candidates[0].text, "戰錘") == 0,
            "Issue #17c: higher-weight external 戰錘(5000) beats lower-weight 戰槌(20)");

      // Source precedence at equal weight: manual > auto > external
      const char kSourceOrder[] =
          "外測詞 ㄘㄜˋ-ㄘˊ 100 e\n"
          "自測詞 ㄘㄜˋ-ㄘˊ 100 a\n"
          "手測詞 ㄘㄜˋ-ㄘˊ 100 m\n";
      check(fk_engine_set_user_phrases(eng, kSourceOrder, std::strlen(kSourceOrder)) == FK_OK,
            "Issue #17c: load manual/auto/external phrases on same reading");
      fk_engine_reset(eng);
      auto rSrc = typeKeys(eng, "hk4h6");  // ㄘㄜˋ-ㄘˊ
      check(rSrc.candidate_count >= 3u &&
                std::strcmp(rSrc.candidates[0].text, "手測詞") == 0 &&
                std::strcmp(rSrc.candidates[1].text, "自測詞") == 0 &&
                std::strcmp(rSrc.candidates[2].text, "外測詞") == 0,
            "Issue #17c: source priority orders manual > auto > external at equal weight");

      // Single-char manual phrase wins standalone without shattering multi-char 動作
      const char kSingleManual[] = "丼 ㄉㄨㄥˋ 500 m\n";
      check(fk_engine_set_user_phrases(eng, kSingleManual, std::strlen(kSingleManual)) == FK_OK,
            "Issue #17c: load single-char manual phrase 丼");
      fk_engine_reset(eng);
      auto rSingle = typeKeys(eng, "2j/4");  // ㄉㄨㄥˋ
      check(rSingle.candidate_count > 0 && std::strcmp(rSingle.candidates[0].text, "丼") == 0,
            "Issue #17c: single-char manual 丼 wins standalone ㄉㄨㄥˋ");
      fk_engine_reset(eng);
      auto rAction = typeKeys(eng, "2j/4yji4");  // ㄉㄨㄥˋ-ㄗㄨㄛˋ
      check(rAction.candidate_count > 0 && std::strcmp(rAction.candidates[0].text, "動作") == 0,
            "Issue #17c: single-char manual 丼 NEVER breaks multi-char 動作");

      fk_engine_clear_user_phrases(eng);
    }

    // 22d. Issue #17 #2: .fkdict TopicPack & DictPatch participate directly in mid-sentence ReadingGrid walk
    {
      auto writeOv = [](const char* path, uint32_t kind,
                        const std::vector<std::tuple<std::string, std::string, int16_t, uint8_t, uint8_t>>& items) {
        std::string pool;
        std::vector<keyboard_wander::OverlayEntry> rows;
        for (const auto& [reading, text, delta_x100, action, style_mask] : items) {
          keyboard_wander::OverlayEntry e{};
          e.key_hash = keyboard_wander::fnv1a64(reading.data(), reading.size());
          e.text_off = static_cast<uint32_t>(pool.size());
          e.text_len = static_cast<uint16_t>(text.size());
          e.score_delta_x100 = delta_x100;
          e.action = action;
          e.style_mask = style_mask;
          e.flags = 0;
          pool.append(text);
          rows.push_back(e);
        }
        std::sort(rows.begin(), rows.end(),
                  [](const auto& a, const auto& b) { return a.key_hash < b.key_hash; });
        uint32_t table0_off = 64u;
        uint32_t raw_end = table0_off + static_cast<uint32_t>(rows.size() * sizeof(keyboard_wander::OverlayEntry));
        uint32_t strpool_off = (raw_end + 63u) & ~63u;
        keyboard_wander::FkDictHeader hdr{};
        std::memcpy(hdr.magic, keyboard_wander::kFkDictMagic, 8);
        hdr.format_version = keyboard_wander::kFkDictFormatVersion;
        hdr.min_abi_version = 3u;
        hdr.kind = kind;
        hdr.table0_offset = table0_off;
        hdr.table0_count = static_cast<uint32_t>(rows.size());
        hdr.strpool_offset = strpool_off;
        hdr.strpool_size = static_cast<uint32_t>(pool.size());
        std::ofstream out(path, std::ios::binary);
        out.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
        out.write(reinterpret_cast<const char*>(rows.data()),
                  static_cast<std::streamsize>(rows.size() * sizeof(keyboard_wander::OverlayEntry)));
        std::vector<char> pad(strpool_off - raw_end, 0);
        if (!pad.empty()) out.write(pad.data(), static_cast<std::streamsize>(pad.size()));
        out.write(pool.data(), static_cast<std::streamsize>(pool.size()));
      };

      const char* kMidPackPath = "/tmp/fk_test_issue17_topic.fkdict";
      const char* kMidPatchPath = "/tmp/fk_test_issue17_patch.fkdict";
      writeOv(kMidPackPath, keyboard_wander::kFkDictKindTopicPack, {
          // Coined 4-char domain term (NOT in data.txt)
          {"ㄐㄧㄢˋ-ㄇㄢˋ-ㄘㄜˋ-ㄘˊ", "鍵漫測詞", 150, keyboard_wander::kOverlayActionBoostOrAdd, 0u},
          // Single-syllable strong boost/protect MUST NOT shatter multi-char 台灣
          {"ㄊㄞˊ", "臺", 900, keyboard_wander::kOverlayActionProtectTop1, 0u},
      });
      writeOv(kMidPatchPath, keyboard_wander::kFkDictKindDictPatch, {
          {"ㄐㄧㄣ-ㄊㄧㄢ", "今天", 0, keyboard_wander::kOverlayActionBlock, 0u},
          {"ㄐㄧㄣ-ㄊㄧㄢ", "筋天", 300, keyboard_wander::kOverlayActionBoostOrAdd, 0u},
      });

      fk_asset_ref_t pack_ref{kMidPackPath, -1, 0, 0};
      fk_asset_ref_t patch_ref{kMidPatchPath, -1, 0, 0};
      check(fk_engine_mount_pack(eng, "issue17_pack", &pack_ref, 5, 100) == FK_OK,
            "Issue #17d: mount mid-sentence TopicPack");

      // Long sentence: 我用鍵漫測詞打字 -> TopicPack phrase participates directly in ReadingGrid walk!
      fk_engine_reset(eng);
      auto rPackMid = typeKeys(eng, "ji3m/4ru04a04hk4h6283y4");
      std::printf("  [debug] Issue #17d TopicPack mid-sentence -> '%s'\n",
                  rPackMid.candidate_count > 0 ? rPackMid.candidates[0].text : "");
      check(rPackMid.candidate_count > 0 &&
                std::string(rPackMid.candidates[0].text).find("鍵漫測詞") != std::string::npos,
            "Issue #17d: .fkdict TopicPack phrase segments natively inside long sentence");

      // Single-syllable TopicPack PROTECT_TOP1 wins standalone ㄊㄞˊ without tearing apart 台灣!
      fk_engine_reset(eng);
      auto rTaiSingle = typeKeys(eng, "w96");  // ㄊㄞˊ
      check(rTaiSingle.candidate_count > 0 && std::strcmp(rTaiSingle.candidates[0].text, "臺") == 0,
            "Issue #17d: single-syllable .fkdict PROTECT wins standalone ㄊㄞˊ -> 臺");
      fk_engine_reset(eng);
      auto rTaiwan = typeKeys(eng, "w96j0 ");  // ㄊㄞˊ-ㄨㄢ
      check(rTaiwan.candidate_count > 0 && std::strcmp(rTaiwan.candidates[0].text, "台灣") == 0,
            "Issue #17d: single-syllable .fkdict PROTECT NEVER shatters multi-char 台灣");

      // Mid-sentence DictPatch BLOCK + BOOST works inside 我筋天很好
      check(fk_engine_apply_dictpatch(eng, &patch_ref) == FK_OK,
            "Issue #17d: apply mid-sentence DictPatch");
      fk_engine_reset(eng);
      auto rPatchMid = typeKeys(eng, "ji3rup wu0 cp3cl3");  // 我+今天+很好
      std::printf("  [debug] Issue #17d DictPatch mid-sentence -> '%s'\n",
                  rPatchMid.candidate_count > 0 ? rPatchMid.candidates[0].text : "");
      check(rPatchMid.candidate_count > 0 &&
                std::strcmp(rPatchMid.candidates[0].text, "我筋天很好") == 0,
            "Issue #17d: .fkdict DictPatch BLOCK+BOOST applies natively mid-sentence");

      fk_engine_clear_dictpatch(eng);
      fk_engine_unmount_pack(eng, "issue17_pack");
      std::remove(kMidPackPath);
      std::remove(kMidPatchPath);
    }

    // 22e. Trap 4: Neighbor Repair MUST NOT falsely hijack valid built-in word into adjacent-key manual phrase
    {
      const char kAdjManual[] = "戰次 ㄓㄢˋ-ㄘˋ 1000000 m\n";
      check(fk_engine_set_user_phrases(eng, kAdjManual, std::strlen(kAdjManual)) == FK_OK,
            "Issue #17e: load max-weight manual phrase at adjacent key of 戰士");
      fk_engine_reset(eng);
      fk_response_t rNr{};
      const char* seq = "504g4";  // ㄓㄢˋ-ㄕˋ (g is adjacent to h=ㄘ)
      for (size_t i = 0; seq[i] != '\0'; ++i) {
        fk_key_event_t ev{};
        ev.struct_size = sizeof(ev);
        ev.event_type = FK_KEY_CHAR;
        ev.keycode = static_cast<uint32_t>(seq[i]);
        ev.flags = (static_cast<uint32_t>(FK_ZHUYIN_REPAIR_BALANCED) << FK_FLAG_REPAIR_LEVEL_SHIFT);
        fk_engine_process_key(eng, &ev, &rNr);
      }
      check(rNr.candidate_count > 0 && std::strcmp(rNr.candidates[0].text, "戰士") == 0 &&
                rNr.neighbor_repaired == 0u,
            "Issue #17e: Balanced Neighbor Repair never hijacks 戰士 into adjacent manual 戰次");
      fk_engine_clear_user_phrases(eng);
    }

    // 22f. Trap 6: OpenCC Simplified output deduplicates built-in 電腦->电脑 + imported 电脑
    {
      const char kSimpImport[] = "电脑 ㄉㄧㄢˋ-ㄋㄠˇ 100 e\n";
      check(fk_engine_set_user_phrases(eng, kSimpImport, std::strlen(kSimpImport)) == FK_OK,
            "Issue #17f: load imported Simplified 电脑");
      fk_engine_set_opencc_mode(eng, FK_OPENCC_TW_TO_S);
      fk_engine_reset(eng);
      auto rSimp = typeKeys(eng, "2u04sl3");  // ㄉㄧㄢˋ-ㄋㄠˇ
      int pc_count = 0;
      for (uint32_t i = 0; i < rSimp.candidate_count; ++i) {
        if (std::strcmp(rSimp.candidates[i].text, "电脑") == 0) ++pc_count;
      }
      check(pc_count == 1,
            "Issue #17f: OpenCC TW_TO_S deduplicates converted 電腦 and imported 电脑 (count == 1)");
      fk_engine_set_opencc_mode(eng, FK_OPENCC_OFF);
      fk_engine_clear_user_phrases(eng);
    }

    // 22g. Trap 7: Mid-composing setUserPhrases immediately refreshes active ReadingGrid
    {
      fk_engine_reset(eng);
      auto rBefore = typeKeys(eng, "ru04a04hk4h6");  // ㄐㄧㄢˋ-ㄇㄢˋ-ㄘㄜˋ-ㄘˊ
      check(rBefore.candidate_count == 0 ||
                std::strcmp(rBefore.candidates[0].text, "鍵漫測詞") != 0,
            "Issue #17g: baseline before live setUserPhrases does not output 鍵漫測詞");
      const char kLive[] = "鍵漫測詞 ㄐㄧㄢˋ-ㄇㄢˋ-ㄘㄜˋ-ㄘˊ 100 m\n";
      check(fk_engine_set_user_phrases(eng, kLive, std::strlen(kLive)) == FK_OK,
            "Issue #17g: live setUserPhrases during active composing returns FK_OK");
      fk_nbest_entry_t nb[4] = {};
      uint32_t nbc = 0u;
      check(fk_engine_get_nbest(eng, 4u, nb, &nbc) == FK_OK && nbc > 0u &&
                std::strcmp(nb[0].text, "鍵漫測詞") == 0,
            "Issue #17g: live setUserPhrases refreshes active composing grid without reset()");
      fk_engine_clear_user_phrases(eng);
      fk_engine_reset(eng);
    }

    // 22h. Review fixes: >8-syllable .fkdict fallback + multi-segment PROTECT_TOP1 lock +
    //      TopicPack priority order + Bigram NgramTable respecting PROTECT_TOP1
    {
      auto writeOv2 = [](const char* path, uint32_t kind,
                         const std::vector<std::tuple<std::string, std::string, int16_t, uint8_t, uint8_t>>& items) {
        std::string pool;
        std::vector<keyboard_wander::OverlayEntry> rows;
        for (const auto& [reading, text, delta_x100, action, style_mask] : items) {
          keyboard_wander::OverlayEntry e{};
          e.key_hash = keyboard_wander::fnv1a64(reading.data(), reading.size());
          e.text_off = static_cast<uint32_t>(pool.size());
          e.text_len = static_cast<uint16_t>(text.size());
          e.score_delta_x100 = delta_x100;
          e.action = action;
          e.style_mask = style_mask;
          e.flags = 0;
          pool.append(text);
          rows.push_back(e);
        }
        std::sort(rows.begin(), rows.end(),
                  [](const auto& a, const auto& b) { return a.key_hash < b.key_hash; });
        uint32_t table0_off = 64u;
        uint32_t raw_end = table0_off + static_cast<uint32_t>(rows.size() * sizeof(keyboard_wander::OverlayEntry));
        uint32_t strpool_off = (raw_end + 63u) & ~63u;
        keyboard_wander::FkDictHeader hdr{};
        std::memcpy(hdr.magic, keyboard_wander::kFkDictMagic, 8);
        hdr.format_version = keyboard_wander::kFkDictFormatVersion;
        hdr.min_abi_version = 3u;
        hdr.kind = kind;
        hdr.table0_offset = table0_off;
        hdr.table0_count = static_cast<uint32_t>(rows.size());
        hdr.strpool_offset = strpool_off;
        hdr.strpool_size = static_cast<uint32_t>(pool.size());
        std::ofstream out(path, std::ios::binary);
        out.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
        out.write(reinterpret_cast<const char*>(rows.data()),
                  static_cast<std::streamsize>(rows.size() * sizeof(keyboard_wander::OverlayEntry)));
        std::vector<char> pad(strpool_off - raw_end, 0);
        if (!pad.empty()) out.write(pad.data(), static_cast<std::streamsize>(pad.size()));
        out.write(pool.data(), static_cast<std::streamsize>(pool.size()));
      };

      // 1) TopicPack priority: higher-priority pack (prio=10, delta=100) beats lower-priority pack (prio=1, delta=900)
      const char* kLowProt = "/tmp/fk_test_i17_lowprot.fkdict";
      const char* kHighProt = "/tmp/fk_test_i17_highprot.fkdict";
      const char* kLongOv = "/tmp/fk_test_i17_long9.fkdict";
      const char* kBigramTest = "/tmp/fk_test_i17_ngram.fkdict";

      writeOv2(kLowProt, keyboard_wander::kFkDictKindTopicPack, {
          {"ㄐㄧㄣ-ㄊㄧㄢ", "金天", 900, keyboard_wander::kOverlayActionProtectTop1, 0u},
      });
      writeOv2(kHighProt, keyboard_wander::kFkDictKindTopicPack, {
          {"ㄐㄧㄣ-ㄊㄧㄢ", "筋天", 100, keyboard_wander::kOverlayActionProtectTop1, 0u},
      });
      // 9-syllable sentence (> ReadingGrid::kMaximumSpanLength = 8): 我是星際戰士的隊長
      writeOv2(kLongOv, keyboard_wander::kFkDictKindTopicPack, {
          {"ㄨㄛˇ-ㄕˋ-ㄒㄧㄥ-ㄐㄧˋ-ㄓㄢˋ-ㄕˋ-ㄉㄜ˙-ㄉㄨㄟˋ-ㄓㄤˇ", "我是星際戰神特攻隊長", 500,
           keyboard_wander::kOverlayActionProtectTop1, 0u},
      });
      // NgramTable strongly favoring 我 -> 今天 (+6.0) vs 我 -> 筋天 (-3.0)
      {
        std::vector<keyboard_wander::NgramEdge> edges;
        auto pushE = [&](const char* prev, const char* cur, int16_t sc) {
          keyboard_wander::NgramEdge e{};
          e.prev_hash = keyboard_wander::fnv1a64(prev, std::strlen(prev));
          e.cur_hash = keyboard_wander::fnv1a64(cur, std::strlen(cur));
          e.chat_x100 = sc;
          e.formal_x100 = sc;
          edges.push_back(e);
        };
        pushE("我", "今天", 600);
        pushE("我", "筋天", -300);
        std::sort(edges.begin(), edges.end(), [](const auto& a, const auto& b) {
          return a.prev_hash < b.prev_hash || (a.prev_hash == b.prev_hash && a.cur_hash < b.cur_hash);
        });
        keyboard_wander::FkDictHeader hdr{};
        std::memcpy(hdr.magic, keyboard_wander::kFkDictMagic, 8);
        hdr.format_version = keyboard_wander::kFkDictFormatVersion;
        hdr.min_abi_version = 4u;
        hdr.kind = keyboard_wander::kFkDictKindNgram;
        hdr.table0_offset = 64u;
        hdr.table0_count = static_cast<uint32_t>(edges.size());
        hdr.strpool_offset = 64u + static_cast<uint32_t>(edges.size() * sizeof(keyboard_wander::NgramEdge));
        hdr.strpool_size = 0u;
        std::ofstream out(kBigramTest, std::ios::binary);
        out.write(reinterpret_cast<const char*>(&hdr), sizeof(hdr));
        out.write(reinterpret_cast<const char*>(edges.data()),
                  static_cast<std::streamsize>(edges.size() * sizeof(keyboard_wander::NgramEdge)));
      }

      fk_asset_ref_t low_ref{kLowProt, -1, 0, 0};
      fk_asset_ref_t high_ref{kHighProt, -1, 0, 0};
      fk_asset_ref_t long_ref{kLongOv, -1, 0, 0};
      fk_asset_ref_t ng_ref{kBigramTest, -1, 0, 0};

      check(fk_engine_mount_pack(eng, "i17_low", &low_ref, 1, 100) == FK_OK,
            "Issue #17h: mount lower-priority PROTECT pack");
      check(fk_engine_mount_pack(eng, "i17_high", &high_ref, 10, 100) == FK_OK,
            "Issue #17h: mount higher-priority PROTECT pack");
      fk_engine_reset(eng);
      auto rPrio = typeKeys(eng, "rup wu0");
      check(rPrio.candidate_count > 0 && std::strcmp(rPrio.candidates[0].text, "筋天") == 0,
            "Issue #17h: higher-priority TopicPack PROTECT (prio=10) beats lower-priority (prio=1, larger delta)");

      // 2) Multi-segment PROTECT_TOP1 survives BOTH NgramTable (+6.0 opposing edge) AND user_db_ boost!
      check(fk_engine_load_ngram_table(eng, &ng_ref) == FK_OK,
            "Issue #17h: load opposing NgramTable");
      fk_engine_import_user_boost(eng, "zh", "ji3rup wu0 cp3cl3", "我今天很好", 20u);
      fk_engine_reset(eng);
      auto rBigramProt = typeKeys(eng, "ji3rup wu0 cp3cl3");
      check(rBigramProt.candidate_count > 0 &&
                std::strcmp(rBigramProt.candidates[0].text, "我筋天很好") == 0,
            "Issue #17h: multi-segment PROTECT_TOP1 survives opposing Bigram (+6.0) & user_db boost");
      fk_engine_clear_ngram_table(eng);
      fk_engine_remove_user_boost(eng, "zh", "ji3rup wu0 cp3cl3", "我今天很好");
      fk_engine_unmount_pack(eng, "i17_low");
      fk_engine_unmount_pack(eng, "i17_high");

      // 3) >8-syllable .fkdict fallback still works for 9-syllable sentence
      check(fk_engine_mount_pack(eng, "i17_long9", &long_ref, 5, 100) == FK_OK,
            "Issue #17h: mount 9-syllable >kMaximumSpanLength TopicPack");
      fk_engine_reset(eng);
      auto rLong9 = typeKeys(eng, "ji3g4vu/ ru4504g42k72jo45;3");
      check(rLong9.candidate_count > 0 &&
                std::strcmp(rLong9.candidates[0].text, "我是星際戰神特攻隊長") == 0,
            "Issue #17h: >8-syllable .fkdict full-sentence fallback matches 9-syllable phrase");
      fk_engine_unmount_pack(eng, "i17_long9");

      std::remove(kLowProt);
      std::remove(kHighProt);
      std::remove(kLongOv);
      std::remove(kBigramTest);
    }
  }

  // 17. Batch 1 fail-closed checks: oversized learned event drops instead of blocking queue,
  //     and replayBuffer() resets cleanly on subsequent keystrokes.
  {
    fk_engine_reset(eng);
    fk_engine_set_armor_mode(eng, 0);
    // Drain any pre-existing queued learned events first
    {
      char drain[2048];
      while (fk_engine_pop_learned_event(eng, drain, sizeof(drain)) > 0) {}
    }
    // Select short word first, then long phrase -> LIFO queue top is oversized, next is short.
    // Wait: queue is LIFO (popLastRecorded), so record long phrase FIRST if FIFO or LAST if LIFO;
    // push a normal event, then push an oversized user phrase event so tiny buffer hits the oversized one first!
    auto selectIdx0 = [&](const char* keys) {
      fk_engine_reset(eng);
      auto r = typeKeys(eng, keys);
      if (r.candidate_count > 0) {
        fk_key_event_t ev{};
        ev.struct_size = sizeof(ev);
        ev.event_type = FK_KEY_SELECT_CANDIDATE;
        ev.keycode = 0;
        fk_response_t resp{};
        fk_engine_process_key(eng, &ev, &resp);
      }
    };
    const std::string kShortLine = "短詞 ㄐㄧㄢˋ-ㄇㄢˋ\n";
    check(fk_engine_set_user_phrases(eng, kShortLine.data(), kShortLine.size()) == FK_OK,
          "F4: load short test phrase");
    selectIdx0("ji3");      // normal short event pushed first
    const std::string kLongWord(100, 'Z');
    const std::string kLongLine = kLongWord + " ㄐㄧㄢˋ-ㄇㄢˋ-ㄘㄜˋ-ㄘˊ\n";
    check(fk_engine_set_user_phrases(eng, kLongLine.data(), kLongLine.size()) == FK_OK,
          "F4: load oversized test phrase");
    // ㄐㄧㄢˋ(ru04) ㄇㄢˋ(a04) ㄘㄜˋ(hk4) ㄘˊ(h6)
    selectIdx0("ru04a04hk4h6");

    // Verify tiny buffer (64 B) drops the oversized event with FK_ERR_OOM, AND never stalls forever
    char tiny[64];
    int oomCount = 0;
    int okCount = 0;
    for (int i = 0; i < 8; ++i) {
      int32_t rc = fk_engine_pop_learned_event(eng, tiny, sizeof(tiny));
      if (rc == FK_ERR_OOM) {
        oomCount++;
      } else if (rc > 0) {
        okCount++;
      } else if (rc == 0) {
        break;
      } else {
        check(false, "F4: unexpected error code from popLearnedEvent");
        break;
      }
    }
    check(oomCount >= 1, "F4: tiny buffer observed FK_ERR_OOM on oversized learned event");
    check(okCount >= 1, "F4: shorter queued event popped cleanly after oversized drop");

    // Drain remaining and verify F5 replayBuffer() leaves engine healthy after clearUserPhrases
    {
      char drain[2048];
      while (fk_engine_pop_learned_event(eng, drain, sizeof(drain)) > 0) {}
    }
    fk_engine_clear_user_phrases(eng);
    fk_engine_reset(eng);
    auto rReplay = typeKeys(eng, "ji3");
    check(rReplay.candidate_count > 0, "F5: engine accepts input cleanly after clearUserPhrases replay");
  }

  fk_engine_destroy(eng);
  std::printf("\n=== test_keyboard_wander_core summary: %d failures ===\n", g_failures);
  return g_failures == 0 ? 0 : 1;
}
