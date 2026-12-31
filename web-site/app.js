(() => {
  const i18nT = (key, vars, fallback) => {
    if (window.KWI18n && typeof window.KWI18n.t === "function") {
      return window.KWI18n.t(key, vars, fallback);
    }
    const raw = fallback !== undefined ? fallback : key;
    if (!vars || typeof vars !== "object") return raw;
    return String(raw).replace(/\{([a-zA-Z0-9_]+)\}/g, (m, k) =>
      Object.prototype.hasOwnProperty.call(vars, k) ? String(vars[k]) : m,
    );
  };

  const prefersReducedMotion = () =>
    Boolean(window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches);
  const smoothBehavior = () => (prefersReducedMotion() ? "auto" : "smooth");

  const setBackgroundInert = (activeOverlay, inert) => {
    const bgSelectors = ".beta-banner, .site-header, main, .site-footer, #kofiFloatBtn, #langFloatDock, #langMenu";
    document.querySelectorAll(bgSelectors).forEach((el) => {
      if (el === activeOverlay || el.contains(activeOverlay)) return;
      if (inert) {
        if (!el.hasAttribute("inert")) {
          el.setAttribute("inert", "");
          el.dataset.kwInertOwner = activeOverlay.id || "overlay";
        }
      } else if (el.dataset.kwInertOwner === (activeOverlay.id || "overlay")) {
        el.removeAttribute("inert");
        delete el.dataset.kwInertOwner;
      }
    });
  };

  const getFocusableIn = (container) =>
    Array.from(
      container.querySelectorAll(
        'button:not([disabled]), [href], input:not([disabled]):not([tabindex="-1"]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
      ),
    ).filter((el) => el.offsetParent !== null && !el.closest("[hidden]"));

  const trapFocusKeydown = (container, e) => {
    if (e.key !== "Tab") return;
    const focusable = getFocusableIn(container);
    if (focusable.length === 0) {
      e.preventDefault();
      return;
    }
    const first = focusable[0];
    const last = focusable[focusable.length - 1];
    const active = document.activeElement;
    if (e.shiftKey) {
      if (active === first || !container.contains(active)) {
        e.preventDefault();
        last.focus();
      }
    } else if (active === last || !container.contains(active)) {
      e.preventDefault();
      first.focus();
    }
  };

  // 0. Dismissible Closed-Beta Announcement Banner
  const betaBanner = document.getElementById("betaBanner");
  const betaBannerClose = document.getElementById("betaBannerClose");
  if (betaBanner) {
    const bannerVer = betaBanner.getAttribute("data-banner-version") || "1";
    const bannerKey = "keyboardwander_beta_banner_dismissed";
    try {
      if (localStorage.getItem(bannerKey) === bannerVer) {
        betaBanner.hidden = true;
      }
    } catch {}
    if (betaBannerClose) {
      betaBannerClose.addEventListener("click", () => {
        betaBanner.hidden = true;
        try { localStorage.setItem(bannerKey, bannerVer); } catch {}
      });
    }
  }

  // 1. Theme Toggle: default to "light" (Breeze Mint), optional "dark" (Deep Sea Teal)
  const root = document.documentElement;
  const saved = (() => {
    try { return localStorage.getItem("keyboardwander_web_theme"); } catch { return null; }
  })();
  const initialTheme = saved === "dark" ? "dark" : "light";
  root.setAttribute("data-theme", initialTheme);

  const toggleBtn = document.getElementById("themeToggle");
  if (toggleBtn) {
    const toggleLabelEl = document.getElementById("themeToggleLabel") || toggleBtn;
    const syncLabel = () => {
      const cur = root.getAttribute("data-theme") === "dark" ? "dark" : "light";
      const label = cur === "dark"
        ? i18nT("ui.theme_light", null, "海鹽薄荷")
        : i18nT("ui.theme_dark", null, "深海靜青");
      toggleLabelEl.textContent = label;
      toggleBtn.setAttribute("title", label);
    };
    syncLabel();
    document.addEventListener("kw:langchange", syncLabel);
    toggleBtn.addEventListener("click", () => {
      const cur = root.getAttribute("data-theme") === "dark" ? "dark" : "light";
      const next = cur === "dark" ? "light" : "dark";
      root.setAttribute("data-theme", next);
      try { localStorage.setItem("keyboardwander_web_theme", next); } catch {}
      syncLabel();
    });
  }

  // 1a. Mobile Hamburger Quick-Jump Menu (<= 860px)
  const mobileMenuBtn = document.getElementById("mobileMenuBtn");
  const mobileNavDrawer = document.getElementById("mobileNavDrawer");
  const mobileMenuClose = document.getElementById("mobileMenuClose");
  if (mobileMenuBtn && mobileNavDrawer) {
    const syncMenuAria = () => {
      const isOpen = !mobileNavDrawer.hidden;
      mobileMenuBtn.setAttribute(
        "aria-label",
        isOpen
          ? i18nT("ui.menu_close", null, "關閉快速導覽選單")
          : i18nT("ui.menu_open", null, "開啟快速導覽選單"),
      );
    };
    document.addEventListener("kw:langchange", syncMenuAria);
    const closeMobileNav = (restoreFocus = false) => {
      if (mobileNavDrawer.hidden) return;
      mobileNavDrawer.hidden = true;
      mobileMenuBtn.classList.remove("is-open");
      mobileMenuBtn.setAttribute("aria-expanded", "false");
      mobileMenuBtn.setAttribute("aria-label", i18nT("ui.menu_open", null, "開啟快速導覽選單"));
      document.body.style.overflow = "";
      setBackgroundInert(mobileNavDrawer, false);
      if (restoreFocus) mobileMenuBtn.focus();
    };
    const openMobileNav = () => {
      mobileNavDrawer.hidden = false;
      mobileMenuBtn.classList.add("is-open");
      mobileMenuBtn.setAttribute("aria-expanded", "true");
      mobileMenuBtn.setAttribute("aria-label", i18nT("ui.menu_close", null, "關閉快速導覽選單"));
      document.body.style.overflow = "hidden";
      setBackgroundInert(mobileNavDrawer, true);
      if (mobileMenuClose) mobileMenuClose.focus();
    };
    mobileMenuBtn.addEventListener("click", () => {
      if (mobileNavDrawer.hidden) openMobileNav();
      else closeMobileNav(true);
    });
    if (mobileMenuClose) {
      mobileMenuClose.addEventListener("click", () => closeMobileNav(true));
    }
    mobileNavDrawer.addEventListener("click", (e) => {
      if (e.target === mobileNavDrawer) closeMobileNav(true);
    });
    mobileNavDrawer.querySelectorAll("a[href^='#']").forEach((link) => {
      link.addEventListener("click", () => closeMobileNav(false));
    });
    document.addEventListener("keydown", (e) => {
      if (mobileNavDrawer.hidden) return;
      if (e.key === "Escape") closeMobileNav(true);
      else trapFocusKeydown(mobileNavDrawer, e);
    });
    window.addEventListener("resize", () => {
      if (window.innerWidth > 860 && !mobileNavDrawer.hidden) closeMobileNav(false);
    });
  }

  // 1b. Screenshot Lightbox Gallery
  const lightbox = document.getElementById("shotLightbox");
  const lightboxImg = document.getElementById("lightboxImg");
  const lightboxCaption = document.getElementById("lightboxCaption");
  const lightboxClose = document.getElementById("lightboxClose");
  if (lightbox && lightboxImg && lightboxCaption && lightboxClose) {
    let lightboxTrigger = null;
    const closeLightbox = () => {
      lightbox.hidden = true;
      lightboxImg.src = "";
      lightboxImg.alt = "";
      lightboxCaption.textContent = "";
      setBackgroundInert(lightbox, false);
      if (lightboxTrigger && typeof lightboxTrigger.focus === "function") {
        lightboxTrigger.focus();
      }
      lightboxTrigger = null;
    };
    const openLightbox = (img, captionText, trigger) => {
      lightboxTrigger = trigger || document.activeElement;
      lightboxImg.src = img.getAttribute("src") || img.currentSrc || img.src;
      lightboxImg.alt = img.alt || captionText;
      lightboxCaption.textContent = captionText;
      lightbox.hidden = false;
      setBackgroundInert(lightbox, true);
      lightboxClose.focus();
    };
    document.querySelectorAll(".shot-card").forEach((card) => {
      const img = card.querySelector("img");
      const cap = card.querySelector("figcaption");
      if (!img) return;
      const getLabel = () => (cap ? cap.textContent.trim() : "") || img.alt || "";
      card.addEventListener("click", () => openLightbox(img, getLabel(), card));
      card.addEventListener("keydown", (e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          openLightbox(img, getLabel(), card);
        }
      });
    });
    lightboxClose.addEventListener("click", closeLightbox);
    lightbox.addEventListener("click", (e) => {
      if (e.target === lightbox) closeLightbox();
    });
    document.addEventListener("keydown", (e) => {
      if (lightbox.hidden) return;
      if (e.key === "Escape") closeLightbox();
      else trapFocusKeydown(lightbox, e);
    });
  }

  // 1c. Crypto Network Tabs (EVM / TRON / Solana)
  const cryptoTabs = Array.from(document.querySelectorAll("[data-crypto-tab]"));
  const cryptoPanels = document.querySelectorAll("[data-crypto-panel]");
  if (cryptoTabs.length && cryptoPanels.length) {
    const activateCryptoTab = (tab, moveFocus = false) => {
      const key = tab.getAttribute("data-crypto-tab");
      cryptoTabs.forEach((t) => {
        const active = t === tab;
        t.classList.toggle("is-active", active);
        t.setAttribute("aria-selected", active ? "true" : "false");
        t.setAttribute("tabindex", active ? "0" : "-1");
      });
      cryptoPanels.forEach((panel) => {
        panel.hidden = panel.getAttribute("data-crypto-panel") !== key;
      });
      if (moveFocus) tab.focus();
    };
    cryptoTabs.forEach((tab, idx) => {
      tab.setAttribute("tabindex", tab.classList.contains("is-active") ? "0" : "-1");
      tab.addEventListener("click", () => activateCryptoTab(tab, false));
      tab.addEventListener("keydown", (e) => {
        let nextIdx = -1;
        if (e.key === "ArrowRight") nextIdx = (idx + 1) % cryptoTabs.length;
        else if (e.key === "ArrowLeft") nextIdx = (idx - 1 + cryptoTabs.length) % cryptoTabs.length;
        else if (e.key === "Home") nextIdx = 0;
        else if (e.key === "End") nextIdx = cryptoTabs.length - 1;
        if (nextIdx >= 0) {
          e.preventDefault();
          activateCryptoTab(cryptoTabs[nextIdx], true);
        }
      });
    });
  }

  // 1d. One-click Copy Buttons (e.g. USDT Sponsorship Addresses & Beta Group URL)
  document.querySelectorAll("[data-copy-target], [data-copy-text]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const literal = btn.getAttribute("data-copy-text");
      const targetId = btn.getAttribute("data-copy-target");
      const statusId = btn.getAttribute("data-copy-status");
      const targetEl = targetId ? document.getElementById(targetId) : null;
      const statusEl = statusId ? document.getElementById(statusId) : null;
      const text = literal ? literal.trim() : (targetEl ? targetEl.textContent.trim() : "");
      if (!text) return;

      let copied = false;
      try {
        if (navigator.clipboard && navigator.clipboard.writeText) {
          await navigator.clipboard.writeText(text);
          copied = true;
        }
      } catch {}

      if (!copied) {
        try {
          const ta = document.createElement("textarea");
          ta.value = text;
          ta.setAttribute("readonly", "");
          ta.style.position = "fixed";
          ta.style.opacity = "0";
          document.body.appendChild(ta);
          ta.select();
          copied = document.execCommand("copy");
          document.body.removeChild(ta);
        } catch {}
      }

      if (statusEl) {
        const okMsg = btn.getAttribute("data-copy-ok") || i18nT("ui.copy_wallet_ok", null, "已複製錢包地址 ✓");
        const failMsg = btn.getAttribute("data-copy-fail") || i18nT("ui.copy_wallet_fail", null, "請長按上方地址手動複製");
        statusEl.textContent = copied ? okMsg : failMsg;
        clearTimeout(btn._copyTimer);
        btn._copyTimer = setTimeout(() => {
          statusEl.textContent = "";
        }, 3600);
      }
    });
  });

  // 1e. Mobile Swipe-Card Carousels (for dense reference tables; desktop remains untouched tables)
  document.querySelectorAll(".table-wrap.swipe-cards").forEach((wrap) => {
    const tbody = wrap.querySelector("tbody");
    if (!tbody) return;
    const cards = Array.from(tbody.querySelectorAll(":scope > tr"));
    const total = cards.length;
    if (total <= 1) return;

    const getLabel = () => wrap.getAttribute("data-swipe-label") || i18nT("ui.swipe_default_label", null, "卡片");
    const bar = document.createElement("div");
    bar.className = "swipe-hint-bar";

    const hint = document.createElement("span");
    hint.className = "swipe-hint-text";
    const arrow = document.createElement("span");
    arrow.className = "swipe-arrow";
    arrow.setAttribute("aria-hidden", "true");
    arrow.textContent = "⇄";
    const hintText = document.createElement("span");
    hintText.textContent = i18nT("ui.swipe_hint", { label: getLabel() }, "左右滑動瀏覽{label}");
    hint.append(arrow, hintText);

    const nav = document.createElement("div");
    nav.className = "swipe-nav";

    const prevBtn = document.createElement("button");
    prevBtn.type = "button";
    prevBtn.className = "swipe-nav-btn";
    prevBtn.setAttribute("aria-label", i18nT("ui.swipe_prev", { label: getLabel() }, "上一張{label}"));
    prevBtn.textContent = "‹";

    const counter = document.createElement("span");
    counter.className = "swipe-counter";
    counter.textContent = `1 / ${total}`;

    const nextBtn = document.createElement("button");
    nextBtn.type = "button";
    nextBtn.className = "swipe-nav-btn";
    nextBtn.setAttribute("aria-label", i18nT("ui.swipe_next", { label: getLabel() }, "下一張{label}"));
    nextBtn.textContent = "›";

    document.addEventListener("kw:langchange", () => {
      const lbl = getLabel();
      hintText.textContent = i18nT("ui.swipe_hint", { label: lbl }, "左右滑動瀏覽{label}");
      prevBtn.setAttribute("aria-label", i18nT("ui.swipe_prev", { label: lbl }, "上一張{label}"));
      nextBtn.setAttribute("aria-label", i18nT("ui.swipe_next", { label: lbl }, "下一張{label}"));
    });

    nav.append(prevBtn, counter, nextBtn);
    bar.append(hint, nav);
    wrap.insertBefore(bar, wrap.firstChild);

    let dotsWrap = null;
    let dots = [];
    if (total <= 18) {
      dotsWrap = document.createElement("div");
      dotsWrap.className = "swipe-dots";
      dotsWrap.setAttribute("aria-hidden", "true");
      dots = cards.map((_, idx) => {
        const dot = document.createElement("button");
        dot.type = "button";
        dot.className = idx === 0 ? "swipe-dot is-active" : "swipe-dot";
        dot.tabIndex = -1;
        dot.addEventListener("click", () => goTo(idx));
        dotsWrap.appendChild(dot);
        return dot;
      });
      wrap.appendChild(dotsWrap);
    }

    let activeIdx = 0;
    const syncUi = (idx) => {
      activeIdx = Math.max(0, Math.min(total - 1, idx));
      counter.textContent = `${activeIdx + 1} / ${total}`;
      prevBtn.disabled = activeIdx === 0;
      nextBtn.disabled = activeIdx === total - 1;
      dots.forEach((d, i) => d.classList.toggle("is-active", i === activeIdx));
    };

    const goTo = (idx) => {
      const clamped = Math.max(0, Math.min(total - 1, idx));
      const target = cards[clamped];
      if (!target) return;
      tbody.scrollTo({ left: target.offsetLeft - tbody.offsetLeft, behavior: smoothBehavior() });
      syncUi(clamped);
    };

    prevBtn.addEventListener("click", () => goTo(activeIdx - 1));
    nextBtn.addEventListener("click", () => goTo(activeIdx + 1));

    let rafId = 0;
    tbody.addEventListener(
      "scroll",
      () => {
        if (rafId) return;
        rafId = requestAnimationFrame(() => {
          rafId = 0;
          const scrollLeft = tbody.scrollLeft;
          const baseLeft = tbody.offsetLeft;
          let nearest = 0;
          let minDist = Infinity;
          for (let i = 0; i < cards.length; i++) {
            const dist = Math.abs(cards[i].offsetLeft - baseLeft - scrollLeft);
            if (dist < minDist) {
              minDist = dist;
              nearest = i;
            }
          }
          if (nearest !== activeIdx) syncUi(nearest);
        });
      },
      { passive: true },
    );

    syncUi(0);
  });

  // 2. Contact Us Form -> Cloudflare Worker + D1 + private R2 attachments (POST /api/contact)
  const form = document.getElementById("contactForm");
  if (form) {
  const submitBtn = document.getElementById("contactSubmit");
  const statusEl = document.getElementById("contactStatus");
  const dropzone = document.getElementById("uploadDropzone");
  const fileInput = document.getElementById("contactImages");
  const uploadErr = document.getElementById("uploadError");
  const previewGrid = document.getElementById("uploadPreviewGrid");

  const MAX_FILES = 8;
  const MAX_FILE_BYTES = 4 * 1024 * 1024;
  const ALLOWED_MIMES = new Set(["image/png", "image/jpeg", "image/webp"]);
  /** @type {Array<{ file: File, url: string }>} */
  const selectedImages = [];

  const fmtBytes = (n) => (n < 1024 * 1024 ? `${Math.max(1, Math.round(n / 1024))} KB` : `${(n / (1024 * 1024)).toFixed(1)} MB`);

  const setUploadErr = (msg) => {
    if (uploadErr) uploadErr.textContent = msg || "";
  };

  const renderPreviews = () => {
    if (!previewGrid) return;
    previewGrid.textContent = "";
    if (!selectedImages.length) {
      previewGrid.hidden = true;
      return;
    }
    previewGrid.hidden = false;
    selectedImages.forEach((item, idx) => {
      const card = document.createElement("div");
      card.className = "upload-thumb";

      const img = document.createElement("img");
      img.src = item.url;
      img.alt = item.file.name || i18nT("ui.upload_alt_thumb", { n: idx + 1 }, "截圖 {n}");

      const removeBtn = document.createElement("button");
      removeBtn.type = "button";
      removeBtn.className = "upload-thumb-remove";
      removeBtn.setAttribute("aria-label", i18nT("ui.upload_remove_thumb", { n: idx + 1 }, "移除截圖 {n}"));
      removeBtn.textContent = "×";
      removeBtn.addEventListener("click", (ev) => {
        ev.stopPropagation();
        URL.revokeObjectURL(item.url);
        selectedImages.splice(idx, 1);
        setUploadErr("");
        renderPreviews();
      });

      const meta = document.createElement("div");
      meta.className = "upload-thumb-meta";
      meta.textContent = fmtBytes(item.file.size);

      card.append(img, removeBtn, meta);
      previewGrid.appendChild(card);
    });
  };

  const clearSelectedImages = () => {
    while (selectedImages.length) {
      const item = selectedImages.pop();
      if (item && item.url) URL.revokeObjectURL(item.url);
    }
    if (fileInput) fileInput.value = "";
    setUploadErr("");
    renderPreviews();
  };

  const addFiles = (fileList) => {
    if (!fileList || !fileList.length) return;
    const errors = [];
    for (const file of Array.from(fileList)) {
      if (selectedImages.length >= MAX_FILES) {
        errors.push(i18nT("ui.upload_max_files", { max: MAX_FILES }, "最多僅能附上 {max} 張圖片。"));
        break;
      }
      if (!ALLOWED_MIMES.has(file.type)) {
        errors.push(i18nT("ui.upload_bad_type", { name: file.name || "file" }, "「{name}」格式不支援（僅限 PNG / JPG / WebP）。"));
        continue;
      }
      if (file.size > MAX_FILE_BYTES) {
        errors.push(i18nT("ui.upload_too_large", { name: file.name || "image", size: fmtBytes(file.size) }, "「{name}」超過 4 MB 上限（{size}）。"));
        continue;
      }
      selectedImages.push({ file, url: URL.createObjectURL(file) });
    }
    setUploadErr(errors.join(" "));
    renderPreviews();
  };

  if (dropzone && fileInput) {
    dropzone.addEventListener("click", () => fileInput.click());
    dropzone.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        fileInput.click();
      }
    });
    fileInput.addEventListener("change", () => {
      addFiles(fileInput.files);
      fileInput.value = "";
    });
    ["dragenter", "dragover"].forEach((evt) => {
      dropzone.addEventListener(evt, (e) => {
        e.preventDefault();
        e.stopPropagation();
        dropzone.classList.add("is-dragover");
      });
    });
    ["dragleave", "drop"].forEach((evt) => {
      dropzone.addEventListener(evt, (e) => {
        e.preventDefault();
        e.stopPropagation();
        dropzone.classList.remove("is-dragover");
      });
    });
    dropzone.addEventListener("drop", (e) => {
      addFiles(e.dataTransfer ? e.dataTransfer.files : null);
    });
    form.addEventListener("paste", (e) => {
      const items = e.clipboardData ? Array.from(e.clipboardData.items || []) : [];
      const imgs = items
        .filter((it) => it.kind === "file" && it.type.startsWith("image/"))
        .map((it) => it.getAsFile())
        .filter(Boolean);
      if (imgs.length) {
        e.preventDefault();
        addFiles(imgs);
      }
    });
  }

  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    const message = (document.getElementById("message").value || "").trim();
    if (message.length < 5) {
      statusEl.className = "form-status err";
      statusEl.textContent = i18nT("ui.contact_min_len", null, "請輸入至少 5 個字的訊息內容。");
      return;
    }

    const senderName = (document.getElementById("senderName").value || "").trim();
    const replyEmail = (document.getElementById("replyEmail").value || "").trim();
    const category = document.getElementById("category").value || "other";
    const websiteHp = (document.getElementById("websiteHp").value || "").trim();

    submitBtn.disabled = true;
    statusEl.className = "form-status";
    statusEl.textContent = selectedImages.length
      ? i18nT("ui.contact_sending_imgs", { count: selectedImages.length }, "正在安全送出訊息與 {count} 張截圖…")
      : i18nT("ui.contact_sending", null, "正在安全送出訊息…");

    try {
      let res;
      if (selectedImages.length > 0) {
        const fd = new FormData();
        fd.append("sender_name", senderName);
        fd.append("reply_email", replyEmail);
        fd.append("category", category);
        fd.append("message", message);
        fd.append("website_hp", websiteHp);
        for (const item of selectedImages) {
          fd.append("attachments", item.file, item.file.name || "screenshot.png");
        }
        res = await fetch("/api/contact", { method: "POST", body: fd });
      } else {
        res = await fetch("/api/contact", {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({
            sender_name: senderName,
            reply_email: replyEmail,
            category,
            message,
            website_hp: websiteHp,
          }),
        });
      }
      const data = await res.json().catch(() => ({}));
      if (!res.ok || !data.ok) {
        throw new Error(data.error || `HTTP ${res.status}`);
      }
      const attNote = data.attachment_count > 0
        ? i18nT("ui.contact_att_note", { count: data.attachment_count }, "（含 {count} 張截圖）")
        : "";
      statusEl.className = "form-status ok";
      statusEl.textContent = data.id
        ? i18nT("ui.contact_ok_id", { att: attNote, id: data.id }, "已收到您的訊息{att}（單號 #{id}），感謝您支持鍵盤漫遊！")
        : i18nT("ui.contact_ok", { att: attNote }, "已收到您的訊息{att}，感謝您支持鍵盤漫遊！");
      form.reset();
      clearSelectedImages();
    } catch (err) {
      statusEl.className = "form-status err";
      statusEl.textContent = i18nT("ui.contact_err", { err: err.message }, "目前無法連線至表單後端（{err}），您也可直接來信 keyboardwander@kiliancraft.com。");
    } finally {
      submitBtn.disabled = false;
    }
  });
  } // end if (form)

  // 3. First-Party Zero-PII Section Heat & Interaction Stats
  // Strictly anonymous aggregate counters (day_utc + section_id/event_key) -> ZERO cookies, IP, UA or IDs.
  const optedOut =
    navigator.doNotTrack === "1" ||
    window.doNotTrack === "1" ||
    navigator.globalPrivacyControl === true;

  if (!optedOut && typeof fetch === "function") {
    const TRACKED_SECTIONS = [
      "screenshots",
      "features",
      "security",
      "offline-ai",
      "inputs",
      "guide",
      "capsule-zones",
      "dict-guide",
      "support",
      "contact",
    ];
    const seenViews = new Set();
    const pendingSections = new Map(); // id -> { v, d }
    const pendingEvents = new Map(); // key -> count
    const visibleStart = new Map(); // id -> timestamp ms

    const queueView = (id) => {
      if (seenViews.has(id)) return;
      seenViews.add(id);
      const rec = pendingSections.get(id) || { v: 0, d: 0 };
      rec.v = 1;
      pendingSections.set(id, rec);
    };
    const addDwell = (id, ms) => {
      const sec = Math.floor(ms / 1000);
      if (sec <= 0) return;
      const rec = pendingSections.get(id) || { v: 0, d: 0 };
      rec.d = Math.min(180, rec.d + Math.min(180, sec));
      pendingSections.set(id, rec);
    };
    const trackEvent = (key) => {
      const k = String(key || "").toLowerCase().slice(0, 48);
      if (!/^[a-z0-9_:-]{2,48}$/.test(k)) return;
      pendingEvents.set(k, (pendingEvents.get(k) || 0) + 1);
    };

    const flushMetrics = () => {
      const now = Date.now();
      for (const [id, st] of visibleStart.entries()) {
        if (document.visibilityState === "visible") {
          const delta = now - st;
          if (delta >= 1000) {
            addDwell(id, delta);
            visibleStart.set(id, now);
          }
        }
      }
      if (!pendingSections.size && !pendingEvents.size) return;
      const sections = [];
      for (const [id, rec] of pendingSections.entries()) {
        if (rec.v > 0 || rec.d > 0) sections.push({ id, v: rec.v, d: rec.d });
      }
      const events = [];
      for (const [k, c] of pendingEvents.entries()) {
        if (c > 0) events.push({ k, c });
      }
      pendingSections.clear();
      pendingEvents.clear();
      if (!sections.length && !events.length) return;
      const payload = JSON.stringify({ sections, events });
      try {
        if (navigator.sendBeacon) {
          const blob = new Blob([payload], { type: "application/json" });
          if (navigator.sendBeacon("/api/web-metric", blob)) return;
        }
      } catch {}
      fetch("/api/web-metric", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: payload,
        keepalive: true,
      }).catch(() => {});
    };

    // Count homepage visit strictly on the homepage (never inflate page_home from /privacy or /terms)
    const pNorm = window.location.pathname;
    const isHomePage = pNorm === "/" || pNorm === "/index.html" ||
      /^\/[a-z]{2,3}(?:-[a-z]{2})?(?:\/(?:index\.html)?)?$/i.test(pNorm);
    if (isHomePage) {
      queueView("page_home");
    }

    if ("IntersectionObserver" in window) {
      const io = new IntersectionObserver(
        (entries) => {
          const now = Date.now();
          for (const entry of entries) {
            const id = entry.target.id;
            if (!id) continue;
            if (entry.isIntersecting && document.visibilityState === "visible") {
              queueView(id);
              if (!visibleStart.has(id)) visibleStart.set(id, now);
            } else if (visibleStart.has(id)) {
              addDwell(id, now - visibleStart.get(id));
              visibleStart.delete(id);
            }
          }
        },
        { threshold: 0.3 },
      );
      for (const id of TRACKED_SECTIONS) {
        const el = document.getElementById(id);
        if (el) io.observe(el);
      }
    }

    document.addEventListener("visibilitychange", () => {
      const now = Date.now();
      if (document.visibilityState !== "visible") {
        for (const [id, st] of visibleStart.entries()) {
          addDwell(id, now - st);
          visibleStart.delete(id);
        }
        flushMetrics();
      }
    });
    window.addEventListener("pagehide", flushMetrics);
    setInterval(flushMetrics, 25000);

    // Key interaction clicks (strictly generic keys, zero user text)
    if (toggleBtn) {
      toggleBtn.addEventListener("click", () => {
        const cur = root.getAttribute("data-theme") === "dark" ? "dark" : "light";
        trackEvent(`theme_${cur}`);
      });
    }
    document.querySelectorAll(".shot-card").forEach((card, idx) => {
      card.addEventListener("click", () => trackEvent(`shot_open_${idx + 1}`));
    });
    document.querySelectorAll("[data-crypto-tab]").forEach((tab) => {
      tab.addEventListener("click", () => trackEvent(`crypto_tab_${tab.getAttribute("data-crypto-tab")}`));
    });
    document.querySelectorAll("[data-copy-target]").forEach((btn) => {
      btn.addEventListener("click", () => trackEvent("crypto_copy"));
    });
    document.addEventListener("click", (ev) => {
      const target = ev.target;
      if (target && typeof target.closest === "function" && target.closest('a[href*="ko-fi.com"]')) {
        trackEvent("kofi_click");
      }
    });
    document.querySelectorAll('a[href*="github.com"]').forEach((a) => {
      a.addEventListener("click", () => trackEvent("github_click"));
    });
    document.querySelectorAll(".swipe-nav-btn").forEach((btn) => {
      btn.addEventListener("click", () => trackEvent("swipe_card_nav"));
    });
    if (form) {
      form.addEventListener("submit", () => {
        const cat = (document.getElementById("category").value || "other").replace(/[^a-z0-9_-]/gi, "");
        trackEvent(`contact_${cat}`);
      });
    }
  }

  // 5. iOS Wishlist Modal + Invisible ALTCHA-style SHA-256 Proof-of-Work + Animated Heart Celebration
  const wishCountEl = document.getElementById("iosWishCount");
  const wishModalCountEl = document.getElementById("iosWishModalCount");
  const wishOpenBtn = document.getElementById("iosWishOpenBtn");
  const wishModal = document.getElementById("iosWishModal");
  const wishCloseBtn = document.getElementById("iosWishCloseBtn");
  const wishDoneBtn = document.getElementById("iosWishDoneBtn");
  const wishFormView = document.getElementById("iosWishFormView");
  const wishDoneView = document.getElementById("iosWishDoneView");
  const wishForm = document.getElementById("iosWishForm");
  const wishInput = document.getElementById("iosWishInput");
  const wishHp = document.getElementById("iosWishHp");
  const wishPowText = document.getElementById("iosWishPowText");
  const wishPowBadge = document.getElementById("iosWishPowBadge");
  const wishTurnstileSlot = document.getElementById("iosWishTurnstile");
  const wishError = document.getElementById("iosWishError");
  const wishSubmitBtn = document.getElementById("iosWishSubmitBtn");
  const wishHeartAnim = document.getElementById("iosWishHeartAnim");
  const wishDoneTitle = document.getElementById("iosWishDoneTitle");
  const wishDoneDesc = document.getElementById("iosWishDoneDesc");

  if (wishOpenBtn && wishModal && wishForm) {
    let wishChallenge = null;
    let wishPowSolution = null;
    let wishSolvePromise = null;
    let turnstileSiteKey = "";
    let turnstileWidgetId = null;
    let turnstileToken = "";
    let turnstileScriptPromise = null;

    const loadTurnstileScript = () => {
      if (window.turnstile) return Promise.resolve();
      if (turnstileScriptPromise) return turnstileScriptPromise;
      turnstileScriptPromise = new Promise((resolve, reject) => {
        const s = document.createElement("script");
        s.src = "https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit";
        s.async = true;
        s.defer = true;
        s.referrerPolicy = "no-referrer";
        s.onload = () => resolve();
        s.onerror = () => reject(new Error("turnstile_load_failed"));
        document.head.appendChild(s);
      });
      return turnstileScriptPromise;
    };

    const ensureTurnstileWidget = async () => {
      if (!turnstileSiteKey || !wishTurnstileSlot) return;
      if (wishPowBadge) wishPowBadge.hidden = true;
      wishTurnstileSlot.hidden = false;
      try {
        await loadTurnstileScript();
        if (!window.turnstile) return;
        const themeNow = document.documentElement.getAttribute("data-theme") === "dark" ? "dark" : "light";
        if (turnstileWidgetId === null) {
          turnstileWidgetId = window.turnstile.render(wishTurnstileSlot, {
            sitekey: turnstileSiteKey,
            theme: themeNow,
            callback: (tok) => { turnstileToken = tok || ""; },
            "expired-callback": () => { turnstileToken = ""; },
            "error-callback": () => { turnstileToken = ""; },
          });
        } else {
          turnstileToken = "";
          window.turnstile.reset(turnstileWidgetId);
        }
      } catch {
        wishError.textContent = i18nT("ui.wish_turnstile_err", null, "Cloudflare 驗證元件載入失敗，請關閉廣告攔截器或稍後再試");
      }
    };

    const setWishCount = (n) => {
      const val = Number.isFinite(Number(n)) ? String(Math.max(0, Math.floor(Number(n)))) : "--";
      if (wishCountEl) wishCountEl.textContent = val;
      if (wishModalCountEl) wishModalCountEl.textContent = val;
    };

    const setPowUi = (ready, msg) => {
      if (wishPowBadge) wishPowBadge.classList.toggle("is-ready", ready);
      if (wishPowText) wishPowText.textContent = msg;
    };

    const solvePow = async (ch) => {
      if (!ch || !ch.salt || !ch.challenge || !window.crypto || !window.crypto.subtle) {
        return null;
      }
      const enc = new TextEncoder();
      const max = Math.min(20000, Number(ch.max) || 4000);
      const batchSize = 64;
      for (let start = 0; start <= max; start += batchSize) {
        const end = Math.min(max + 1, start + batchSize);
        const jobs = [];
        for (let n = start; n < end; n++) {
          jobs.push(crypto.subtle.digest("SHA-256", enc.encode(`${ch.salt}:${n}`)));
        }
        const results = await Promise.all(jobs);
        for (let i = 0; i < results.length; i++) {
          const bytes = new Uint8Array(results[i]);
          let hex = "";
          for (let j = 0; j < bytes.length; j++) {
            hex += bytes[j].toString(16).padStart(2, "0");
          }
          if (hex === ch.challenge) return start + i;
        }
      }
      return null;
    };

    const beginSolve = (ch) => {
      wishChallenge = ch || null;
      wishPowSolution = null;
      if (!ch || !ch.token) {
        setPowUi(false, i18nT("ui.wish_pow_prep", null, "自動安全驗證準備中…"));
        wishSolvePromise = null;
        return;
      }
      setPowUi(false, i18nT("ui.wish_pow_solving", null, "正在自動完成安全驗證（免輸入）…"));
      const targetToken = ch.token;
      wishSolvePromise = solvePow(ch).then((num) => {
        if (wishChallenge && wishChallenge.token === targetToken && num !== null) {
          wishPowSolution = num;
          setPowUi(true, i18nT("ui.wish_pow_ready", null, "✓ 已通過自動安全驗證（免輸入、零追蹤）"));
        }
        return num;
      }).catch(() => null);
    };

    const fetchWishState = async (solveNow) => {
      try {
        const res = await fetch("/api/ios-wishlist", { cache: "no-store" });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        const data = await res.json();
        if (data && data.ok) {
          setWishCount(data.count);
          turnstileSiteKey = String(data.turnstile_site_key || "").trim();
          if (turnstileSiteKey) {
            if (solveNow) await ensureTurnstileWidget();
          } else {
            if (wishTurnstileSlot) wishTurnstileSlot.hidden = true;
            if (wishPowBadge) wishPowBadge.hidden = false;
            if (solveNow && data.challenge) {
              beginSolve(data.challenge);
            } else if (data.challenge) {
              wishChallenge = data.challenge;
            }
          }
        }
      } catch {
        if (solveNow) setPowUi(false, i18nT("ui.wish_pow_fail", null, "安全驗證連線失敗，請稍後重試"));
      }
    };

    let wishLastTrigger = null;
    const getWishFocusable = () =>
      Array.from(
        wishModal.querySelectorAll(
          'button:not([disabled]), [href], input:not([disabled]):not([tabindex="-1"]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
        ),
      ).filter((el) => el.offsetParent !== null && !el.closest("[hidden]"));

    const closeWishModal = () => {
      wishModal.hidden = true;
      wishModal.setAttribute("aria-labelledby", "iosWishModalTitle");
      document.body.style.overflow = "";
      if (wishLastTrigger && typeof wishLastTrigger.focus === "function") {
        wishLastTrigger.focus();
      }
      wishLastTrigger = null;
    };

    const openWishModal = async () => {
      wishLastTrigger = document.activeElement;
      wishError.textContent = "";
      wishFormView.hidden = false;
      wishDoneView.hidden = true;
      wishModal.setAttribute("aria-labelledby", "iosWishModalTitle");
      wishHeartAnim.classList.remove("is-animating");
      wishModal.hidden = false;
      document.body.style.overflow = "hidden";
      await fetchWishState(true);
      wishInput.focus();
    };

    wishOpenBtn.addEventListener("click", openWishModal);
    wishCloseBtn.addEventListener("click", closeWishModal);
    wishDoneBtn.addEventListener("click", closeWishModal);
    wishModal.addEventListener("click", (e) => {
      if (e.target === wishModal) closeWishModal();
    });
    document.addEventListener("keydown", (e) => {
      if (wishModal.hidden) return;
      if (e.key === "Escape") {
        closeWishModal();
        return;
      }
      if (e.key === "Tab") {
        const focusable = getWishFocusable();
        if (focusable.length === 0) {
          e.preventDefault();
          return;
        }
        const first = focusable[0];
        const last = focusable[focusable.length - 1];
        const active = document.activeElement;
        if (e.shiftKey) {
          if (active === first || !wishModal.contains(active)) {
            e.preventDefault();
            last.focus();
          }
        } else if (active === last || !wishModal.contains(active)) {
          e.preventDefault();
          first.focus();
        }
      }
    });

    wishForm.addEventListener("submit", async (e) => {
      e.preventDefault();
      wishError.textContent = "";
      const label = wishInput.value.trim();
      if (!label) {
        wishError.textContent = i18nT("ui.wish_input_req", null, "請先輸入暱稱、姓名或信箱");
        wishInput.focus();
        return;
      }
      wishSubmitBtn.disabled = true;
      wishSubmitBtn.textContent = i18nT("ui.wish_submitting", null, "驗證送出中…");
      try {
        let payload;
        if (turnstileSiteKey) {
          if (!turnstileToken) {
            wishError.textContent = i18nT("ui.wish_turnstile_wait", null, "請稍候 Cloudflare 自動安全驗證完成");
            return;
          }
          payload = {
            contact_label: label,
            cf_turnstile_response: turnstileToken,
            website_hp: wishHp.value || "",
          };
        } else {
          if (!wishChallenge || !wishChallenge.token) {
            await fetchWishState(true);
          }
          if (wishPowSolution === null && wishSolvePromise) {
            await wishSolvePromise;
          }
          if (!wishChallenge || wishPowSolution === null) {
            wishError.textContent = i18nT("ui.wish_pow_wait", null, "自動安全驗證尚未完成，請稍後再按一次送出");
            await fetchWishState(true);
            return;
          }
          payload = {
            contact_label: label,
            pow_token: wishChallenge.token,
            pow_number: wishPowSolution,
            website_hp: wishHp.value || "",
          };
        }
        const res = await fetch("/api/ios-wishlist", {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify(payload),
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok || !data.ok) {
          if (data.reset_turnstile && window.turnstile && turnstileWidgetId !== null) {
            turnstileToken = "";
            window.turnstile.reset(turnstileWidgetId);
          }
          if (data.challenge) beginSolve(data.challenge);
          wishError.textContent = data.error || i18nT("ui.wish_fail", null, "送出失敗，請稍後再試");
          return;
        }
        setWishCount(data.count);
        wishChallenge = null;
        wishPowSolution = null;
        turnstileToken = "";
        wishForm.reset();
        wishFormView.hidden = true;
        wishDoneView.hidden = false;
        wishModal.setAttribute("aria-labelledby", "iosWishDoneTitle");
        wishHeartAnim.classList.remove("is-animating");
        void wishHeartAnim.offsetWidth;
        wishHeartAnim.classList.add("is-animating");
        if (data.already_wished) {
          wishDoneTitle.textContent = i18nT("ui.wish_dup_title", null, "你先前已許願過囉！");
          wishDoneDesc.textContent = i18nT("ui.wish_dup_desc", { count: data.count }, "感謝持續支持，目前累積 {count} 位朋友期待 iOS 版本。");
        } else {
          wishDoneTitle.textContent = i18nT("ui.wish_ok_title", null, "已收到你的許願！");
          wishDoneDesc.textContent = i18nT("ui.wish_ok_desc", { count: data.count }, "你是第 {count} 位期待 iOS 版本的朋友，謝謝你的鼓勵！");
        }
      } catch {
        wishError.textContent = i18nT("ui.wish_net_err", null, "網路連線失敗，請稍後再試");
      } finally {
        wishSubmitBtn.disabled = false;
        wishSubmitBtn.textContent = i18nT("ui.wish_submit", null, "送出許願");
      }
    });

    fetchWishState(false);
  }

  // 6. Screenshots horizontal carousel controls + mouse drag-to-scroll (suppresses accidental lightbox open)
  const shotCarousel = document.getElementById("shotCarousel");
  const shotPrevBtn = document.getElementById("shotPrevBtn");
  const shotNextBtn = document.getElementById("shotNextBtn");
  const shotCounter = document.getElementById("shotCounter");
  if (shotCarousel && shotPrevBtn && shotNextBtn && shotCounter) {
    const cards = Array.from(shotCarousel.querySelectorAll(".shot-card"));
    const total = cards.length;
    const stepSize = () => {
      const first = cards[0];
      return first ? first.getBoundingClientRect().width + 16 : Math.max(240, shotCarousel.clientWidth * 0.8);
    };
    const updateShotControls = () => {
      const maxScroll = Math.max(0, shotCarousel.scrollWidth - shotCarousel.clientWidth);
      const x = shotCarousel.scrollLeft;
      shotPrevBtn.disabled = x <= 4;
      shotNextBtn.disabled = x >= maxScroll - 4;
      const idx = total > 0 ? Math.min(total, Math.max(1, Math.round(x / stepSize()) + 1)) : 0;
      shotCounter.textContent = `${idx} / ${total}`;
    };
    shotPrevBtn.addEventListener("click", () => {
      shotCarousel.scrollBy({ left: -stepSize(), behavior: smoothBehavior() });
    });
    shotNextBtn.addEventListener("click", () => {
      shotCarousel.scrollBy({ left: stepSize(), behavior: smoothBehavior() });
    });
    shotCarousel.addEventListener("scroll", updateShotControls, { passive: true });
    window.addEventListener("resize", updateShotControls);

    let dragStartX = null;
    let dragStartScroll = 0;
    let didDrag = false;
    shotCarousel.addEventListener("pointerdown", (e) => {
      if (e.pointerType !== "mouse" || e.button !== 0) return;
      dragStartX = e.clientX;
      dragStartScroll = shotCarousel.scrollLeft;
      didDrag = false;
      shotCarousel.classList.add("is-dragging");
    });
    shotCarousel.addEventListener("pointermove", (e) => {
      if (dragStartX === null) return;
      const dx = e.clientX - dragStartX;
      if (Math.abs(dx) > 6) didDrag = true;
      shotCarousel.scrollLeft = dragStartScroll - dx;
    });
    const endDrag = () => {
      dragStartX = null;
      shotCarousel.classList.remove("is-dragging");
    };
    shotCarousel.addEventListener("pointerup", endDrag);
    shotCarousel.addEventListener("pointercancel", endDrag);
    shotCarousel.addEventListener("pointerleave", endDrag);
    shotCarousel.addEventListener("click", (e) => {
      if (didDrag) {
        e.preventDefault();
        e.stopPropagation();
        didDrag = false;
      }
    }, true);

    updateShotControls();
  }

  // 7. Smoothly lift the floating Ko-fi pill, globe dock, and lang menu above the footer
  const siteFooter = document.querySelector(".site-footer");
  const kofiFloatBtn = document.getElementById("kofiFloatBtn");
  const langFloatDock = document.getElementById("langFloatDock");
  if (siteFooter && (kofiFloatBtn || langFloatDock)) {
    let floatRaf = 0;
    const syncFloatsAboveFooter = () => {
      floatRaf = 0;
      const footerTop = siteFooter.getBoundingClientRect().top;
      const overlap = Math.max(0, Math.round(window.innerHeight - footerTop));
      const liftPx = overlap > 0 ? overlap + 12 : 0;
      const tf = liftPx > 0 ? `translateY(-${liftPx}px)` : "";
      const liftVal = liftPx > 0 ? `${liftPx}px` : "0px";
      if (kofiFloatBtn && kofiFloatBtn.style.transform !== tf) kofiFloatBtn.style.transform = tf;
      if (langFloatDock && langFloatDock.style.transform !== tf) langFloatDock.style.transform = tf;
      if (root.style.getPropertyValue("--float-lift") !== liftVal) {
        root.style.setProperty("--float-lift", liftVal);
      }
    };
    const scheduleFloatSync = () => {
      if (!floatRaf) floatRaf = window.requestAnimationFrame(syncFloatsAboveFooter);
    };
    window.addEventListener("scroll", scheduleFloatSync, { passive: true });
    window.addEventListener("resize", scheduleFloatSync);
    scheduleFloatSync();
  }
})();
