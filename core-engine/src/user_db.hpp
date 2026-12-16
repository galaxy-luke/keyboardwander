#ifndef KEYBOARD_WANDER_USER_DB_HPP_
#define KEYBOARD_WANDER_USER_DB_HPP_

#include <cstdint>
#include <string>
#include <unordered_map>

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

  // Returns boost count (0 if unseen).
  virtual uint32_t querySelectionBoost(const std::string& ns, const std::string& key,
                                       const std::string& phrase) const = 0;

  virtual void clearMemoryCache() = 0;
};

class InMemoryUserDb final : public IUserDb {
 public:
  static constexpr size_t kMaxEntries = 4096;

  UserDbMode mode() const override { return mode_; }
  void setMode(UserDbMode mode) override { mode_ = mode; }
  uint32_t schemaVersion() const override { return 1u; }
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
    auto it = counts_.find(k);
    if (it != counts_.end()) {
      it->second += 1u;
    } else {
      evictIfNeeded();
      counts_.emplace(std::move(k), 1u);
    }
    has_pending_ = true;
    pending_ns_ = ns;
    pending_key_ = key;
    pending_phrase_ = phrase;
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
      if (count > it->second) it->second = count;
      return;
    }
    if (counts_.size() >= kMaxEntries) evictIfNeeded();
    counts_.emplace(std::move(k), count);
  }

  bool popLastRecorded(std::string* out_ns, std::string* out_key,
                       std::string* out_phrase) override {
    if (!has_pending_) return false;
    has_pending_ = false;
    if (out_ns) *out_ns = std::move(pending_ns_);
    if (out_key) *out_key = std::move(pending_key_);
    if (out_phrase) *out_phrase = std::move(pending_phrase_);
    pending_ns_.clear();
    pending_key_.clear();
    pending_phrase_.clear();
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

  void clearMemoryCache() override {
    counts_.clear();
    has_pending_ = false;
    pending_ns_.clear();
    pending_key_.clear();
    pending_phrase_.clear();
  }

 private:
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
  }

  UserDbMode mode_ = UserDbMode::kMemory;
  bool frozen_ = false;
  std::unordered_map<std::string, uint32_t> counts_;
  bool has_pending_ = false;
  std::string pending_ns_;
  std::string pending_key_;
  std::string pending_phrase_;
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_USER_DB_HPP_
