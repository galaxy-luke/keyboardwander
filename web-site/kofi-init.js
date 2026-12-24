(() => {
  if (typeof window.kofiWidgetOverlay !== "undefined") {
    window.kofiWidgetOverlay.draw("kiliancraft", {
      type: "floating-chat",
      "floating-chat.donateButton.text": "請喝杯咖啡",
      "floating-chat.donateButton.background-color": "#FCBF47",
      "floating-chat.donateButton.text-color": "#24292F",
      "floating-chat.stylesheets": "[]",
    });
  }

  const slot = document.getElementById("kofiInlineSlot");
  if (slot && typeof window.kofiwidget2 !== "undefined") {
    window.kofiwidget2.init("請開發者喝杯咖啡", "#FCBF47", "I0K525EPIM");
    const cleaned = window.kofiwidget2
      .getHTML()
      .replace(/<link[^>]*fonts\.googleapis\.com[^>]*>/gi, "")
      .replace(/<img\b(?![^>]*referrerpolicy=)/i, '<img referrerpolicy="no-referrer" ')
      .replace('target="_blank"', 'target="_blank" rel="noopener noreferrer"');
    slot.innerHTML = cleaned;
  }
})();
