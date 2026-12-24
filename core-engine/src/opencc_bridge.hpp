#ifndef KEYBOARD_WANDER_OPENCC_BRIDGE_HPP_
#define KEYBOARD_WANDER_OPENCC_BRIDGE_HPP_

#include <atomic>
#include <memory>
#include <mutex>
#include <string>

#include "keyboard_wander_core.h"

#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
#include "SimpleConverter.hpp"
#endif

namespace keyboard_wander {

// Lazy-loaded OpenCC wrapper.
// Holds 0 bytes of OpenCC dictionary RAM while mode == FK_OPENCC_OFF.
// Unloads immediately on unload() / trim_memory().
class OpenCcBridge {
 public:
  void setDataDir(std::string dir) {
    std::lock_guard<std::mutex> lk(mu_);
    data_dir_ = std::move(dir);
    unloadLocked();
  }

  bool setMode(fk_opencc_mode_t mode) {
    if (mode == FK_OPENCC_OFF && mode_.load(std::memory_order_acquire) == FK_OPENCC_OFF) {
      return true;
    }
    std::lock_guard<std::mutex> lk(mu_);
    if (mode == FK_OPENCC_OFF) {
      // Redundant OFF -> OFF on focus switch must NOT evict cached voice/translate s2tw converter;
      // only unload on an active Simplified -> Traditional toggle (or under trim_memory()).
      if (mode_.load(std::memory_order_relaxed) == FK_OPENCC_OFF) return true;
      mode_.store(FK_OPENCC_OFF, std::memory_order_release);
      unloadLocked();
      return true;
    }
    if (!ensurePrimaryLoaded(mode)) {
      // Never leave mode_ armed if loading failed (prevents 34 disk-opens + exception unwinds per keystroke!)
      mode_.store(FK_OPENCC_OFF, std::memory_order_release);
      return false;
    }
    mode_.store(mode, std::memory_order_release);
    return true;
  }

  fk_opencc_mode_t mode() const { return mode_.load(std::memory_order_acquire); }
  bool isLoaded() const {
    std::lock_guard<std::mutex> lk(mu_);
    return loaded_mode_ != FK_OPENCC_OFF || aux_loaded_mode_ != FK_OPENCC_OFF;
  }

  std::string convert(const std::string& input) {
    const fk_opencc_mode_t m = mode_.load(std::memory_order_acquire);
    if (m == FK_OPENCC_OFF || input.empty()) return input;
    std::lock_guard<std::mutex> lk(mu_);
    const fk_opencc_mode_t locked_m = mode_.load(std::memory_order_relaxed);
    if (locked_m == FK_OPENCC_OFF) return input;
    std::string out;
    if (!convertWithModeLocked(locked_m, input, &out)) {
      // Latch OFF if reload after trimMemory failed so subsequent keystrokes stay fast
      mode_.store(FK_OPENCC_OFF, std::memory_order_release);
      return input;
    }
    return out;
  }

  bool convertWithModeChecked(fk_opencc_mode_t mode, const std::string& input, std::string* out) {
    if (!out) return false;
    if (mode == FK_OPENCC_OFF || input.empty()) {
      *out = input;
      return true;
    }
    std::lock_guard<std::mutex> lk(mu_);
    return convertWithModeLocked(mode, input, out);
  }

  std::string convertWithMode(fk_opencc_mode_t mode, const std::string& input) {
    std::string out;
    return convertWithModeChecked(mode, input, &out) ? out : input;
  }

  void unload() {
    std::lock_guard<std::mutex> lk(mu_);
    unloadLocked();
  }

 private:
  void unloadLocked() {
#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
    converter_.reset();
    aux_converter_.reset();
#endif
    loaded_mode_ = FK_OPENCC_OFF;
    aux_loaded_mode_ = FK_OPENCC_OFF;
  }

  bool convertWithModeLocked(fk_opencc_mode_t mode, const std::string& input, std::string* out) {
#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
    opencc::SimpleConverter* conv = getOrLoadConverter(mode);
    if (!conv) return false;
    try {
      *out = conv->Convert(input);
      return true;
    } catch (...) {
      return false;
    }
#else
    (void)mode;
    *out = input;
    return false;
#endif
  }
  static const char* configFilename(fk_opencc_mode_t mode) {
    switch (mode) {
      case FK_OPENCC_TW_TO_S: return "tw2s.json";
      case FK_OPENCC_TW_TO_SP: return "tw2sp.json";
      case FK_OPENCC_S_TO_TW: return "s2tw.json";
      case FK_OPENCC_S_TO_TWP: return "s2twp.json";
      default: return nullptr;
    }
  }

#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
  std::unique_ptr<opencc::SimpleConverter> loadConverter(fk_opencc_mode_t mode) const {
    const char* cfg = configFilename(mode);
    if (!cfg || data_dir_.empty()) return nullptr;
    try {
      std::string full_path = data_dir_;
      if (!full_path.empty() && full_path.back() != '/') full_path.push_back('/');
      full_path += cfg;
      return std::make_unique<opencc::SimpleConverter>(full_path);
    } catch (...) {
      return nullptr;
    }
  }

  opencc::SimpleConverter* getOrLoadConverter(fk_opencc_mode_t mode) {
    if (loaded_mode_ == mode && converter_) return converter_.get();
    if (aux_loaded_mode_ == mode && aux_converter_) return aux_converter_.get();
    // If primary is empty or matches active mode_, populate primary slot.
    if (!converter_ || mode == mode_.load(std::memory_order_relaxed)) {
      converter_ = loadConverter(mode);
      loaded_mode_ = converter_ ? mode : FK_OPENCC_OFF;
      return converter_.get();
    }
    // Otherwise cache reverse/secondary lookups (e.g. s2tw in Simplified Mode) in aux slot
    // so we NEVER evict and reload tw2s/tw2sp twice per keystroke!
    aux_converter_ = loadConverter(mode);
    aux_loaded_mode_ = aux_converter_ ? mode : FK_OPENCC_OFF;
    return aux_converter_.get();
  }
#endif

  bool ensurePrimaryLoaded(fk_opencc_mode_t mode) {
    if (loaded_mode_ == mode) return true;
#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
    if (aux_loaded_mode_ == mode && aux_converter_) {
      std::swap(converter_, aux_converter_);
      std::swap(loaded_mode_, aux_loaded_mode_);
      return true;
    }
    converter_ = loadConverter(mode);
    loaded_mode_ = converter_ ? mode : FK_OPENCC_OFF;
    return converter_ != nullptr;
#else
    (void)mode;
    return false;
#endif
  }

  mutable std::mutex mu_;
  std::string data_dir_;
  std::atomic<fk_opencc_mode_t> mode_{FK_OPENCC_OFF};
  fk_opencc_mode_t loaded_mode_ = FK_OPENCC_OFF;
  fk_opencc_mode_t aux_loaded_mode_ = FK_OPENCC_OFF;
#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
  std::unique_ptr<opencc::SimpleConverter> converter_;
  std::unique_ptr<opencc::SimpleConverter> aux_converter_;
#endif
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_OPENCC_BRIDGE_HPP_
