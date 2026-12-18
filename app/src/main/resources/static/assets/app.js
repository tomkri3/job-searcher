// Progressive enhancement only: every control works as a plain form without this script.
(function () {
  'use strict';
  var root = document.documentElement;

  // Keep the sticky offsets equal to the real heights (the app bar wraps at medium widths).
  function track(selector, variable) {
    var el = document.querySelector(selector);
    if (!el) { return; }
    var update = function () {
      root.style.setProperty(variable, el.getBoundingClientRect().height + 'px');
    };
    update();
    if (window.ResizeObserver) { new ResizeObserver(update).observe(el); }
    else { window.addEventListener('resize', update); }
  }
  track('.appbar', '--appbar-h');
  track('.columns-head', '--colhead-h');

  var form = document.getElementById('filters');
  if (!form) { return; }
  var phone = window.matchMedia('(max-width: 640px)');
  var box = form.querySelector('details.filterbox');
  var panels = form.querySelectorAll('details.dd');

  // Phone: one "Filtry" panel, closed at first, all five filters open inside it, applied by one button.
  // Wide screens: the five dropdowns, closed, applied as soon as a choice is made.
  function layout() {
    root.classList.toggle('phone', phone.matches);
    root.classList.toggle('flat', phone.matches);
    if (box) { box.open = !phone.matches; }
    panels.forEach(function (p) { p.open = phone.matches; });
  }
  layout();
  if (phone.addEventListener) { phone.addEventListener('change', layout); }

  form.addEventListener('change', function (e) {
    var t = e.target;
    if (!phone.matches && t && (t.type === 'radio' || t.type === 'checkbox')) { form.submit(); }
  });
  // Wide screens: only one dropdown open at a time.
  panels.forEach(function (p) {
    p.addEventListener('toggle', function () {
      if (p.open && !phone.matches) { panels.forEach(function (o) { if (o !== p) { o.open = false; } }); }
    });
  });
})();
