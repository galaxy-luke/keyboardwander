(() => {
  // 1. Theme Toggle: default to "light" (04 Atelier Gouache), optional "dark" (Evening Indigo)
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
      toggleBtn.textContent = cur === "dark" ? "繪本淺色" : "暮色深色";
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
