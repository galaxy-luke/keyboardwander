#ifndef KEYBOARD_WANDER_OPENCC_BRIDGE_HPP_
#define KEYBOARD_WANDER_OPENCC_BRIDGE_HPP_

#include <memory>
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
    data_dir_ = std::move(dir);
    unload();
  }

  bool setMode(fk_opencc_mode_t mode) {
    if (mode == FK_OPENCC_OFF) {
      mode_ = FK_OPENCC_OFF;
      unload();
      return true;
    }
    if (!ensureLoaded(mode)) {
      // Never leave mode_ armed if loading failed (prevents 34 disk-opens + exception unwinds per keystroke!)
      mode_ = FK_OPENCC_OFF;
      return false;
    }
    mode_ = mode;
    return true;
  }

  fk_opencc_mode_t mode() const { return mode_; }
  bool isLoaded() const { return loaded_mode_ != FK_OPENCC_OFF; }

  std::string convert(const std::string& input) {
    if (mode_ == FK_OPENCC_OFF || input.empty()) return input;
    std::string out;
    if (!convertWithModeChecked(mode_, input, &out)) {
      // Latch OFF if reload after trimMemory failed so subsequent keystrokes stay fast
      mode_ = FK_OPENCC_OFF;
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
#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
    if (!ensureLoaded(mode)) return false;
    try {
      *out = converter_->Convert(input);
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

  std::string convertWithMode(fk_opencc_mode_t mode, const std::string& input) {
    std::string out;
    return convertWithModeChecked(mode, input, &out) ? out : input;
  }

  void unload() {
#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
    converter_.reset();
#endif
    loaded_mode_ = FK_OPENCC_OFF;
  }

 private:
  static const char* configFilename(fk_opencc_mode_t mode) {
    switch (mode) {
      case FK_OPENCC_TW_TO_S: return "tw2s.json";
      case FK_OPENCC_TW_TO_SP: return "tw2sp.json";
      case FK_OPENCC_S_TO_TW: return "s2tw.json";
      case FK_OPENCC_S_TO_TWP: return "s2twp.json";
      default: return nullptr;
    }
  }

  bool ensureLoaded(fk_opencc_mode_t mode) {
    if (loaded_mode_ == mode) return true;
    unload();
#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
    const char* cfg = configFilename(mode);
    if (!cfg || data_dir_.empty()) return false;
    try {
      std::string full_path = data_dir_;
      if (!full_path.empty() && full_path.back() != '/') full_path.push_back('/');
      full_path += cfg;
      converter_ = std::make_unique<opencc::SimpleConverter>(full_path);
      loaded_mode_ = mode;
      return true;
    } catch (...) {
      converter_.reset();
      loaded_mode_ = FK_OPENCC_OFF;
      return false;
    }
#else
    (void)mode;
    return false;
#endif
  }

  std::string data_dir_;
  fk_opencc_mode_t mode_ = FK_OPENCC_OFF;
  fk_opencc_mode_t loaded_mode_ = FK_OPENCC_OFF;
#ifdef KEYBOARD_WANDER_ENABLE_OPENCC
  std::unique_ptr<opencc::SimpleConverter> converter_;
#endif
};

}  // namespace keyboard_wander

#endif  // KEYBOARD_WANDER_OPENCC_BRIDGE_HPP_
