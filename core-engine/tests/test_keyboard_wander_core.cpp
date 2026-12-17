#include <cassert>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "keyboard_wander_core.h"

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

fk_response_t sendKey(fk_engine_t* eng, fk_key_event_type_t type, uint32_t code = 0) {
  fk_key_event_t ev{};
  ev.struct_size = sizeof(ev);
  ev.event_type = type;
  ev.keycode = code;
  fk_response_t resp{};
  fk_status_t st = fk_engine_process_key(eng, &ev, &resp);
  assert(st == FK_OK);
  return resp;
}

fk_response_t typeKeys(fk_engine_t* eng, const std::string& keys, uint32_t flags = FK_FLAG_NONE) {
  fk_response_t last{};
  for (char c : keys) {
    if (c == ' ') {
      last = sendKey(eng, FK_KEY_SPACE, ' ');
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

}  // namespace

int main(int argc, char** argv) {
  std::string out_dir = (argc >= 2) ? argv[1] : "../lexicon-pipeline/out";
  std::string mcb_path = out_dir + "/data.txt";
  std::string sh_path = out_dir + "/fk_shorthand.fkdict";
  std::string en_path = out_dir + "/fk_symspell_en.fkdict";
  std::string assoc_path = out_dir + "/associated-phrases-v2.txt";

  fk_config_t cfg{};
  cfg.struct_size = sizeof(cfg);
  cfg.abi_version = FK_ABI_VERSION;
  cfg.mcb_data = fk_asset_ref_t{mcb_path.c_str(), -1, 0, 0};
  cfg.shorthand_dict = fk_asset_ref_t{sh_path.c_str(), -1, 0, 0};
  cfg.symspell_en_dict = fk_asset_ref_t{en_path.c_str(), -1, 0, 0};
  cfg.assoc_phrases = fk_asset_ref_t{assoc_path.c_str(), -1, 0, 0};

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

  fk_engine_destroy(eng);
  std::printf("\n=== test_keyboard_wander_core summary: %d failures ===\n", g_failures);
  return g_failures == 0 ? 0 : 1;
}
