// A table wider than the screen scrolls sideways inside Material's .md-typeset__scrollwrap.
// Mark the side that hides more columns, so docs/stylesheets/extra.css can fade that edge
// and the reader knows to swipe.
document$.subscribe(function () {
  document.querySelectorAll(".md-typeset__scrollwrap").forEach(function (wrap) {
    function markHiddenSides() {
      var hiddenRight = wrap.scrollWidth - wrap.clientWidth - wrap.scrollLeft;
      wrap.classList.toggle("sp-more-left", wrap.scrollLeft > 1);
      wrap.classList.toggle("sp-more-right", hiddenRight > 1);
    }
    markHiddenSides();
    wrap.addEventListener("scroll", markHiddenSides, { passive: true });
    window.addEventListener("resize", markHiddenSides);
  });
});
