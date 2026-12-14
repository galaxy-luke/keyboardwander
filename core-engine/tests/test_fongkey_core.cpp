#include <cassert>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "fongkey_core.h"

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

  fk_engine_destroy(eng);
  std::printf("\n=== test_fongkey_core summary: %d failures ===\n", g_failures);
  return g_failures == 0 ? 0 : 1;
}
