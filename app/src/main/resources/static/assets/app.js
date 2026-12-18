// Progressive enhancement only: every control works as a plain form without this script.
(function () {
  'use strict';
  var form = document.getElementById('filters');
  if (!form) { return; }
  // Choosing a radio or checkbox in a filter panel applies the filter at once.
  form.addEventListener('change', function (e) {
    var t = e.target;
    if (t && (t.type === 'radio' || t.type === 'checkbox')) { form.submit(); }
  });
  // Only one panel open at a time.
  var panels = form.querySelectorAll('details.dd');
  panels.forEach(function (p) {
    p.addEventListener('toggle', function () {
      if (p.open) { panels.forEach(function (o) { if (o !== p) { o.open = false; } }); }
    });
  });
})();
