(() => {
  // 1. Theme Toggle: default to "light" (Breeze Mint), optional "dark" (Deep Sea Teal)
  const root = document.documentElement;
  const saved = (() => {
    try { return localStorage.getItem("keyboardwander_web_theme"); } catch { return null; }
  })();
  const initialTheme = saved === "dark" ? "dark" : "light";
  root.setAttribute("data-theme", initialTheme);

  const toggleBtn = document.getElementById("themeToggle");
  if (toggleBtn) {
    const syncLabel = () => {
      const cur = root.getAttribute("data-theme") === "dark" ? "dark" : "light";
      toggleBtn.textContent = cur === "dark" ? "海鹽薄荷" : "深海靜青";
    };
    syncLabel();
    toggleBtn.addEventListener("click", () => {
      const cur = root.getAttribute("data-theme") === "dark" ? "dark" : "light";
      const next = cur === "dark" ? "light" : "dark";
      root.setAttribute("data-theme", next);
      try { localStorage.setItem("keyboardwander_web_theme", next); } catch {}
      syncLabel();
    });
  }

  // 1b. Screenshot Lightbox Gallery
  const lightbox = document.getElementById("shotLightbox");
  const lightboxImg = document.getElementById("lightboxImg");
  const lightboxCaption = document.getElementById("lightboxCaption");
  const lightboxClose = document.getElementById("lightboxClose");
  if (lightbox && lightboxImg && lightboxCaption && lightboxClose) {
    const closeLightbox = () => {
      lightbox.hidden = true;
      lightboxImg.src = "";
      lightboxImg.alt = "";
      lightboxCaption.textContent = "";
    };
    const openLightbox = (img, captionText) => {
      lightboxImg.src = img.currentSrc || img.src;
      lightboxImg.alt = img.alt || captionText;
      lightboxCaption.textContent = captionText;
      lightbox.hidden = false;
      lightboxClose.focus();
    };
    document.querySelectorAll(".shot-card").forEach((card) => {
      const img = card.querySelector("img");
      const cap = card.querySelector("figcaption");
      if (!img) return;
      const label = cap ? cap.textContent.trim() : (img.alt || "");
      card.addEventListener("click", () => openLightbox(img, label));
      card.addEventListener("keydown", (e) => {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          openLightbox(img, label);
        }
      });
    });
    lightboxClose.addEventListener("click", closeLightbox);
    lightbox.addEventListener("click", (e) => {
      if (e.target === lightbox) closeLightbox();
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && !lightbox.hidden) closeLightbox();
    });
  }

  // 1c. Crypto Network Tabs (EVM / TRON / Solana)
  const cryptoTabs = document.querySelectorAll("[data-crypto-tab]");
  const cryptoPanels = document.querySelectorAll("[data-crypto-panel]");
  if (cryptoTabs.length && cryptoPanels.length) {
    cryptoTabs.forEach((tab) => {
      tab.addEventListener("click", () => {
        const key = tab.getAttribute("data-crypto-tab");
        cryptoTabs.forEach((t) => {
          const active = t === tab;
          t.classList.toggle("is-active", active);
          t.setAttribute("aria-selected", active ? "true" : "false");
        });
        cryptoPanels.forEach((panel) => {
          panel.hidden = panel.getAttribute("data-crypto-panel") !== key;
        });
      });
    });
  }

  // 1d. One-click Copy Buttons (e.g. USDT Sponsorship Addresses)
  document.querySelectorAll("[data-copy-target]").forEach((btn) => {
    btn.addEventListener("click", async () => {
      const targetId = btn.getAttribute("data-copy-target");
      const statusId = btn.getAttribute("data-copy-status");
      const targetEl = targetId ? document.getElementById(targetId) : null;
      const statusEl = statusId ? document.getElementById(statusId) : null;
      const text = targetEl ? targetEl.textContent.trim() : "";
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
        statusEl.textContent = copied ? "已複製錢包地址 ✓" : "請長按上方地址手動複製";
        clearTimeout(btn._copyTimer);
        btn._copyTimer = setTimeout(() => {
          statusEl.textContent = "";
        }, 3200);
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

    const label = wrap.getAttribute("data-swipe-label") || "卡片";
    const bar = document.createElement("div");
    bar.className = "swipe-hint-bar";

    const hint = document.createElement("span");
    hint.className = "swipe-hint-text";
    const arrow = document.createElement("span");
    arrow.className = "swipe-arrow";
    arrow.setAttribute("aria-hidden", "true");
    arrow.textContent = "⇄";
    const hintText = document.createElement("span");
    hintText.textContent = `左右滑動瀏覽${label}`;
    hint.append(arrow, hintText);

    const nav = document.createElement("div");
    nav.className = "swipe-nav";

    const prevBtn = document.createElement("button");
    prevBtn.type = "button";
    prevBtn.className = "swipe-nav-btn";
    prevBtn.setAttribute("aria-label", `上一張${label}`);
    prevBtn.textContent = "‹";

    const counter = document.createElement("span");
    counter.className = "swipe-counter";
    counter.textContent = `1 / ${total}`;

    const nextBtn = document.createElement("button");
    nextBtn.type = "button";
    nextBtn.className = "swipe-nav-btn";
    nextBtn.setAttribute("aria-label", `下一張${label}`);
    nextBtn.textContent = "›";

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
      tbody.scrollTo({ left: target.offsetLeft - tbody.offsetLeft, behavior: "smooth" });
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
  if (!form) return;
  const submitBtn = document.getElementById("contactSubmit");
  const statusEl = document.getElementById("contactStatus");
  const dropzone = document.getElementById("uploadDropzone");
  const fileInput = document.getElementById("contactImages");
  const uploadErr = document.getElementById("uploadError");
  const previewGrid = document.getElementById("uploadPreviewGrid");

  const MAX_FILES = 4;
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
      img.alt = item.file.name || `截圖 ${idx + 1}`;

      const removeBtn = document.createElement("button");
      removeBtn.type = "button";
      removeBtn.className = "upload-thumb-remove";
      removeBtn.setAttribute("aria-label", `移除截圖 ${idx + 1}`);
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
        errors.push(`最多僅能附上 ${MAX_FILES} 張圖片。`);
        break;
      }
      if (!ALLOWED_MIMES.has(file.type)) {
        errors.push(`「${file.name || "檔案"}」格式不支援（僅限 PNG / JPG / WebP）。`);
        continue;
      }
      if (file.size > MAX_FILE_BYTES) {
        errors.push(`「${file.name || "圖片"}」超過 4 MB 上限（${fmtBytes(file.size)}）。`);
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
      statusEl.textContent = "請輸入至少 5 個字的訊息內容。";
      return;
    }

    const senderName = (document.getElementById("senderName").value || "").trim();
    const replyEmail = (document.getElementById("replyEmail").value || "").trim();
    const category = document.getElementById("category").value || "other";
    const websiteHp = (document.getElementById("websiteHp").value || "").trim();

    submitBtn.disabled = true;
    statusEl.className = "form-status";
    statusEl.textContent = selectedImages.length
      ? `正在安全送出訊息與 ${selectedImages.length} 張截圖…`
      : "正在安全送出訊息…";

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
      const attNote = data.attachment_count > 0 ? `（含 ${data.attachment_count} 張截圖）` : "";
      statusEl.className = "form-status ok";
      statusEl.textContent = data.id
        ? `已收到您的訊息${attNote}（單號 #${data.id}），感謝您支持鍵盤漫遊！`
        : `已收到您的訊息${attNote}，感謝您支持鍵盤漫遊！`;
      form.reset();
      clearSelectedImages();
    } catch (err) {
      statusEl.className = "form-status err";
      statusEl.textContent = `目前無法連線至表單後端（${err.message}），您也可直接來信 keyboardwander@kiliancraft.com。`;
    } finally {
      submitBtn.disabled = false;
    }
  });
})();
