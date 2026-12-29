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
})();
