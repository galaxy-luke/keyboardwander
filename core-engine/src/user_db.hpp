#ifndef FONGKEY_USER_DB_HPP_
#define FONGKEY_USER_DB_HPP_

#include <cstdint>
#include <string>
#include <unordered_map>

namespace fongkey {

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

  // Returns boost count (0 if unseen).
  virtual uint32_t querySelectionBoost(const std::string& ns, const std::string& key,
                                       const std::string& phrase) const = 0;

  virtual void clearMemoryCache() = 0;
};

class InMemoryUserDb final : public IUserDb {
 public:
  static constexpr size_t kMaxEntries = 2048;

  UserDbMode mode() const override { return UserDbMode::kMemory; }
  uint32_t schemaVersion() const override { return 1u; }
  void setLearningFrozen(bool frozen) override { frozen_ = frozen; }
  bool isLearningFrozen() const override { return frozen_; }

  void recordSelection(const std::string& ns, const std::string& key,
                       const std::string& phrase) override {
    if (frozen_) return;
    std::string k;
    k.reserve(ns.size() + key.size() + phrase.size() + 2);
    k.append(ns).push_back('\x1f');
    k.append(key).push_back('\x1f');
    k.append(phrase);
    auto it = counts_.find(k);
    if (it != counts_.end()) {
      it->second += 1u;
      return;
    }
    if (counts_.size() >= kMaxEntries) {
      // Evict lowest-frequency entries (<=1) first instead of wiping 100% of learned history!
      for (auto iter = counts_.begin(); iter != counts_.end(); ) {
        if (iter->second <= 1u) {
          iter = counts_.erase(iter);
        } else {
          ++iter;
        }
      }
      if (counts_.size() >= kMaxEntries) {
        // Decay all counts by half and drop zeros
        for (auto iter = counts_.begin(); iter != counts_.end(); ) {
          iter->second >>= 1u;
          if (iter->second == 0u) iter = counts_.erase(iter);
          else ++iter;
        }
      }
    }
    counts_.emplace(std::move(k), 1u);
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

  void clearMemoryCache() override { counts_.clear(); }

 private:
  bool frozen_ = false;
  std::unordered_map<std::string, uint32_t> counts_;
};

}  // namespace fongkey

#endif  // FONGKEY_USER_DB_HPP_
