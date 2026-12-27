#ifndef KEYBOARD_WANDER_USER_DB_HPP_
#define KEYBOARD_WANDER_USER_DB_HPP_

#include <algorithm>
#include <cstdint>
#include <deque>
#include <string>
#include <unordered_map>
#include <utility>
#include <vector>

namespace keyboard_wander {

enum class UserDbMode : uint32_t {
  kMemory = 0,
  kReadOnly = 1,
  kReadWriteEncrypted = 2,
};

// Forward-compatible storage SPI.
// Stage 0 uses InMemoryUserDb (0 plaintext bytes ever written to disk).
// Stage 1 drops in SqlCipherUserDb behind this exact interface (and adapts rime::Db).
class IUserDb {
 public:
  static constexpr const char* kNsZhSyl = "zh_syl";
  static constexpr const char* kNsZhCtx = "zh_ctx";

  virtual ~IUserDb() = default;

  virtual UserDbMode mode() const = 0;
  virtual uint32_t schemaVersion() const = 0;
  virtual void setLearningFrozen(bool frozen) = 0;
  virtual bool isLearningFrozen() const = 0;

  // Records a user selection boost (key = reading or shorthand key, value = chosen phrase).
  // Strictly no-op when isLearningFrozen() == true (password/OTP/incognito armor).
  virtual void recordSelection(const std::string& ns, const std::string& key,
                               const std::string& phrase) = 0;

  // Bulk-hydrates persisted encrypted boost entries on hot-mount (e.g. after ACTION_USER_UNLOCKED).
  virtual void importSelection(const std::string& ns, const std::string& key,
                               const std::string& phrase, uint32_t count) = 0;

  // Updates reported persistence mode (kMemory / kReadOnly / kReadWriteEncrypted).
  virtual void setMode(UserDbMode mode) = 0;

  // Pops the most recently recorded non-frozen learning event for encrypted write-through.
  virtual bool popLastRecorded(std::string* out_ns, std::string* out_key,
                               std::string* out_phrase) = 0;

  // Returns serialized byte length (excluding NUL) of the next pending event, or 0 if empty.
  virtual size_t peekLastRecordedSerializedSize() const { return 0u; }

  // Returns boost count (0 if unseen).
  virtual uint32_t querySelectionBoost(const std::string& ns, const std::string& key,
                                       const std::string& phrase) const = 0;

  // Returns up to max_results (phrase, count) pairs matching exact (ns, key), sorted by count desc.
  virtual std::vector<std::pair<std::string, uint32_t>> queryByNsKey(
      const std::string& ns, const std::string& key, size_t max_results) const = 0;

  // Fast O(1) presence check for an indexed namespace (e.g. skip chain search when zh_ctx is empty).
  virtual bool hasAnyInNs(const std::string& ns) const = 0;

  // Removes one persisted/learned boost entry (no-op when frozen or absent).
  virtual bool removeSelection(const std::string& ns, const std::string& key,
                               const std::string& phrase) = 0;

  virtual void clearMemoryCache() = 0;
};

class InMemoryUserDb final : public IUserDb {
 public:
  static constexpr size_t kMaxEntries = 8192;
  static constexpr size_t kMaxPendingEvents = 32;

  UserDbMode mode() const override { return mode_; }
  void setMode(UserDbMode mode) override { mode_ = mode; }
  uint32_t schemaVersion() const override { return 2u; }
  void setLearningFrozen(bool frozen) override { frozen_ = frozen; }
  bool isLearningFrozen() const override { return frozen_; }

  void recordSelection(const std::string& ns, const std::string& key,
                       const std::string& phrase) override {
    if (frozen_ || ns.empty() || key.empty() || phrase.empty()) return;
    std::string k;
    k.reserve(ns.size() + key.size() + phrase.size() + 2);
    k.append(ns).push_back('\x1f');
    k.append(key).push_back('\x1f');
    k.append(phrase);
    uint32_t new_cnt = 1u;
    auto it = counts_.find(k);
    if (it != counts_.end()) {
      it->second += 1u;
      new_cnt = it->second;
    } else {
      evictIfNeeded();
      counts_.emplace(std::move(k), 1u);
      if (ns == kNsZhCtx) ++zh_ctx_entry_count_;
    }
    updateCtxIndex(ns, key, phrase, new_cnt);
    if (pending_queue_.size() >= kMaxPendingEvents) {
      pending_queue_.pop_front();
    }
    pending_queue_.push_back(PendingEvent{ns, key, phrase});
  }

  void importSelection(const std::string& ns, const std::string& key,
                       const std::string& phrase, uint32_t count) override {
    if (ns.empty() || key.empty() || phrase.empty() || count == 0u) return;
    std::string k;
    k.reserve(ns.size() + key.size() + phrase.size() + 2);
    k.append(ns).push_back('\x1f');
    k.append(key).push_back('\x1f');
    k.append(phrase);
    auto it = counts_.find(k);
    if (it != counts_.end()) {
      if (count > it->second) {
        it->second = count;
        updateCtxIndex(ns, key, phrase, count);
      }
      return;
    }
    if (counts_.size() >= kMaxEntries) evictIfNeeded();
    counts_.emplace(std::move(k), count);
    if (ns == kNsZhCtx) ++zh_ctx_entry_count_;
    updateCtxIndex(ns, key, phrase, count);
  }

  size_t peekLastRecordedSerializedSize() const override {
    if (pending_queue_.empty()) return 0u;
    const auto& last = pending_queue_.back();
    return last.ns.size() + 1u + last.key.size() + 1u + last.phrase.size();
  }

  bool popLastRecorded(std::string* out_ns, std::string* out_key,
                       std::string* out_phrase) override {
    if (pending_queue_.empty()) return false;
    PendingEvent last = std::move(pending_queue_.back());
    pending_queue_.pop_back();
    if (out_ns) *out_ns = std::move(last.ns);
    if (out_key) *out_key = std::move(last.key);
    if (out_phrase) *out_phrase = std::move(last.phrase);
    return true;
  }

  uint32_t querySelectionBoost(const std::string& ns, const std::string& key,
                               const std::string& phrase) const override {
    if (counts_.empty()) return 0u;
    std::string k;
    k.reserve(ns.size() + key.size() + phrase.size() + 2);
    k.append(ns).push_back('\x1f');
    k.append(key).push_back('\x1f');
    k.append(phrase);
    auto it = counts_.find(k);
    return (it == counts_.end()) ? 0u : it->second;
  }

  std::vector<std::pair<std::string, uint32_t>> queryByNsKey(
      const std::string& ns, const std::string& key, size_t max_results) const override {
    if (ctx_index_.empty() || max_results == 0u || ns.empty() || key.empty()) return {};
    std::string idx_key;
    idx_key.reserve(ns.size() + 1u + key.size());
    idx_key.append(ns).push_back('\x1f');
    idx_key.append(key);
    auto it = ctx_index_.find(idx_key);
    if (it == ctx_index_.end() || it->second.empty()) return {};
    auto out = it->second;
    std::sort(out.begin(), out.end(), [](const auto& a, const auto& b) {
      if (a.second != b.second) return a.second > b.second;
      return a.first < b.first;
    });
    if (out.size() > max_results) out.resize(max_results);
    return out;
  }

  bool hasAnyInNs(const std::string& ns) const override {
    if (ns == kNsZhCtx) return zh_ctx_entry_count_ > 0u;
    return !ctx_index_.empty();
  }

  bool removeSelection(const std::string& ns, const std::string& key,
                       const std::string& phrase) override {
    if (frozen_ || ns.empty() || key.empty() || phrase.empty()) return false;
    std::string k;
    k.reserve(ns.size() + key.size() + phrase.size() + 2);
    k.append(ns).push_back('\x1f');
    k.append(key).push_back('\x1f');
    k.append(phrase);
    auto it = counts_.find(k);
    if (it == counts_.end()) return false;
    counts_.erase(it);
    if (ns == kNsZhCtx && zh_ctx_entry_count_ > 0u) --zh_ctx_entry_count_;
    if (isIndexedNs(ns)) {
      std::string idx_key;
      idx_key.reserve(ns.size() + 1u + key.size());
      idx_key.append(ns).push_back('\x1f');
      idx_key.append(key);
      auto cit = ctx_index_.find(idx_key);
      if (cit != ctx_index_.end()) {
        auto& vec = cit->second;
        vec.erase(std::remove_if(vec.begin(), vec.end(),
                                 [&](const auto& kv) { return kv.first == phrase; }),
                  vec.end());
        if (vec.empty()) ctx_index_.erase(cit);
      }
    }
    pending_queue_.erase(
        std::remove_if(pending_queue_.begin(), pending_queue_.end(),
                       [&](const PendingEvent& e) {
                         return e.ns == ns && e.key == key && e.phrase == phrase;
                       }),
        pending_queue_.end());
    return true;
  }

  void clearMemoryCache() override {
    counts_.clear();
    ctx_index_.clear();
    pending_queue_.clear();
    zh_ctx_entry_count_ = 0u;
  }

 private:
  struct PendingEvent {
    std::string ns;
    std::string key;
    std::string phrase;
  };

  static bool isIndexedNs(const std::string& ns) {
    return ns == "ctx1" || ns == "ctx2" || ns == kNsZhSyl || ns == kNsZhCtx;
  }

  void updateCtxIndex(const std::string& ns, const std::string& key,
                      const std::string& phrase, uint32_t new_cnt) {
    if (!isIndexedNs(ns)) return;
    std::string idx_key;
    idx_key.reserve(ns.size() + 1u + key.size());
    idx_key.append(ns).push_back('\x1f');
    idx_key.append(key);
    auto& vec = ctx_index_[std::move(idx_key)];
    for (auto& kv : vec) {
      if (kv.first == phrase) {
        kv.second = new_cnt;
        return;
      }
    }
    if (vec.size() >= 24u) {
      auto min_it = std::min_element(vec.begin(), vec.end(),
                                     [](const auto& a, const auto& b) { return a.second < b.second; });
      if (min_it != vec.end() && new_cnt >= min_it->second) {
        *min_it = std::make_pair(phrase, new_cnt);
      }
      return;
    }
    vec.emplace_back(phrase, new_cnt);
  }

  void rebuildCtxIndexFromCounts() {
    ctx_index_.clear();
    zh_ctx_entry_count_ = 0u;
    for (const auto& kv : counts_) {
      size_t p1 = kv.first.find('\x1f');
      if (p1 == std::string::npos) continue;
      std::string ns = kv.first.substr(0, p1);
      if (!isIndexedNs(ns)) continue;
      if (ns == kNsZhCtx) ++zh_ctx_entry_count_;
      size_t p_last = kv.first.rfind('\x1f');
      if (p_last != std::string::npos && p_last > p1) {
        std::string key = kv.first.substr(p1 + 1u, p_last - p1 - 1u);
        std::string phrase = kv.first.substr(p_last + 1u);
        updateCtxIndex(ns, key, phrase, kv.second);
      }
    }
  }

  void evictIfNeeded() {
    if (counts_.size() < kMaxEntries) return;
    for (auto iter = counts_.begin(); iter != counts_.end(); ) {
      if (iter->second <= 1u) {
        iter = counts_.erase(iter);
      } else {
        ++iter;
      }
    }
    if (counts_.size() >= kMaxEntries) {
      for (auto iter = counts_.begin(); iter != counts_.end(); ) {
        iter->second >>= 1u;
        if (iter->second == 0u) iter = counts_.erase(iter);
        else ++iter;
      }
    }
    // Prune any queued events whose composite key was evicted from counts_.
    pending_queue_.erase(
        std::remove_if(pending_queue_.begin(), pending_queue_.end(),
                       [&](const PendingEvent& e) {
                         std::string k;
                         k.reserve(e.ns.size() + e.key.size() + e.phrase.size() + 2u);
                         k.append(e.ns).push_back('\x1f');
                         k.append(e.key).push_back('\x1f');
                         k.append(e.phrase);
                         return counts_.find(k) == counts_.end();
                       }),
        pending_queue_.end());
    rebuildCtxIndexFromCounts();
  }

  UserDbMode mode_ = UserDbMode::kMemory;
  bool frozen_ = false;
  size_t zh_ctx_entry_count_ = 0u;
  std::unordered_map<std::string, uint32_t> counts_;
  std::unordered_map<std::string, std::vector<std::pair<std::string, uint32_t>>> ctx_index_;
  std::deque<PendingEvent> pending_queue_;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_USER_DB_HPP_
