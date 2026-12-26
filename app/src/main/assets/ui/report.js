// 기록 보고서. 앱이 window.REPORT = {title, photos, moves}를 넣어 준다.
(function () {
  'use strict';
  window.NW = {
    setInsets: function (top, right, bottom) {
      document.documentElement.style.setProperty('--nt', top + 'px');
      document.documentElement.style.setProperty('--nb', bottom + 'px');
    }
  };
  var data = window.REPORT;
  if (!data) { return; }
  var esc = Core.escapeHtml, moves = data.moves, photos = data.photos;
  photos.forEach(function (photo, i) { photo.number = i + 1; });

  function dateOf(ms) {
    var d = new Date(ms);
    return d.getFullYear() + '년 ' + (d.getMonth() + 1) + '월 ' + d.getDate() + '일';
  }
  function stamp(ms) { return dateOf(ms) + ' ' + Core.clock(ms, true); }
  function cell(value, label) { return '<div><strong>' + value + '</strong><span>' + label + '</span></div>'; }

  var times = moves.map(function (m) { return m[0]; }).concat(photos.map(function (p) { return p.time; }));
  var start = times.reduce(function (a, b) { return Math.min(a, b); }, Infinity);
  var end = times.reduce(function (a, b) { return Math.max(a, b); }, -Infinity);
  var sum = Core.summary(moves), lastDay = '';

  var timeline = Core.timeline(moves, photos).map(function (event) {
    var day = dateOf(event.time), head = '';
    if (day !== lastDay) { lastDay = day; head = '<div class="day">' + day + '</div>'; }
    var text;
    if (event.type === 'photo') {
      text = event.photos.map(function (p) { return '사진 ' + p.number + ', ' + Core.directionName(p.az) + ' ' + Math.round(p.az) % 360 + '도'; }).join('<br>');
    } else {
      var s = event.segment;
      text = '<strong>' + Core.modeName(s.mode) + '</strong><br><span class="sub">' + (s.mode === 'STATIONARY' || s.distance < 1 ? '' : Core.distanceParts(s.distance).join('') + ', ') +
        Core.clock(s.end) + '까지, 위치 기록 ' + s.points.length + '개</span>';
    }
    return head + '<div class="line"><time>' + Core.clock(event.time) + '</time><div>' + text + '</div></div>';
  }).join('');

  document.getElementById('report').innerHTML = '<h1>NOWHERE 기록 보고서</h1><p class="sub">' + stamp(start) + '부터<br>' + stamp(end) + '까지</p>' +
    '<div class="nums">' + cell(Core.distanceParts(sum.distance).join(''), '이동 거리') + cell(photos.length + '장', '사진') +
    cell(Core.durationText(sum.duration), '이동 시간') + '</div>' +
    '<h2>지도</h2><div id="report-map"></div><p class="key">실선은 걷기, 점선은 차로 이동입니다. 숫자는 사진 번호, 부채꼴은 바라본 방향입니다.</p>' +
    '<h2>시간순 기록</h2>' + timeline +
    (photos.length ? '<h2>사진</h2>' + photos.map(function (p) {
      return '<section class="photo">' + (p.img ? '<img alt="" src="' + p.img + '">' : '<p class="sub">사진 파일을 찾을 수 없습니다.</p>') +
        '<div class="meta"><div><h3>사진 ' + p.number + (p.cat ? ', ' + esc(p.cat) : '') + '</h3><p class="sub">' + stamp(p.time) + '<br>' +
        Core.position(p.lat, p.lng) + '<br>위치 오차 약 ' + Math.round(p.acc) + 'm, 고도 ' + Math.round(p.alt) + 'm<br>' +
        Core.directionName(p.az) + ' ' + p.az.toFixed(1) + '도' + (p.dacc < 2 ? ' (나침반 불안정)' : '') + ', ' + Core.modeNow(p.mode) +
        '</p></div>' + MapKit.compass(p.az) + '</div></section>';
    }).join('') : '') +
    (moves.length ? '<h2>위치 기록 ' + moves.length.toLocaleString('ko-KR') + '개</h2><table><thead><tr><th>시각</th><th>좌표</th><th>오차</th><th>상태</th></tr></thead><tbody>' +
      moves.map(function (m) {
        var d = new Date(m[0]);
        return '<tr><td>' + (d.getMonth() + 1) + '/' + d.getDate() + ' ' + d.toTimeString().slice(0, 8) + '</td><td>' + Core.position(m[1], m[2]) +
          '</td><td>' + Math.round(m[4]) + 'm</td><td>' + Core.modeName(m[3]) + '</td></tr>';
      }).join('') + '</tbody></table>' : '');

  // 인쇄할 때 종이 폭에 맞춰 늘어나면 지도 한쪽이 비므로 화면에서 본 폭으로 고정한다
  var box = document.getElementById('report-map');
  box.style.width = box.clientWidth + 'px';
  var map = MapKit.create(document.getElementById('report-map'), {scrollWheelZoom: false, fadeAnimation: false}).map;
  MapKit.drawRoute(L.layerGroup().addTo(map), moves);
  photos.forEach(function (p) {
    MapKit.drawCone(map, p, 58);
    L.marker([p.lat, p.lng], {interactive: false, icon: L.divIcon({className: '', iconSize: [0, 0],
      html: '<div class="num">' + p.number + '</div>'})}).addTo(map);
  });
  var points = moves.filter(function (m) { return m[4] <= 100; }).map(function (m) { return [m[1], m[2]]; })
    .concat(photos.map(function (p) { return [p.lat, p.lng]; }));
  if (points.length) { map.fitBounds(points, {padding: [50, 50], maxZoom: 17, animate: false}); }

  document.getElementById('save').addEventListener('click', function () { window.Android.savePdf(); });
})();
