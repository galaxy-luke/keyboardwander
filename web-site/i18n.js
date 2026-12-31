(() => {
  "use strict";

  const VERSION_TAG = "20261231-v1583c";
  const APP_VERSION = "v1.5.83";
  const STORAGE_KEY = "keyboardwander_web_lang";
  const DEFAULT_SLUG = "zh-tw";
  const SHOT_LOCALES = new Set(["zh-tw", "zh-cn", "en", "ja", "ko", "vi", "th", "id", "ms", "fil", "my", "km", "lo", "es", "fr", "de", "pt", "it", "ru"]);

  const LOCALES = [
    { slug: "zh-tw", bcp47: "zh-Hant", label: "繁體中文", shortLabel: "繁體中文", group: "core" },
    { slug: "zh-cn", bcp47: "zh-Hans", label: "简体中文", shortLabel: "简体中文", group: "core" },
    { slug: "en", bcp47: "en", label: "English", shortLabel: "English", group: "core" },
    { slug: "ja", bcp47: "ja", label: "日本語", shortLabel: "日本語", group: "asia" },
    { slug: "ko", bcp47: "ko", label: "한국어", shortLabel: "한국어", group: "asia" },
    { slug: "vi", bcp47: "vi", label: "Tiếng Việt", shortLabel: "Tiếng Việt", group: "asia" },
    { slug: "th", bcp47: "th", label: "ไทย", shortLabel: "ไทย", group: "asia" },
    { slug: "id", bcp47: "id", label: "Bahasa Indonesia", shortLabel: "Indonesia", group: "asia" },
    { slug: "ms", bcp47: "ms", label: "Bahasa Melayu", shortLabel: "Melayu", group: "asia" },
    { slug: "fil", bcp47: "fil", label: "Filipino", shortLabel: "Filipino", group: "asia" },
    { slug: "my", bcp47: "my", label: "မြန်မာ", shortLabel: "မြန်မာ", group: "asia" },
    { slug: "km", bcp47: "km", label: "ខ្មែរ", shortLabel: "ខ្មែរ", group: "asia" },
    { slug: "lo", bcp47: "lo", label: "ລາວ", shortLabel: "ລາວ", group: "asia" },
    { slug: "es", bcp47: "es", label: "Español", shortLabel: "Español", group: "europe" },
    { slug: "fr", bcp47: "fr", label: "Français", shortLabel: "Français", group: "europe" },
    { slug: "de", bcp47: "de", label: "Deutsch", shortLabel: "Deutsch", group: "europe" },
    { slug: "pt", bcp47: "pt", label: "Português", shortLabel: "Português", group: "europe" },
    { slug: "it", bcp47: "it", label: "Italiano", shortLabel: "Italiano", group: "europe" },
    { slug: "ru", bcp47: "ru", label: "Русский", shortLabel: "Русский", group: "europe" },
  ];

  const LOCALE_BY_SLUG = new Map(LOCALES.map((loc) => [loc.slug, loc]));

  const ALIAS_MAP = {
    "zh-tw": "zh-tw",
    "zh-hant": "zh-tw",
    "zh-hant-tw": "zh-tw",
    "zh-hk": "zh-tw",
    "zh-hant-hk": "zh-tw",
    "zh-mo": "zh-tw",
    "zh-cn": "zh-cn",
    "zh-hans": "zh-cn",
    "zh-hans-cn": "zh-cn",
    "zh-sg": "zh-cn",
    "zh-hans-sg": "zh-cn",
    zh: "zh-tw",
    en: "en",
    ja: "ja",
    ko: "ko",
    vi: "vi",
    th: "th",
    id: "id",
    in: "id",
    ms: "ms",
    fil: "fil",
    tl: "fil",
    "tl-ph": "fil",
    my: "my",
    km: "km",
    lo: "lo",
    es: "es",
    fr: "fr",
    de: "de",
    pt: "pt",
    it: "it",
    ru: "ru",
  };

  const ALLOWED_TAGS = new Set(["STRONG", "CODE", "EM", "BR", "SPAN", "A"]);
  const ALLOWED_ATTRS = new Set(["href", "target", "rel", "referrerpolicy", "class"]);
  const SAFE_HREF_RE = /^(?:mailto:|#|\/(?!\/)|https:\/\/)/i;

  const GROUP_META = [
    { id: "core", key: "ui.lang_group_core", fallback: "主要語言" },
    { id: "asia", key: "ui.lang_group_asia", fallback: "亞洲語系（10 語）" },
    { id: "europe", key: "ui.lang_group_europe", fallback: "歐洲語系（6 語）" },
  ];

  const dictCache = new Map();
  let zhSnapshot = null;
  let currentSlug = DEFAULT_SLUG;
  let currentDict = null;

  function normalizeTag(raw) {
    if (!raw) return null;
    const tag = String(raw).trim().toLowerCase().replace(/_/g, "-");
    if (!tag) return null;
    if (ALIAS_MAP[tag]) return ALIAS_MAP[tag];
    if (LOCALE_BY_SLUG.has(tag)) return tag;
    const base = tag.split("-")[0];
    if (ALIAS_MAP[base]) return ALIAS_MAP[base];
    if (LOCALE_BY_SLUG.has(base)) return base;
    return null;
  }

  function parsePathInfo(pathname) {
    const clean = String(pathname || "/").replace(/\/+/g, "/");
    const m = clean.match(/^\/([a-z]{2,3}(?:-[a-z]{2})?)(\/.*)?$/i);
    if (m) {
      const maybeSlug = m[1].toLowerCase();
      if (LOCALE_BY_SLUG.has(maybeSlug)) {
        const rest = m[2] || "/";
        return { slug: maybeSlug, pagePath: rest.startsWith("/") ? rest : `/${rest}` };
      }
    }
    return { slug: null, pagePath: clean || "/" };
  }

  function normalizePagePath(pagePath) {
    const p = String(pagePath || "/");
    if (p === "" || p === "/" || p === "/index.html") return "/";
    if (p === "/privacy" || p === "/privacy.html") return "/privacy";
    if (p === "/terms" || p === "/terms.html") return "/terms";
    return p;
  }

  function buildLocalizedUrl(slug, baseHref) {
    const raw = String(baseHref || "/");
    if (/^(?:mailto:|https?:\/\/|#)/i.test(raw)) return raw;
    const hashIdx = raw.indexOf("#");
    const pathPart = hashIdx >= 0 ? raw.slice(0, hashIdx) : raw;
    const hashPart = hashIdx >= 0 ? raw.slice(hashIdx) : "";
    const normPath = normalizePagePath(pathPart || "/");
    if (slug === DEFAULT_SLUG) {
      return `${normPath}${hashPart}`;
    }
    if (normPath === "/") {
      return `/${slug}/${hashPart}`;
    }
    return `/${slug}${normPath}${hashPart}`;
  }

  function parseAttrSpec(spec) {
    const out = [];
    for (const entry of String(spec || "").split(";")) {
      const trimmed = entry.trim();
      if (!trimmed) continue;
      const idx = trimmed.indexOf(":");
      if (idx <= 0) continue;
      const attr = trimmed.slice(0, idx).trim();
      const key = trimmed.slice(idx + 1).trim();
      if (attr && key) out.push([attr, key]);
    }
    return out;
  }

  function cloneSafeNode(node) {
    if (node.nodeType === Node.TEXT_NODE) {
      return document.createTextNode(node.nodeValue || "");
    }
    if (node.nodeType !== Node.ELEMENT_NODE) {
      return null;
    }
    const tag = node.tagName.toUpperCase();
    if (!ALLOWED_TAGS.has(tag)) {
      const frag = document.createDocumentFragment();
      for (const child of Array.from(node.childNodes)) {
        const safe = cloneSafeNode(child);
        if (safe) frag.appendChild(safe);
      }
      return frag;
    }
    const el = document.createElement(tag.toLowerCase());
    for (const attr of Array.from(node.attributes)) {
      const name = attr.name.toLowerCase();
      if (!ALLOWED_ATTRS.has(name)) continue;
      const val = attr.value || "";
      if (name === "href") {
        if (!SAFE_HREF_RE.test(val.trim())) continue;
      }
      el.setAttribute(name, val);
    }
    if (tag === "A" && /^https:\/\//i.test(el.getAttribute("href") || "")) {
      el.setAttribute("rel", "noopener noreferrer");
      el.setAttribute("referrerpolicy", "no-referrer");
    }
    for (const child of Array.from(node.childNodes)) {
      const safe = cloneSafeNode(child);
      if (safe) el.appendChild(safe);
    }
    return el;
  }

  function renderSafeHtml(el, htmlStr) {
    const tpl = document.createElement("template");
    tpl.innerHTML = String(htmlStr || "");
    const frag = document.createDocumentFragment();
    for (const child of Array.from(tpl.content.childNodes)) {
      const safe = cloneSafeNode(child);
      if (safe) frag.appendChild(safe);
    }
    el.textContent = "";
    el.appendChild(frag);
  }

  function captureZhSnapshot() {
    if (zhSnapshot) return zhSnapshot;
    const textNodes = [];
    document.querySelectorAll("[data-i18n]").forEach((el) => {
      textNodes.push({ el, key: el.getAttribute("data-i18n"), value: el.textContent });
    });
    const htmlNodes = [];
    document.querySelectorAll("[data-i18n-html]").forEach((el) => {
      htmlNodes.push({ el, key: el.getAttribute("data-i18n-html"), value: el.innerHTML });
    });
    const attrNodes = [];
    document.querySelectorAll("[data-i18n-attr]").forEach((el) => {
      const pairs = parseAttrSpec(el.getAttribute("data-i18n-attr")).map(([attr, key]) => ({
        attr,
        key,
        value: el.getAttribute(attr) || "",
      }));
      attrNodes.push({ el, pairs });
    });
    const hrefNodes = [];
    document.querySelectorAll("[data-i18n-href]").forEach((el) => {
      hrefNodes.push({ el, base: el.getAttribute("data-i18n-href") || "/" });
    });
    const shotNodes = [];
    document.querySelectorAll("img[data-i18n-shot]").forEach((el) => {
      const file = el.getAttribute("data-i18n-shot");
      if (file) shotNodes.push({ el, file });
    });
    zhSnapshot = {
      title: document.title,
      textNodes,
      htmlNodes,
      attrNodes,
      hrefNodes,
      shotNodes,
    };
    return zhSnapshot;
  }

  function interpolate(template, vars) {
    if (!vars || typeof vars !== "object") return template;
    return String(template).replace(/\{([a-zA-Z0-9_]+)\}/g, (match, k) =>
      Object.prototype.hasOwnProperty.call(vars, k) ? String(vars[k]) : match,
    );
  }

  function formatDictValue(val) {
    return interpolate(String(val), { version: APP_VERSION });
  }

  function t(key, vars, fallback) {
    let raw = null;
    if (currentDict && Object.prototype.hasOwnProperty.call(currentDict, key)) {
      raw = currentDict[key];
    } else if (dictCache.has(DEFAULT_SLUG)) {
      const zh = dictCache.get(DEFAULT_SLUG);
      if (zh && Object.prototype.hasOwnProperty.call(zh, key)) raw = zh[key];
    }
    if (raw === null || raw === undefined) {
      raw = fallback !== undefined ? fallback : key;
    }
    const mergedVars = vars && typeof vars === "object" ? { version: APP_VERSION, ...vars } : { version: APP_VERSION };
    return interpolate(String(raw), mergedVars);
  }

  function detectInitialSlug() {
    const pathInfo = parsePathInfo(window.location.pathname);
    if (pathInfo.slug) return pathInfo.slug;

    try {
      const params = new URLSearchParams(window.location.search);
      const q = normalizeTag(params.get("lang"));
      if (q) return q;
    } catch {}

    try {
      const stored = normalizeTag(localStorage.getItem(STORAGE_KEY));
      if (stored) return stored;
    } catch {}

    const navLangs = Array.isArray(navigator.languages) && navigator.languages.length
      ? navigator.languages
      : (navigator.language ? [navigator.language] : []);
    let sawNonEmptyTag = false;
    let sawZhTag = false;
    for (const candidate of navLangs) {
      const raw = String(candidate || "").trim().toLowerCase().replace(/_/g, "-");
      if (!raw) continue;
      sawNonEmptyTag = true;
      if (raw === "zh" || raw.startsWith("zh-")) sawZhTag = true;
      const matched = normalizeTag(raw);
      if (matched) return matched;
    }
    if (sawNonEmptyTag && !sawZhTag) return "en";

    return DEFAULT_SLUG;
  }

  async function fetchDict(slug) {
    if (dictCache.has(slug)) return dictCache.get(slug);
    const res = await fetch(`/i18n/${encodeURIComponent(slug)}.json?v=${VERSION_TAG}`, {
      cache: "force-cache",
    });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const data = await res.json();
    if (!data || typeof data !== "object" || Array.isArray(data)) {
      throw new Error("invalid_i18n_json");
    }
    dictCache.set(slug, data);
    return data;
  }

  function applyLocaleToDom(slug, dict) {
    const snap = captureZhSnapshot();
    const loc = LOCALE_BY_SLUG.get(slug) || LOCALES[0];

    document.documentElement.setAttribute("lang", loc.bcp47);

    if (slug === DEFAULT_SLUG && !dict) {
      for (const item of snap.textNodes) {
        item.el.textContent = item.value;
      }
      document.title = snap.title;
      for (const item of snap.htmlNodes) {
        item.el.innerHTML = item.value;
      }
      for (const item of snap.attrNodes) {
        for (const p of item.pairs) {
          item.el.setAttribute(p.attr, p.value);
        }
      }
    } else if (dict) {
      for (const item of snap.textNodes) {
        if (Object.prototype.hasOwnProperty.call(dict, item.key)) {
          const val = formatDictValue(dict[item.key]);
          item.el.textContent = val;
          if (item.el.tagName === "TITLE") document.title = val;
        }
      }
      for (const item of snap.htmlNodes) {
        if (Object.prototype.hasOwnProperty.call(dict, item.key)) {
          renderSafeHtml(item.el, formatDictValue(dict[item.key]));
        }
      }
      for (const item of snap.attrNodes) {
        for (const p of item.pairs) {
          if (Object.prototype.hasOwnProperty.call(dict, p.key)) {
            item.el.setAttribute(p.attr, formatDictValue(dict[p.key]));
          }
        }
      }
    }

    for (const item of snap.hrefNodes) {
      item.el.setAttribute("href", buildLocalizedUrl(loc.slug, item.base));
    }

    const shotSlug = SHOT_LOCALES.has(loc.slug) ? loc.slug : "en";
    for (const item of snap.shotNodes) {
      const webpFile = item.file.replace(/\.png$/i, "-540w.webp");
      const baseDir = shotSlug === DEFAULT_SLUG ? "/screenshots" : `/screenshots/${shotSlug}`;
      const nextSrc = `${baseDir}/${item.file}?v=${VERSION_TAG}`;
      const nextSrcset = `${baseDir}/${webpFile}?v=${VERSION_TAG} 540w, ${nextSrc} 1080w`;
      if (item.el.getAttribute("src") !== nextSrc) {
        item.el.setAttribute("src", nextSrc);
      }
      if (item.el.getAttribute("srcset") !== nextSrcset) {
        item.el.setAttribute("srcset", nextSrcset);
      }
    }

    const labelEl = document.getElementById("langSwitcherLabel");
    if (labelEl) labelEl.textContent = loc.shortLabel;
    const btnEl = document.getElementById("langSwitcherBtn");
    if (btnEl) btnEl.setAttribute("title", loc.label);
    const curEl = document.getElementById("langMenuCurrent");
    if (curEl) curEl.textContent = loc.label;

    updateLangMenuActiveState(loc.slug);
  }

  let langMenuBuilt = false;

  function buildLangMenu() {
    const menu = document.getElementById("langMenu");
    if (!menu || langMenuBuilt) return;
    langMenuBuilt = true;
    menu.textContent = "";

    const head = document.createElement("div");
    head.className = "lang-menu-head";
    const headTitle = document.createElement("span");
    headTitle.className = "lang-menu-cur";
    const iconSvg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    iconSvg.setAttribute("width", "16");
    iconSvg.setAttribute("height", "16");
    iconSvg.setAttribute("viewBox", "0 0 24 24");
    iconSvg.setAttribute("fill", "none");
    iconSvg.setAttribute("stroke", "currentColor");
    iconSvg.setAttribute("stroke-width", "2");
    iconSvg.setAttribute("stroke-linecap", "round");
    iconSvg.setAttribute("stroke-linejoin", "round");
    iconSvg.setAttribute("aria-hidden", "true");
    const c = document.createElementNS("http://www.w3.org/2000/svg", "circle");
    c.setAttribute("cx", "12");
    c.setAttribute("cy", "12");
    c.setAttribute("r", "10");
    const p1 = document.createElementNS("http://www.w3.org/2000/svg", "path");
    p1.setAttribute("d", "M2 12h20");
    const p2 = document.createElementNS("http://www.w3.org/2000/svg", "path");
    p2.setAttribute("d", "M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z");
    iconSvg.appendChild(c);
    iconSvg.appendChild(p1);
    iconSvg.appendChild(p2);
    const curText = document.createElement("span");
    curText.id = "langMenuCurrent";
    const activeLoc = LOCALE_BY_SLUG.get(currentSlug) || LOCALES[0];
    curText.textContent = activeLoc.label;
    headTitle.appendChild(iconSvg);
    headTitle.appendChild(curText);
    const closeBtn = document.createElement("button");
    closeBtn.type = "button";
    closeBtn.className = "lang-menu-close";
    closeBtn.id = "langMenuCloseBtn";
    closeBtn.setAttribute("aria-label", t("ui.lang_close", null, "關閉語言選單"));
    closeBtn.textContent = "✕";
    closeBtn.addEventListener("click", () => closeLangMenu(true));
    head.appendChild(headTitle);
    head.appendChild(closeBtn);
    menu.appendChild(head);

    for (const grp of GROUP_META) {
      const section = document.createElement("div");
      section.className = "lang-menu-group";

      const title = document.createElement("div");
      title.className = "lang-menu-title";
      title.setAttribute("data-lang-group-key", grp.key);
      title.textContent = t(grp.key, null, grp.fallback);
      section.appendChild(title);

      const grid = document.createElement("div");
      grid.className = "lang-menu-grid";

      for (const loc of LOCALES) {
        if (loc.group !== grp.id) continue;
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "lang-option";
        btn.setAttribute("data-lang-slug", loc.slug);
        btn.setAttribute("lang", loc.bcp47);
        btn.textContent = loc.label;
        btn.addEventListener("click", () => {
          closeLangMenu(true);
          setLang(loc.slug, { updateUrl: true });
        });
        grid.appendChild(btn);
      }

      section.appendChild(grid);
      menu.appendChild(section);
    }
    updateLangMenuActiveState(currentSlug);
  }

  function updateLangMenuActiveState(activeSlug) {
    const menu = document.getElementById("langMenu");
    if (!menu) return;
    const closeBtn = menu.querySelector("#langMenuCloseBtn");
    if (closeBtn) {
      closeBtn.setAttribute("aria-label", t("ui.lang_close", null, "關閉語言選單"));
    }
    menu.querySelectorAll("[data-lang-group-key]").forEach((el) => {
      const key = el.getAttribute("data-lang-group-key");
      const meta = GROUP_META.find((g) => g.key === key);
      el.textContent = t(key, null, meta ? meta.fallback : "");
    });
    menu.querySelectorAll(".lang-option").forEach((btn) => {
      const isCurrent = btn.getAttribute("data-lang-slug") === activeSlug;
      btn.classList.toggle("is-active", isCurrent);
      if (isCurrent) btn.setAttribute("aria-current", "true");
      else btn.removeAttribute("aria-current");
    });
  }

  function closeLangMenu(restoreFocus) {
    const btn = document.getElementById("langSwitcherBtn");
    const menu = document.getElementById("langMenu");
    if (!btn || !menu || menu.hidden) return;
    menu.hidden = true;
    btn.classList.remove("is-open");
    btn.setAttribute("aria-expanded", "false");
    if (restoreFocus) btn.focus();
  }

  function openLangMenu() {
    const btn = document.getElementById("langSwitcherBtn");
    const menu = document.getElementById("langMenu");
    if (!btn || !menu) return;
    buildLangMenu();
    updateLangMenuActiveState(currentSlug);
    menu.hidden = false;
    btn.classList.add("is-open");
    btn.setAttribute("aria-expanded", "true");
    const activeOpt = menu.querySelector(".lang-option.is-active") || menu.querySelector(".lang-option");
    if (activeOpt) activeOpt.focus();
  }

  function wireSwitcher() {
    const btn = document.getElementById("langSwitcherBtn");
    const menu = document.getElementById("langMenu");
    if (!btn || !menu) return;
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      if (menu.hidden) openLangMenu();
      else closeLangMenu(true);
    });
    menu.addEventListener("click", (e) => {
      e.stopPropagation();
    });
    document.addEventListener("click", (e) => {
      if (!menu.hidden && !menu.contains(e.target) && e.target !== btn) {
        closeLangMenu(false);
      }
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && !menu.hidden) {
        closeLangMenu(true);
      }
    });
  }

  async function setLang(rawSlug, opts) {
    const slug = normalizeTag(rawSlug) || DEFAULT_SLUG;
    const options = opts || {};
    const updateUrl = options.updateUrl !== false;

    let dict = null;
    try {
      dict = await fetchDict(slug);
    } catch {
      if (slug !== DEFAULT_SLUG) {
        currentSlug = DEFAULT_SLUG;
        currentDict = dictCache.get(DEFAULT_SLUG) || null;
        applyLocaleToDom(DEFAULT_SLUG, currentDict);
        return false;
      }
    }

    currentSlug = slug;
    currentDict = dict;
    applyLocaleToDom(slug, dict);

    try {
      localStorage.setItem(STORAGE_KEY, slug);
    } catch {}

    if (updateUrl && window.history && typeof window.history.replaceState === "function") {
      const info = parsePathInfo(window.location.pathname);
      const nextBase = buildLocalizedUrl(slug, info.pagePath);
      const nextUrl = `${nextBase}${window.location.hash || ""}`;
      if (nextUrl !== `${window.location.pathname}${window.location.hash || ""}`) {
        window.history.replaceState(null, "", nextUrl);
      }
    }

    const loc = LOCALE_BY_SLUG.get(slug) || LOCALES[0];
    document.dispatchEvent(new CustomEvent("kw:langchange", { detail: { slug: loc.slug, bcp47: loc.bcp47 } }));
    return true;
  }

  captureZhSnapshot();
  wireSwitcher();

  const initialSlug = detectInitialSlug();
  const ready = (async () => {
    if (initialSlug === DEFAULT_SLUG) {
      try {
        currentDict = await fetchDict(DEFAULT_SLUG);
      } catch {
        currentDict = null;
      }
      applyLocaleToDom(DEFAULT_SLUG, null);
      document.dispatchEvent(new CustomEvent("kw:langchange", { detail: { slug: DEFAULT_SLUG, bcp47: "zh-Hant" } }));
      return DEFAULT_SLUG;
    }
    const ok = await setLang(initialSlug, { updateUrl: false });
    return ok ? initialSlug : DEFAULT_SLUG;
  })();

  window.KWI18n = {
    LOCALES,
    getLang: () => currentSlug,
    setLang,
    t,
    ready,
  };
})();
