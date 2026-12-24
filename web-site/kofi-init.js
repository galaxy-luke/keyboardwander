(() => {
  if (typeof window.kofiWidgetOverlay !== "undefined") {
    window.kofiWidgetOverlay.draw("kiliancraft", {
      type: "floating-chat",
      "floating-chat.donateButton.text": "Support me",
      "floating-chat.donateButton.background-color": "#fcbf47",
      "floating-chat.donateButton.text-color": "#323842",
      "floating-chat.stylesheets": "[]",
    });
  }
})();
