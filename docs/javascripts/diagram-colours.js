// Mermaid's defaults for section labels and arrowheads are hard-coded colours inside a
// closed shadow root, so CSS cannot recolour them; add rules to the style sheet Material
// hands to mermaid.initialize instead.
(function () {
  var rules =
    ".sectionTitle,.sectionTitle>tspan{fill:var(--md-mermaid-sequence-loop-fg-color)}" +
    "[id$='-arrowhead'] path{fill:var(--md-mermaid-sequence-message-line-color);" +
    "stroke:var(--md-mermaid-sequence-message-line-color)}";
  Object.defineProperty(window, "mermaid", {
    configurable: true,
    get: function () {
      return undefined;
    },
    set: function (mermaid) {
      var initialize = mermaid.initialize.bind(mermaid);
      mermaid.initialize = function (config) {
        initialize(Object.assign({}, config, { themeCSS: (config.themeCSS || "") + rules }));
      };
      Object.defineProperty(window, "mermaid", { value: mermaid, writable: true, configurable: true });
    },
  });
})();
