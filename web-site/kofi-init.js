(() => {
  if (typeof window.kofiWidgetOverlay !== "undefined") {
    window.kofiWidgetOverlay.draw("kiliancraft", {
      type: "floating-chat",
      "floating-chat.donateButton.text": "請我喝一杯咖啡交個朋友",
      "floating-chat.donateButton.background-color": "#00b9fe",
      "floating-chat.donateButton.text-color": "#fff",
      "floating-chat.stylesheets": "[]",
    });
  }

  const slot = document.getElementById("kofiInlineSlot");
  if (slot && typeof window.kofiwidget2 !== "undefined") {
    window.kofiwidget2.init("請我喝一杯咖啡交個朋友", "#00B9FE", "I0K525EPIM");
    const cleaned = window.kofiwidget2
      .getHTML()
      .replace(/<link[^>]*fonts\.googleapis\.com[^>]*>/gi, "")
      .replace(/<img\b(?![^>]*referrerpolicy=)/i, '<img referrerpolicy="no-referrer" ')
      .replace('target="_blank"', 'target="_blank" rel="noopener noreferrer"');
    slot.innerHTML = cleaned;
  }
})();
