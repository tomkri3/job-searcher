/* Map of the offers: Leaflet + markercluster, data from /mapa/data (same filters as the list). */
(function () {
  'use strict';

  var el = document.getElementById('map');
  if (!el || typeof L === 'undefined') {
    return;
  }
  var status = document.getElementById('mapstatus');

  // The map fills the screen below the app bar and the filter line.
  function resize() {
    var top = el.getBoundingClientRect().top + window.pageYOffset;
    var below = document.getElementById('mapunplaced');
    var reserve = 20 + (below && !below.hidden ? below.offsetHeight : 0);
    el.style.height = Math.max(280, window.innerHeight - top - reserve) + 'px';
    if (map) {
      map.invalidateSize();
    }
  }

  var map = null;
  resize();
  map = L.map(el, { zoomControl: true, maxZoom: 19 }).setView([49.8, 15.5], 7);
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
  }).addTo(map);
  window.addEventListener('resize', resize);

  function plural(n, one, few, many) {
    return n === 1 ? one : (n >= 2 && n <= 4 ? few : many);
  }

  function icon(count, tier) {
    var size = count > 99 ? 40 : 34;
    return L.divIcon({
      className: 'pinwrap',
      html: '<span class="pin tier-' + tier + '">' + (count > 1 ? count : '') + '</span>',
      iconSize: [size, size],
      iconAnchor: [size / 2, size / 2],
      popupAnchor: [0, -size / 2]
    });
  }

  function popup(point, jobBase) {
    var box = document.createElement('div');
    box.className = 'mappopup';
    var head = document.createElement('div');
    head.className = 'mappopup-head';
    var n = point.jobs.length;
    head.textContent = n + ' ' + plural(n, 'nabídka', 'nabídky', 'nabídek') + ' na tomto místě';
    box.appendChild(head);
    var list = document.createElement('ul');
    list.className = 'mappopup-list';
    point.jobs.forEach(function (job) {
      var li = document.createElement('li');
      var a = document.createElement('a');
      a.className = 'mappopup-job';
      a.href = jobBase + job.id;
      var title = document.createElement('span');
      title.className = 'mappopup-title';
      title.textContent = job.title;
      a.appendChild(title);
      if (job.fresh) {
        var badge = document.createElement('span');
        badge.className = 'badge';
        badge.textContent = 'nové';
        a.appendChild(badge);
      }
      var meta = document.createElement('span');
      meta.className = 'mappopup-meta';
      meta.textContent = [job.employer, job.wage].filter(Boolean).join(' · ');
      a.appendChild(meta);
      li.appendChild(a);
      list.appendChild(li);
    });
    box.appendChild(list);
    return box;
  }

  function legend(groups) {
    var box = document.getElementById('maplegend');
    groups.forEach(function (g) {
      var item = document.createElement('span');
      item.className = 'maplegend-item';
      var sw = document.createElement('span');
      sw.className = 'pin small tier-' + g.tier;
      item.appendChild(sw);
      item.appendChild(document.createTextNode(' ' + (g.label || 'Nabídky')));
      box.appendChild(item);
    });
  }

  function draw(data) {
    var jobBase = el.getAttribute('data-job');
    var cluster = L.markerClusterGroup({
      maxClusterRadius: 45,
      showCoverageOnHover: false,
      iconCreateFunction: function (c) {
        var total = 0;
        var tier = 9;
        c.getAllChildMarkers().forEach(function (m) {
          total += m.options.count;
          tier = Math.min(tier, m.options.tier);
        });
        return icon(total, tier);
      }
    });
    var bounds = [];
    data.points.forEach(function (p) {
      var m = L.marker([p.lat, p.lon], {
        icon: icon(p.jobs.length, p.tier),
        count: p.jobs.length,
        tier: p.tier,
        keyboard: true,
        title: p.jobs.length + ' ' + plural(p.jobs.length, 'nabídka', 'nabídky', 'nabídek')
      });
      m.bindPopup(function () { return popup(p, jobBase); }, {
        maxWidth: Math.min(340, window.innerWidth - 60),
        minWidth: Math.min(240, window.innerWidth - 60),
        autoPanPaddingTopLeft: [56, 16],
        autoPanPaddingBottomRight: [16, 16]
      });
      cluster.addLayer(m);
      bounds.push([p.lat, p.lon]);
    });
    map.addLayer(cluster);
    legend(data.groups);

    if (bounds.length) {
      map.fitBounds(bounds, { padding: [30, 30], maxZoom: 15 });
      status.textContent = '';
    } else {
      status.textContent = 'Žádná z nabídek nemá na mapě místo.';
    }

    var unplaced = document.getElementById('mapunplaced');
    if (data.unplaced > 0) {
      var n = data.unplaced;
      document.getElementById('mapunplaced-text').textContent =
        n + ' ' + plural(n, 'nabídka nemá', 'nabídky nemají', 'nabídek nemá') + ' na mapě místo.';
      unplaced.hidden = false;
      resize();
    }
  }

  status.textContent = 'Načítám nabídky…';
  fetch(el.getAttribute('data-url'), { credentials: 'same-origin', headers: { Accept: 'application/json' } })
    .then(function (r) {
      if (!r.ok) { throw new Error('HTTP ' + r.status); }
      return r.json();
    })
    .then(draw)
    .catch(function () {
      status.textContent = 'Nabídky se nepodařilo načíst. Zkuste stránku obnovit.';
    });
}());
