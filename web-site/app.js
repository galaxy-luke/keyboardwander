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

  // 2. Contact Us Form -> Cloudflare Worker + D1 (POST /api/contact)
  const form = document.getElementById("contactForm");
  if (!form) return;
  const submitBtn = document.getElementById("contactSubmit");
  const statusEl = document.getElementById("contactStatus");

  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    const message = (document.getElementById("message").value || "").trim();
    if (message.length < 5) {
      statusEl.className = "form-status err";
      statusEl.textContent = "請輸入至少 5 個字的訊息內容。";
      return;
    }

    const payload = {
      sender_name: (document.getElementById("senderName").value || "").trim(),
      reply_email: (document.getElementById("replyEmail").value || "").trim(),
      category: document.getElementById("category").value || "other",
      message,
      website_hp: (document.getElementById("websiteHp").value || "").trim(),
    };

    submitBtn.disabled = true;
    statusEl.className = "form-status";
    statusEl.textContent = "正在安全送出訊息…";

    try {
      const res = await fetch("/api/contact", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(payload),
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok || !data.ok) {
        throw new Error(data.error || `HTTP ${res.status}`);
      }
      statusEl.className = "form-status ok";
      statusEl.textContent = data.id
        ? `已收到您的訊息（單號 #${data.id}），感謝您支持鍵盤漫遊！`
        : "已收到您的訊息，感謝您支持鍵盤漫遊！";
      form.reset();
    } catch (err) {
      statusEl.className = "form-status err";
      statusEl.textContent = `目前無法連線至表單後端（${err.message}），您也可直接來信 keyboardwander@kiliancraft.com。`;
    } finally {
      submitBtn.disabled = false;
    }
  });
})();
