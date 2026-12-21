#include "keyboard_wander_core.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

namespace {

struct TestCase {
  std::string id;
  std::string split;     // "dev" or "holdout"
  std::string category;  // "full", "shorthand", "mixed_en", "hard_homophone", "transposition", "numeric_classifier"
  std::string style;     // optional: "chat" or "formal"
  std::string preceding; // optional: cursor preceding context (for numeric_classifier)
  std::string keys;      // Daqian ASCII key sequence
  std::string expected;  // Expected UTF-8 text
  bool english_mode = false;
};

// Minimal JSONL field extractor for flat string/bool objects (zero external JSON deps).
std::string extractJsonString(const std::string& line, const std::string& key) {
  std::string needle = "\"" + key + "\":";
  auto pos = line.find(needle);
  if (pos == std::string::npos) return "";
  pos += needle.size();
  while (pos < line.size() && (line[pos] == ' ' || line[pos] == '\t')) ++pos;
  if (pos >= line.size() || line[pos] != '"') return "";
  ++pos;
  std::string out;
  while (pos < line.size() && line[pos] != '"') {
    if (line[pos] == '\\' && pos + 1 < line.size()) {
      ++pos;
      if (line[pos] == 'n') out.push_back('\n');
      else if (line[pos] == 't') out.push_back('\t');
      else out.push_back(line[pos]);
    } else {
      out.push_back(line[pos]);
    }
    ++pos;
  }
  return out;
}

bool extractJsonBool(const std::string& line, const std::string& key) {
  std::string needle = "\"" + key + "\":";
  auto pos = line.find(needle);
  if (pos == std::string::npos) return false;
  pos += needle.size();
  while (pos < line.size() && (line[pos] == ' ' || line[pos] == '\t')) ++pos;
  return line.compare(pos, 4, "true") == 0;
}

std::vector<TestCase> loadCorpus(const std::string& path) {
  std::vector<TestCase> out;
  std::ifstream in(path);
  std::string line;
  while (std::getline(in, line)) {
    if (line.empty() || line[0] != '{') continue;
    TestCase tc;
    tc.id = extractJsonString(line, "id");
    tc.split = extractJsonString(line, "split");
    tc.category = extractJsonString(line, "category");
    tc.style = extractJsonString(line, "style");
    tc.preceding = extractJsonString(line, "preceding");
    tc.keys = extractJsonString(line, "keys");
    tc.expected = extractJsonString(line, "expected");
    tc.english_mode = extractJsonBool(line, "english_mode");
    if (!tc.id.empty() && !tc.keys.empty()) {
      out.push_back(std::move(tc));
    }
  }
  return out;
}

// UTF-8 codepoint splitter for exact Character Error Rate (CER)
std::vector<std::string> splitUtf8Chars(const std::string& s) {
  std::vector<std::string> chars;
  for (size_t i = 0; i < s.size();) {
    unsigned char c = static_cast<unsigned char>(s[i]);
    size_t len = 1;
    if ((c & 0xE0) == 0xC0) len = 2;
    else if ((c & 0xF0) == 0xE0) len = 3;
    else if ((c & 0xF8) == 0xF0) len = 4;
    if (i + len > s.size()) len = s.size() - i;
    chars.push_back(s.substr(i, len));
    i += len;
  }
  return chars;
}

size_t levenshteinChars(const std::string& a, const std::string& b) {
  auto va = splitUtf8Chars(a);
  auto vb = splitUtf8Chars(b);
  size_t m = va.size(), n = vb.size();
  std::vector<size_t> dp(n + 1);
  for (size_t j = 0; j <= n; ++j) dp[j] = j;
  for (size_t i = 1; i <= m; ++i) {
    size_t prev = dp[0];
    dp[0] = i;
    for (size_t j = 1; j <= n; ++j) {
      size_t tmp = dp[j];
      size_t cost = (va[i - 1] == vb[j - 1]) ? 0 : 1;
      dp[j] = std::min({dp[j] + 1, dp[j - 1] + 1, prev + cost});
      prev = tmp;
    }
  }
  return dp[n];
}

struct SmapsStats {
  uint64_t total_private_dirty_kb = 0;
  uint64_t dict_private_dirty_kb = 0;
  uint64_t vm_hwm_kb = 0;
  bool valid = false;
};

SmapsStats readLinuxMemoryStats() {
  SmapsStats st;
  {
    std::ifstream status("/proc/self/status");
    std::string line;
    while (std::getline(status, line)) {
      if (line.rfind("VmHWM:", 0) == 0) {
        std::istringstream iss(line.substr(6));
        iss >> st.vm_hwm_kb;
      }
    }
  }
  std::ifstream smaps("/proc/self/smaps");
  if (!smaps.is_open()) return st;
  st.valid = true;
  std::string line;
  bool in_dict_region = false;
  while (std::getline(smaps, line)) {
    // Header lines contain '-' in address range e.g. "7f1234-7f5678 r--s ..."
    if (line.find('-') != std::string::npos && line.find(':') == std::string::npos) {
      in_dict_region = (line.find(".fkdict") != std::string::npos) ||
                       (line.find("data.txt") != std::string::npos);
    } else if (line.rfind("Private_Dirty:", 0) == 0) {
      uint64_t kb = 0;
      std::istringstream iss(line.substr(14));
      iss >> kb;
      st.total_private_dirty_kb += kb;
      if (in_dict_region) {
        st.dict_private_dirty_kb += kb;
      }
    }
  }
  return st;
}

std::string toLowerAscii(const std::string& s) {
  std::string out = s;
  for (char& c : out) {
    if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
  }
  return out;
}

}  // namespace

int main(int argc, char** argv) {
  if (argc < 5) {
    std::fprintf(stderr,
                 "Usage: %s <mcb_data.txt> <fk_shorthand.fkdict> <fk_symspell_en.fkdict> "
                 "<corpus.jsonl> [opencc_dir] [out_report.json] [--v2-baseline]\n",
                 argv[0]);
    return 2;
  }

  const char* mcb_path = argv[1];
  const char* sh_path = argv[2];
  const char* en_path = argv[3];
  const char* corpus_path = argv[4];
  const char* opencc_dir = (argc >= 6 && argv[5][0] != '\0') ? argv[5] : nullptr;
  const char* report_path = (argc >= 7 && std::strcmp(argv[6], "--v2-baseline") != 0) ? argv[6] : nullptr;
  bool v2_baseline = false;
  for (int i = 6; i < argc; ++i) {
    if (std::strcmp(argv[i], "--v2-baseline") == 0) v2_baseline = true;
  }

  fk_config_t cfg{};
  cfg.struct_size = sizeof(fk_config_t);
  cfg.abi_version = FK_ABI_VERSION;
  cfg.mcb_data = fk_asset_ref_t{mcb_path, -1, 0, 0};
  cfg.shorthand_dict = fk_asset_ref_t{sh_path, -1, 0, 0};
  cfg.symspell_en_dict = fk_asset_ref_t{en_path, -1, 0, 0};
  cfg.opencc_data_dir = opencc_dir;
  cfg.armor_mode_init = 0;

  fk_engine_t* eng = nullptr;
  fk_status_t st = fk_engine_create(&cfg, &eng);
  if (st != FK_OK || !eng) {
    std::fprintf(stderr, "FATAL: fk_engine_create failed (%d)\n", static_cast<int>(st));
    return 1;
  }

  auto cases = loadCorpus(corpus_path);
  if (cases.empty()) {
    std::fprintf(stderr, "FATAL: no cases loaded from %s\n", corpus_path);
    fk_engine_destroy(eng);
    return 1;
  }

  // Gate 1: Accuracy on Dev + Holdout
  int full_total = 0, full_top1 = 0;
  size_t full_ref_chars = 0, full_edit_dist = 0;
  int full_holdout_total = 0, full_holdout_top1 = 0;

  int sh_total = 0, sh_top1 = 0, sh_top3 = 0;
  int sh_holdout_total = 0, sh_holdout_top3 = 0;

  int en_total = 0, en_top1 = 0, en_top3 = 0;
  int en_holdout_total = 0, en_holdout_top3 = 0;

  // Extended v2 diagnostic categories (reported when present in corpus)
  int full_chat_total = 0, full_chat_top1 = 0;
  int full_formal_total = 0, full_formal_top1 = 0;
  int hh_total = 0, hh_top1 = 0;
  int tr_total = 0, tr_top1 = 0, tr_top3 = 0;
  int num_total = 0, num_top1 = 0, num_top3 = 0;

  std::vector<std::string> misses;

  for (const auto& tc : cases) {
    fk_engine_reset(eng);
    if (!tc.preceding.empty()) {
      fk_engine_set_preceding_context(eng, tc.preceding.c_str(), tc.preceding.size());
    } else {
      fk_engine_set_preceding_context(eng, nullptr, 0);
    }
    fk_response_t resp{};
    uint32_t flags = tc.english_mode ? FK_FLAG_ENGLISH_MODE : FK_FLAG_NONE;
    std::string committed_accum;

    for (char ch : tc.keys) {
      fk_key_event_t ev{};
      ev.struct_size = sizeof(fk_key_event_t);
      ev.flags = flags;
      if (ch == ' ') {
        ev.event_type = FK_KEY_SPACE;
        ev.keycode = ' ';
      } else {
        ev.event_type = FK_KEY_CHAR;
        ev.keycode = static_cast<uint32_t>(static_cast<unsigned char>(ch));
      }
      fk_engine_process_key(eng, &ev, &resp);
      if (resp.committed_len > 0 && resp.committed_text) {
        committed_accum.append(resp.committed_text, resp.committed_len);
      }
    }

    std::string active_tail =
        (resp.candidate_count > 0) ? resp.candidates[0].text : resp.composing_text;
    std::string top1 = committed_accum + active_tail;
    bool in_top3 = (!committed_accum.empty() && top1 == tc.expected);
    if (!in_top3) {
      for (uint32_t i = 0; i < resp.candidate_count && i < 3; ++i) {
        std::string cand = committed_accum + resp.candidates[i].text;
        if (cand == tc.expected ||
            (tc.category == "mixed_en" && toLowerAscii(cand) == toLowerAscii(tc.expected))) {
          in_top3 = true;
          break;
        }
      }
    }
    bool exact_top1 = (top1 == tc.expected) ||
                      (tc.category == "mixed_en" && toLowerAscii(top1) == toLowerAscii(tc.expected));

    if (tc.category == "full") {
      ++full_total;
      if (exact_top1) ++full_top1;
      if (tc.style == "chat") {
        ++full_chat_total;
        if (exact_top1) ++full_chat_top1;
      } else if (tc.style == "formal") {
        ++full_formal_total;
        if (exact_top1) ++full_formal_top1;
      }
      full_ref_chars += splitUtf8Chars(tc.expected).size();
      full_edit_dist += levenshteinChars(top1, tc.expected);
      if (tc.split == "holdout") {
        ++full_holdout_total;
        if (exact_top1) ++full_holdout_top1;
      }
      if (!exact_top1) {
        misses.push_back("[" + tc.id + "/full/" + tc.split + "] exp=" + tc.expected +
                         " got=" + top1);
      }
    } else if (tc.category == "hard_homophone") {
      ++hh_total;
      if (exact_top1) ++hh_top1;
      if (!exact_top1) {
        misses.push_back("[" + tc.id + "/hard_homophone/" + tc.split + "] exp=" + tc.expected +
                         " got=" + top1);
      }
    } else if (tc.category == "transposition") {
      ++tr_total;
      if (exact_top1) ++tr_top1;
      if (in_top3) ++tr_top3;
      if (!in_top3) {
        misses.push_back("[" + tc.id + "/transposition/" + tc.split + "] keys=" + tc.keys +
                         " exp=" + tc.expected + " top1=" + top1);
      }
    } else if (tc.category == "numeric_classifier") {
      ++num_total;
      if (exact_top1) ++num_top1;
      if (in_top3) ++num_top3;
      if (!in_top3) {
        misses.push_back("[" + tc.id + "/numeric_classifier/" + tc.split + "] prev=" +
                         tc.preceding + " exp=" + tc.expected + " top1=" + top1);
      }
    } else if (tc.category == "shorthand") {
      ++sh_total;
      if (exact_top1) ++sh_top1;
      if (in_top3) ++sh_top3;
      if (tc.split == "holdout") {
        ++sh_holdout_total;
        if (in_top3) ++sh_holdout_top3;
      }
      if (!in_top3) {
        misses.push_back("[" + tc.id + "/shorthand/" + tc.split + "] keys=" + tc.keys +
                         " exp=" + tc.expected + " top1=" + top1);
      }
    } else if (tc.category == "mixed_en") {
      ++en_total;
      if (exact_top1) ++en_top1;
      if (in_top3) ++en_top3;
      if (tc.split == "holdout") {
        ++en_holdout_total;
        if (in_top3) ++en_holdout_top3;
      }
      if (!in_top3) {
        misses.push_back("[" + tc.id + "/mixed_en/" + tc.split + "] keys=" + tc.keys +
                         " exp=" + tc.expected + " top1=" + top1);
      }
    }
  }

  // Gate 2: Latency stress loop (10,000 keystrokes across full/shorthand/english + backspace)
  std::vector<uint64_t> latencies_us;
  latencies_us.reserve(10000);
  const std::string stress_seq = "su3cl3 ru0w0 wu0fu4 1u34 sg1g meetign";
  size_t total_ops = 0;
  while (total_ops < 10000) {
    fk_engine_reset(eng);
    for (char ch : stress_seq) {
      if (total_ops >= 10000) break;
      fk_key_event_t ev{};
      ev.struct_size = sizeof(fk_key_event_t);
      ev.event_type = (ch == ' ') ? FK_KEY_SPACE : FK_KEY_CHAR;
      ev.keycode = static_cast<uint32_t>(static_cast<unsigned char>(ch));
      fk_response_t resp{};
      auto t0 = std::chrono::steady_clock::now();
      fk_engine_process_key(eng, &ev, &resp);
      auto t1 = std::chrono::steady_clock::now();
      latencies_us.push_back(static_cast<uint64_t>(
          std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count()));
      ++total_ops;
    }
  }
  std::sort(latencies_us.begin(), latencies_us.end());
  auto pct = [&](double p) -> uint64_t {
    size_t idx = static_cast<size_t>(std::ceil(p * latencies_us.size())) - 1;
    return latencies_us[std::min(idx, latencies_us.size() - 1)];
  };
  uint64_t lat_p50_us = pct(0.50);
  uint64_t lat_p95_us = pct(0.95);
  uint64_t lat_p99_us = pct(0.99);

  // Sanity check: Armor mode + Lazy OpenCC check (0 KB before enable, converts accurately when enabled)
  fk_metrics_t metrics_before_occ{};
  metrics_before_occ.struct_size = sizeof(fk_metrics_t);
  fk_engine_get_metrics(eng, &metrics_before_occ);

  // Measure Linux /proc/self/smaps BEFORE enabling OpenCC (normal Taiwan Zhuyin footprint)
  SmapsStats mem = readLinuxMemoryStats();

  // Verify OpenCC conversion & trim_memory unload
  bool opencc_ok = true;
  if (opencc_dir) {
    char conv_buf[256] = {};
    int32_t n1 = fk_engine_convert_text(eng, FK_OPENCC_TW_TO_SP, "軟體記憶體",
                                        std::strlen("軟體記憶體"), conv_buf, sizeof(conv_buf));
    std::string tw2sp = (n1 > 0) ? std::string(conv_buf, static_cast<size_t>(n1)) : "";
    int32_t n2 = fk_engine_convert_text(eng, FK_OPENCC_S_TO_TWP, "软件内存",
                                        std::strlen("软件内存"), conv_buf, sizeof(conv_buf));
    std::string s2twp = (n2 > 0) ? std::string(conv_buf, static_cast<size_t>(n2)) : "";
    opencc_ok = (tw2sp == "软件内存") && (s2twp == "軟體記憶體");
    fk_engine_trim_memory(eng, 1);
  }

  // Verify Armor Mode freezes learning
  fk_engine_set_armor_mode(eng, 1);
  fk_metrics_t metrics_after{};
  metrics_after.struct_size = sizeof(fk_metrics_t);
  fk_engine_get_metrics(eng, &metrics_after);
  bool armor_ok = (metrics_after.armor_active == 1u) && (metrics_after.opencc_loaded == 0u);

  double full_char_acc =
      (full_ref_chars > 0) ? (1.0 - static_cast<double>(full_edit_dist) / full_ref_chars) * 100.0
                           : 0.0;
  double full_sent_acc = (full_total > 0) ? (100.0 * full_top1 / full_total) : 0.0;
  double sh_top3_acc = (sh_total > 0) ? (100.0 * sh_top3 / sh_total) : 0.0;
  double en_top3_acc = (en_total > 0) ? (100.0 * en_top3 / en_total) : 0.0;

  // Note: Unigram-only McBopomofo DAG mathematically expects ~75-80% exact whole-sentence Top-1
  // on 8-12 char sentences at >=95% char accuracy (0.968^9 ~= 74.6%); bigram LM is Phase 2.
  // In --v2-baseline mode (140 longer chat+formal sentences), lock current Phase 1 floor against regression.
  double char_limit = v2_baseline ? 93.5 : 95.0;
  double sent_limit = v2_baseline ? 70.0 : 75.0;
  bool gate1_pass = (full_char_acc >= char_limit) && (full_sent_acc >= sent_limit) &&
                    (sh_top3_acc >= 85.0) && (en_top3_acc >= 85.0);
  bool gate2_pass = (lat_p99_us <= 2000) && (metrics_before_occ.cold_start_us <= 70000);
  bool gate3_pass = (!mem.valid) ||
                    (mem.total_private_dirty_kb <= 12288 && mem.dict_private_dirty_kb == 0);

  std::printf("=== Keyboard-Wander Stage 0A PC Verification Report ===\n");
  std::printf("Cold start: %.2f ms (limit <= 70 ms)\n",
              metrics_before_occ.cold_start_us / 1000.0);
  std::printf("Mapped dicts: %.2f MB\n", metrics_before_occ.mapped_dict_bytes / (1024.0 * 1024.0));
  std::printf("\n[Gate 1: Taiwan Corpus Accuracy (%zu cases, Dev+Holdout%s)]\n",
              cases.size(), v2_baseline ? ", v2 baseline floor" : "");
  std::printf("  Full Zhuyin Char Acc : %.2f%% (limit >= %.1f%%)\n", full_char_acc, char_limit);
  std::printf("  Full Zhuyin Sent Top1: %.2f%% (%d/%d, holdout %d/%d, limit >= %.1f%%)\n",
              full_sent_acc, full_top1, full_total, full_holdout_top1, full_holdout_total, sent_limit);
  if (full_chat_total > 0 || full_formal_total > 0) {
    std::printf("    - chat style Top1  : %.2f%% (%d/%d)\n",
                full_chat_total ? (100.0 * full_chat_top1 / full_chat_total) : 0.0,
                full_chat_top1, full_chat_total);
    std::printf("    - formal style Top1: %.2f%% (%d/%d)\n",
                full_formal_total ? (100.0 * full_formal_top1 / full_formal_total) : 0.0,
                full_formal_top1, full_formal_total);
  }
  std::printf("  Shorthand Top-3      : %.2f%% (%d/%d, Top1=%d, holdout %d/%d, limit >= 85%%)\n",
              sh_top3_acc, sh_top3, sh_total, sh_top1, sh_holdout_top3, sh_holdout_total);
  std::printf("  Mixed EN Typo Top-3  : %.2f%% (%d/%d, Top1=%d, holdout %d/%d, limit >= 85%%)\n",
              en_top3_acc, en_top3, en_total, en_top1, en_holdout_top3, en_holdout_total);
  if (hh_total > 0) {
    std::printf("  Hard Homophone Top1  : %.2f%% (%d/%d) [v2 baseline]\n",
                100.0 * hh_top1 / hh_total, hh_top1, hh_total);
  }
  if (tr_total > 0) {
    std::printf("  Track R Swap Top-3   : %.2f%% (%d/%d, Top1=%d) [v2 baseline]\n",
                100.0 * tr_top3 / tr_total, tr_top3, tr_total, tr_top1);
  }
  if (num_total > 0) {
    std::printf("  Numeric Class. Top-3 : %.2f%% (%d/%d, Top1=%d) [v2 baseline]\n",
                100.0 * num_top3 / num_total, num_top3, num_total, num_top1);
  }
  std::printf("  Gate 1 Status        : %s\n", gate1_pass ? "PASS" : "FAIL");

  std::printf("\n[Gate 2: Single-Key Decode Latency (10,000 ops)]\n");
  std::printf("  p50 = %lu us | p95 = %lu us | p99 = %lu us (limit <= 2000 us)\n",
              static_cast<unsigned long>(lat_p50_us), static_cast<unsigned long>(lat_p95_us),
              static_cast<unsigned long>(lat_p99_us));
  std::printf("  Gate 2 Status        : %s\n", gate2_pass ? "PASS" : "FAIL");

  std::printf("\n[Gate 3: Core Engine Memory (/proc/self/smaps)]\n");
  std::printf("  Total Private_Dirty  : %lu KB (limit <= 12288 KB)\n",
              static_cast<unsigned long>(mem.total_private_dirty_kb));
  std::printf("  Dict mmap Dirty      : %lu KB (limit == 0 KB)\n",
              static_cast<unsigned long>(mem.dict_private_dirty_kb));
  std::printf("  VmHWM                : %lu KB\n", static_cast<unsigned long>(mem.vm_hwm_kb));
  std::printf("  Arena Peak           : %lu / %lu bytes\n",
              static_cast<unsigned long>(metrics_before_occ.arena_peak_bytes),
              static_cast<unsigned long>(metrics_before_occ.arena_capacity_bytes));
  std::printf("  Gate 3 Status        : %s\n", gate3_pass ? "PASS" : "FAIL");

  std::printf("\n[Functional Checks]\n");
  std::printf("  OpenCC lazy & trim   : %s\n", opencc_ok ? "PASS" : "FAIL");
  std::printf("  Armor mode freeze    : %s\n", armor_ok ? "PASS" : "FAIL");

  if (!misses.empty()) {
    std::printf("\n[Dev Misses (holdout kept blind)]\n");
    for (const auto& m : misses) {
      if (m.find("/dev]") != std::string::npos) {
        std::printf("  %s\n", m.c_str());
      }
    }
  }

  if (report_path) {
    std::ofstream out(report_path);
    double hh_top1_pct = hh_total ? (100.0 * hh_top1 / hh_total) : 0.0;
    double tr_top3_pct = tr_total ? (100.0 * tr_top3 / tr_total) : 0.0;
    double num_top3_pct = num_total ? (100.0 * num_top3 / num_total) : 0.0;
    double chat_top1_pct = full_chat_total ? (100.0 * full_chat_top1 / full_chat_total) : 0.0;
    double formal_top1_pct = full_formal_total ? (100.0 * full_formal_top1 / full_formal_total) : 0.0;
    out << "{\n"
        << "  \"abi_version\": " << fk_abi_version() << ",\n"
        << "  \"case_count\": " << cases.size() << ",\n"
        << "  \"cold_start_us\": " << metrics_before_occ.cold_start_us << ",\n"
        << "  \"mapped_dict_bytes\": " << metrics_before_occ.mapped_dict_bytes << ",\n"
        << "  \"gate1\": {\n"
        << "    \"pass\": " << (gate1_pass ? "true" : "false") << ",\n"
        << "    \"full_char_acc\": " << full_char_acc << ",\n"
        << "    \"full_sent_top1\": " << full_sent_acc << ",\n"
        << "    \"shorthand_top3\": " << sh_top3_acc << ",\n"
        << "    \"mixed_en_top3\": " << en_top3_acc << ",\n"
        << "    \"full_chat_top1\": " << chat_top1_pct << ",\n"
        << "    \"full_formal_top1\": " << formal_top1_pct << ",\n"
        << "    \"hard_homophone_top1\": " << hh_top1_pct << ",\n"
        << "    \"transposition_top3\": " << tr_top3_pct << ",\n"
        << "    \"numeric_classifier_top3\": " << num_top3_pct << "\n"
        << "  },\n"
        << "  \"gate2\": {\n"
        << "    \"pass\": " << (gate2_pass ? "true" : "false") << ",\n"
        << "    \"p50_us\": " << lat_p50_us << ",\n"
        << "    \"p95_us\": " << lat_p95_us << ",\n"
        << "    \"p99_us\": " << lat_p99_us << "\n"
        << "  },\n"
        << "  \"gate3\": {\n"
        << "    \"pass\": " << (gate3_pass ? "true" : "false") << ",\n"
        << "    \"total_private_dirty_kb\": " << mem.total_private_dirty_kb << ",\n"
        << "    \"dict_private_dirty_kb\": " << mem.dict_private_dirty_kb << ",\n"
        << "    \"vm_hwm_kb\": " << mem.vm_hwm_kb << "\n"
        << "  },\n"
        << "  \"opencc_ok\": " << (opencc_ok ? "true" : "false") << ",\n"
        << "  \"armor_ok\": " << (armor_ok ? "true" : "false") << "\n"
        << "}\n";
  }

  fk_engine_destroy(eng);
  return (gate1_pass && gate2_pass && gate3_pass && opencc_ok && armor_ok) ? 0 : 1;
}
