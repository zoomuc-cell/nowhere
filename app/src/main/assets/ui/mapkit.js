// 지도 그리기. 앱 화면(app.js)과 보고서(report.js)가 함께 쓴다.
(function (root) {
  'use strict';
  var BLUE = '#1259C3', INK = '#0C1C2E', MINT = '#19D3B5';

  function create(element, options) {
    var map = L.map(element, Object.assign({zoomControl: false, attributionControl: false}, options));
    L.control.attribution({prefix: false, position: 'topleft'}).addTo(map);
    // OpenStreetMap은 어느 앱이 부르는지 알 수 있도록 주소(Referer)를 보내야 한다
    var tiles = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
      maxZoom: 19,
      referrerPolicy: 'strict-origin-when-cross-origin',
      attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>'
    }).addTo(map);
    map.createPane('cones').style.zIndex = 550;   // 방향 부채꼴은 늘 사진 아래에
    map.setView([37.5665, 126.978], 12);
    return {map: map, tiles: tiles};
  }

  function drawRoute(layer, moves) {
    var segments = Core.segments(moves).filter(function (s) { return s.points.length > 1; });
    var lines = segments.map(function (s) {
      return {vehicle: s.mode === 'VEHICLE', points: s.points.map(function (p) { return [p[1], p[2]]; })};
    });
    lines.forEach(function (line) {
      L.polyline(line.points, {color: '#fff', weight: 11, opacity: 1, interactive: false}).addTo(layer);
    });
    lines.forEach(function (line) {
      L.polyline(line.points, {
        color: BLUE, weight: 6, opacity: 1, interactive: false,
        dashArray: line.vehicle ? '1 11' : null
      }).addTo(layer);
    });
  }

  function cone(size, degrees, width, opacity) {
    return '<svg class="cone" width="' + size * 2 + '" height="' + size * 2 + '" viewBox="' +
      [-size, -size, size * 2, size * 2].join(' ') + '" aria-hidden="true"><path d="' +
      Core.conePath(size, degrees, width) + '" fill="' + MINT + '" fill-opacity="' + opacity + '"/></svg>';
  }

  function drawCone(layer, photo, size) {
    L.marker([photo.lat, photo.lng], {pane: 'cones', interactive: false, keyboard: false,
      icon: L.divIcon({className: '', iconSize: [0, 0], html: cone(size, photo.az, 56, 0.75)})}).addTo(layer);
  }

  // 사진 칸에 얹는 작은 방향판
  function dial(degrees) {
    return '<svg class="dial" viewBox="-22 -22 44 44" aria-hidden="true"><circle r="21" fill="#fff"/><path d="' +
      Core.conePath(20, degrees, 70) + '" fill="' + MINT + '"/><circle r="3.4" fill="' + INK + '"/></svg>';
  }

  function compass(degrees) {
    var ticks = '';
    for (var d = 0; d < 360; d += 15) {
      ticks += '<path transform="rotate(' + d + ')" d="M0 -56V' + (d % 45 ? -50 : -46) + '" stroke="' + INK +
        '" stroke-opacity="' + (d % 90 ? 0.35 : 0.9) + '" stroke-width="1.6"/>';
    }
    var labels = [['북', 0, -36], ['동', 36, 0], ['남', 0, 36], ['서', -36, 0]].map(function (l) {
      return '<text x="' + l[1] + '" y="' + (l[2] + 4.5) + '" text-anchor="middle">' + l[0] + '</text>';
    }).join('');
    return '<svg class="compass" viewBox="-60 -60 120 120" aria-hidden="true"><path d="' +
      Core.conePath(56, degrees, 58) + '" fill="' + MINT + '"/>' + ticks + labels +
      '<circle r="5" fill="' + INK + '"/></svg>';
  }

  root.MapKit = {create: create, drawRoute: drawRoute, cone: cone, drawCone: drawCone, dial: dial, compass: compass};
})(this);
