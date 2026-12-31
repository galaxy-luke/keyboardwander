(() => {
  try {
    const saved = localStorage.getItem("keyboardwander_web_theme");
    if (saved === "dark" || saved === "light") {
      document.documentElement.setAttribute("data-theme", saved);
    } else {
      document.documentElement.setAttribute("data-theme", "light");
    }
  } catch {
    document.documentElement.setAttribute("data-theme", "light");
  }
})();
