// NOWHERE 화면. 안드로이드와 아이폰이 같은 파일을 쓴다.
// 화면 -> 앱: window.Android.함수(문자열...)   앱 -> 화면: NW.함수(...)
(function () {
  'use strict';

  var $ = function (id) { return document.getElementById(id); };
  var esc = Core.escapeHtml;
  var UNASSIGNED = '분류 안 됨';
  var TABS = ['map', 'photos', 'records', 'settings'];

  var state = {
    ready: false, pro: false, version: '', permission: 'granted',
    days: {}, photos: [], categories: [],
    tab: 'map', day: Core.dayKey(new Date()), live: null,
    filter: null, selecting: false, selected: new Set(), detail: null
  };
  var followToday = true;
  var moves = {};          // 날짜 -> [[시각, 위도, 경도, 이동 상태, 오차], ...]
  var map, tiles, routeLayer, photoLayer, meMarker, highlighted = null;
  var needsFit = true;

  function native(name) {
    var bridge = window.Android;
    if (!bridge || typeof bridge[name] !== 'function') { return; }
    bridge[name].apply(bridge, Array.prototype.slice.call(arguments, 1).map(String));
  }

  function icon(name) { return '<svg class="ic" aria-hidden="true"><use href="#i-' + name + '"/></svg>'; }
  function today() { return Core.dayKey(new Date()); }
  function photoDay(photo) { return Core.dayKey(new Date(photo.time)); }
  function photoById(id) { return state.photos.find(function (p) { return p.id === id; }); }
  function photosOf(day) {
    return day === 'all' ? state.photos : state.photos.filter(function (p) { return photoDay(p) === day; });
  }
  function dayText(day, weekday) { return day === 'all' ? '전체 기간' : Core.dayLabel(day, new Date(), weekday); }

  // ---------- 사진 불러오기: 화면에 보일 때만 앱에 줄인 사진을 부탁한다 ----------

  var thumbs = new Map();   // "id@크기" -> data URL ('' = 파일 없음)
  var asked = new Set();
  var THUMB_LIMIT = 400;

  function paint(element, url) {
    if (element.tagName === 'IMG') {
      if (url) { element.src = url; } else { element.parentElement.classList.add('missing'); }
    } else if (url) {
      element.style.backgroundImage = 'url(' + url + ')';
    }
  }

  function load(element) {
    var key = element.dataset.img;
    if (thumbs.has(key)) { paint(element, thumbs.get(key)); return; }
    if (asked.has(key)) { return; }
    asked.add(key);
    var at = key.lastIndexOf('@');
    native('requestImage', key.slice(0, at), key.slice(at + 1));
  }

  var watcher = new IntersectionObserver(function (entries) {
    entries.forEach(function (entry) {
      if (entry.isIntersecting) { watcher.unobserve(entry.target); load(entry.target); }
    });
  }, {rootMargin: '300px'});

  function watchImages(root) {
    root.querySelectorAll('[data-img]').forEach(function (element) {
      if (thumbs.has(element.dataset.img)) { load(element); } else { watcher.observe(element); }
    });
  }

  function img(photo, size) { return '<img alt="" data-img="' + esc(photo.id) + '@' + size + '">'; }

  // ---------- 알림과 아래 창 ----------

  var toastTimer;
  function toast(message) {
    $('toast').textContent = message;
    $('toast').classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { $('toast').classList.remove('show'); }, 1800 + message.length * 60);
  }

  var opener = null;
  function openModal(html) {
    if ($('modal').hidden) { opener = document.activeElement; }
    $('modal').innerHTML = html;
    $('modal').hidden = $('scrim').hidden = false;
    $('modal').scrollTop = 0;
    $('app').inert = $('detail').inert = true;
    watchImages($('modal'));
    var title = $('modal-title');
    if (title) { title.tabIndex = -1; title.style.outline = 'none'; title.focus(); }
  }

  function closeModal() {
    if ($('modal').hidden) { return; }
    if (document.activeElement) { document.activeElement.blur(); }
    $('modal').hidden = $('scrim').hidden = true;
    $('modal').innerHTML = '';
    $('detail').inert = false;
    $('app').inert = !$('detail').hidden;
    if (opener && opener.isConnected) { opener.focus({preventScroll: true}); }
    opener = null;
  }

  function title(text, body) {
    return '<h2 id="modal-title">' + esc(text) + '</h2>' + (body ? '<p>' + esc(body) + '</p>' : '');
  }

  function button(act, label, value, style) {
    return '<button class="btn ' + (style || '') + '" data-act="' + act + '"' +
      (value === undefined ? '' : ' data-v="' + esc(value) + '"') + '>' + label + '</button>';
  }

  // ---------- 지도 ----------

  function setupMap() {
    var made = MapKit.create($('map'));
    map = made.map; tiles = made.tiles;
    routeLayer = L.layerGroup().addTo(map);
    photoLayer = L.layerGroup().addTo(map);
    map.on('zoomend', drawPhotos);
    var loaded = false, warned = false;
    tiles.on('tileload', function () { loaded = true; });
    tiles.on('tileerror', function () {
      if (loaded || warned || state.tab !== 'map') { return; }
      warned = true;
      toast('인터넷이 연결되지 않아 지도 배경이 안 보여요. 위치와 사진은 그대로 기록돼요.');
    });
    window.addEventListener('resize', function () { map.invalidateSize(); measurePanel(); });
  }

  function measurePanel() {
    var height = $('map-panel').offsetHeight;
    if (height) { document.documentElement.style.setProperty('--panel', height + 'px'); }
  }

  function renderMap() {
    $('map-day').textContent = dayText(state.day);
    renderGps();
    renderPanel();
    drawRoute();
    drawPhotos();
    drawMe();
    if (needsFit) { fitDay(); }
  }

  function renderPanel() {
    var rows = moves[state.day] || [], photos = photosOf(state.day), html;
    function cell(parts, label, spoken) {
      return '<div><strong' + (spoken ? ' aria-label="' + spoken + '"' : '') + '>' + parts[0] +
        (parts[1] ? '<small>' + parts[1] + '</small>' : '') + '</strong><span>' + label + '</span></div>';
    }
    if (state.day === 'all') {
      var days = Object.keys(state.days), total = days.reduce(function (n, d) { return n + state.days[d].m; }, 0);
      html = '<div class="nums">' + cell([days.length, '일'], '기록한 날') + cell([photos.length, '장'], '사진') +
        cell([total.toLocaleString('ko-KR'), '개'], '위치 기록') + '</div>' +
        (total > rows.length && rows.length ? '<p>경로는 최근 위치 ' + rows.length.toLocaleString('ko-KR') + '개만 보여요.</p>' : '');
    } else {
      var sum = Core.summary(rows);
      html = '<div class="nums">' + cell(Core.distanceParts(sum.distance), '이동 거리') + cell([photos.length, '장'], '사진') +
        cell(Core.durationParts(sum.duration), '이동 시간', Core.durationText(sum.duration)) + '</div>' +
        (state.photos.length ? '' : '<p>가운데 버튼으로 사진을 찍으면 위치와 바라본 방향이 함께 남아요.</p>');
    }
    $('map-panel').innerHTML = html;
    measurePanel();
  }

  function renderGps() {
    var live = state.live, dot, text;
    if (state.permission === 'denied') { dot = 'off'; text = '위치 권한이 꺼져 있어요'; }
    else if (!live) { dot = 'wait'; text = '위치 찾는 중'; }
    else { dot = live.acc > 30 ? 'weak' : ''; text = '위치 오차 ' + Math.round(live.acc) + 'm'; }
    $('gps').innerHTML = '<i class="' + dot + '"></i>' + text;
  }

  function drawRoute() {
    routeLayer.clearLayers();
    MapKit.drawRoute(routeLayer, moves[state.day] || []);
  }

  // 가까이 겹치는 사진은 한 묶음으로 보여 준다
  function groupPhotos(photos) {
    var groups = [];
    photos.slice().reverse().forEach(function (photo) {
      var point = map.latLngToLayerPoint([photo.lat, photo.lng]);
      var group = groups.find(function (g) { return g.point.distanceTo(point) < 46; });
      if (group) { group.photos.push(photo); } else { groups.push({point: point, photos: [photo]}); }
    });
    return groups;
  }

  function drawPhotos() {
    photoLayer.clearLayers();
    var photos = photosOf(state.day);
    // 지도에서 보기로 온 사진은 묶음의 맨 앞에 둔다
    var first = highlighted && photos.find(function (p) { return p.id === highlighted; });
    if (first) { photos = photos.filter(function (p) { return p !== first; }).concat(first); }
    groupPhotos(photos).forEach(function (group, index) {
      var photo = group.photos[0], count = group.photos.length;
      var marker = L.marker([photo.lat, photo.lng], {
        keyboard: true, zIndexOffset: photo.id === highlighted ? 900 : -index,
        alt: count > 1 ? '사진 ' + count + '장' : Core.directionName(photo.az) + '을 보고 찍은 사진',
        icon: L.divIcon({className: 'marker' + (photo.id === highlighted ? ' sel' : ''), iconSize: [0, 0],
          html: '<div class="pin" data-img="' + esc(photo.id) + '@360">' +
            (count > 1 ? '<b>' + count + '</b>' : '') + '</div>'})
      }).addTo(photoLayer);
      marker.on('click keypress', function (event) {
        if (event.type === 'keypress' && event.originalEvent.key !== 'Enter') { return; }
        if (count === 1) { openDetail(photo.id); } else { openGroup(group.photos); }
      });
      MapKit.drawCone(photoLayer, photo, 76);
      load(marker.getElement().querySelector('.pin'));
    });
  }

  function drawMe() {
    var live = state.live;
    if (!live) { return; }
    if (!meMarker) {
      meMarker = L.marker([live.lat, live.lng], {
        interactive: false, keyboard: false, zIndexOffset: 1000,
        icon: L.divIcon({className: 'marker me', iconSize: [0, 0], html: MapKit.cone(64, 0, 64, 0.9) + '<i></i>'})
      }).addTo(map);
    }
    meMarker.setLatLng([live.lat, live.lng]);
    turnMe();
  }

  function turnMe() {
    if (!meMarker || !state.live) { return; }
    var cone = meMarker.getElement().querySelector('.cone');
    cone.style.display = state.live.az === null ? 'none' : '';
    cone.style.transform = 'translate(-50%,-50%) rotate(' + state.live.az + 'deg)';
  }

  function padding() {
    var side = innerHeight < 480 ? 30 : 60;
    return {paddingTopLeft: [side, innerHeight < 480 ? 60 : 130],
      paddingBottomRight: [side, $('map-panel').offsetHeight + $('tabs').offsetHeight + 40]};
  }

  function fitDay() {
    if (state.tab !== 'map') { return; }
    if (state.day !== 'all' && state.days[state.day] && state.days[state.day].m && !moves[state.day]) { return; }
    var points = (moves[state.day] || []).filter(function (m) { return m[4] <= 100; })
      .map(function (m) { return [m[1], m[2]]; })
      .concat(photosOf(state.day).map(function (p) { return [p.lat, p.lng]; }));
    if (state.day === today() && state.live) { points.push([state.live.lat, state.live.lng]); }
    if (!points.length) { return; }
    needsFit = false;
    map.fitBounds(points, Object.assign({maxZoom: 17, animate: false}, padding()));
  }

  // 아래 창에 가리지 않는 가운데로 옮긴다
  function centerOn(lat, lng, zoom) {
    var pad = padding(), offset = (pad.paddingBottomRight[1] - pad.paddingTopLeft[1]) / 2;
    var point = map.project([lat, lng], zoom).add([0, offset]);
    map.setView(map.unproject(point, zoom), zoom);
  }

  function setDay(day) {
    state.day = day;
    followToday = day === today();
    highlighted = null;
    needsFit = true;
    needDay(day);
    render();
  }

  function needDay(day) {
    if (moves[day]) { return; }
    if (day !== 'all' && !(state.days[day] && state.days[day].m)) { moves[day] = []; return; }
    native('requestDay', day);
  }

  function openGroup(photos) {
    openModal(title('여기서 찍은 사진 ' + photos.length + '장') + '<div class="grid" style="margin-top:16px">' +
      photos.map(function (p) { return shot(p, false); }).join('') + '</div>');
  }

  function locationSheet() {
    var live = state.live;
    if (state.permission === 'denied') {
      return openModal(title('위치 권한이 꺼져 있어요', '이동 경로와 사진 위치를 기록하려면 휴대폰 설정에서 NOWHERE의 위치 사용을 허용해 주세요.') +
        '<div class="btns">' + button('close', '나중에', '', 'soft') + button('settings', '설정 열기') + '</div>');
    }
    if (!live) {
      return openModal(title('위치를 찾고 있어요', '실내나 지하에서는 오래 걸릴 수 있어요. 하늘이 보이는 곳에서는 더 빨리 잡혀요.') +
        '<div class="btns">' + button('close', '확인') + '</div>');
    }
    openModal(title('지금 있는 곳') + '<dl>' +
      row('좌표', Core.position(live.lat, live.lng)) +
      row('오차', '약 ' + Math.round(live.acc) + 'm') +
      row('고도', Math.round(live.alt) + 'm') +
      (live.az === null ? '' : row('방향', Core.directionName(live.az) + ', ' + Math.round(live.az) % 360 + '도')) +
      row('이동 상태', Core.modeNow(live.mode)) + '</dl><div class="btns">' +
      button('close', '닫기', '', 'soft') + button('copy', '좌표 복사') + '</div>');
  }

  function row(name, value) { return '<dt>' + name + '</dt><dd>' + esc(value) + '</dd>'; }

  // ---------- 날짜 고르기 ----------

  function openCalendar(month) {
    var now = new Date(), base = month || Core.parseDay(state.day === 'all' ? today() : state.day);
    var first = new Date(base.getFullYear(), base.getMonth(), 1), cells = '';
    var count = new Date(first.getFullYear(), first.getMonth() + 1, 0).getDate();
    for (var i = 0; i < (first.getDay() + 6) % 7; i++) { cells += '<i></i>'; }
    for (var d = 1; d <= count; d++) {
      cells += dayButton(Core.dayKey(new Date(first.getFullYear(), first.getMonth(), d)));
    }
    var earliest = Object.keys(state.days).sort()[0] || today();
    var older = Core.dayKey(first) > earliest;
    var newer = first.getFullYear() * 12 + first.getMonth() < now.getFullYear() * 12 + now.getMonth();
    function move(step, name, label, on) {
      return '<button data-act="month" data-v="' + Core.dayKey(new Date(first.getFullYear(), first.getMonth() + step, 1)) +
        '" aria-label="' + label + '"' + (on ? '' : ' disabled') + '>' + icon(name) + '</button>';
    }
    openModal('<div class="cal-head">' + move(-1, 'left', '이전 달', older) + '<h2 id="modal-title">' +
      first.getFullYear() + '년 ' + (first.getMonth() + 1) + '월</h2>' + move(1, 'right', '다음 달', newer) + '</div>' +
      '<div class="cal">' + '월화수목금토일'.split('').map(function (w) { return '<span>' + w + '</span>'; }).join('') +
      cells + '</div><div class="btns">' +
      (state.tab === 'map' ? button('day', '전체 기간', 'all', 'soft') : '') + button('day', '오늘', today()) + '</div>');
  }

  function dayButton(key, weekday) {
    var has = !!state.days[key], on = key === selectedDay();
    return '<button data-act="day" data-v="' + key + '" class="' + (on ? 'on ' : '') + (has ? 'has' : '') + '"' +
      (has || key === today() ? '' : ' disabled') + (on ? ' aria-current="date"' : '') +
      ' aria-label="' + Core.dayLabel(key, new Date(), true) + (has ? ', 기록 있음' : ', 기록 없음') + '">' +
      (weekday || '') + '<b>' + Number(key.slice(8)) + '</b><i class="dot"></i></button>';
  }

  // ---------- 사진 ----------

  function filtered() {
    return state.photos.filter(function (p) {
      return state.filter === null || (state.filter === UNASSIGNED ? !p.cat : p.cat === state.filter);
    });
  }

  function shot(photo, selecting) {
    var on = state.selected.has(photo.id);
    return '<button class="shot" data-act="' + (selecting ? 'pick' : 'open') + '" data-v="' + esc(photo.id) + '"' +
      (selecting ? ' aria-pressed="' + on + '"' : '') + ' aria-label="' + Core.clock(photo.time) + ', ' +
      Core.directionName(photo.az) + '을 보고 찍은 사진">' + img(photo, 360) + MapKit.dial(photo.az) +
      (selecting ? '<i class="tick">' + icon('check') + '</i>' : '') + '<span>' + Core.clock(photo.time) + '</span></button>';
  }

  function renderPhotos() {
    var view = $('view-photos');
    if (!state.photos.length) {
      view.innerHTML = '<div class="head"><h1>사진</h1></div><div class="empty"><h2>아직 찍은 사진이 없어요</h2>' +
        '<p>여기서 찍은 사진에는 찍은 곳, 시각, 바라본 방향이 함께 남아요.</p>' + button('capture', '첫 사진 찍기') + '</div>';
      return;
    }
    var counts = {}, none = 0;
    state.photos.forEach(function (p) { if (p.cat) { counts[p.cat] = (counts[p.cat] || 0) + 1; } else { none++; } });
    if (state.filter !== null && state.filter !== UNASSIGNED && state.categories.indexOf(state.filter) < 0) { state.filter = null; }
    if (state.filter === UNASSIGNED && !none) { state.filter = null; }
    var photos = filtered();
    function chip(name, label, count) {
      return '<button class="chip' + (state.filter === name ? ' on' : '') + '" aria-pressed="' + (state.filter === name) +
        '" data-act="filter"' + (name === null ? '' : ' data-v="' + esc(name) + '"') + '>' + esc(label) + ' ' + count + '</button>';
    }
    var days = [], byDay = {};
    photos.slice().reverse().forEach(function (p) {
      var key = photoDay(p);
      if (!byDay[key]) { byDay[key] = []; days.push(key); }
      byDay[key].push(p);
    });
    var all = photos.length && photos.every(function (p) { return state.selected.has(p.id); });
    var chipScroll = view.querySelector('.chips') ? view.querySelector('.chips').scrollLeft : 0;
    view.innerHTML = '<div class="head"><h1>' + (state.selecting ? state.selected.size + '장 고름' : '사진') + '</h1>' +
      (state.selecting ? '<button class="link" data-act="pick-all">' + (all ? '모두 풀기' : '모두 고르기') + '</button>'
        : '<button class="link" data-act="select">여러 장 고르기</button>') + '</div><div class="chips">' +
      chip(null, '전체', state.photos.length) +
      state.categories.map(function (c) { return chip(c, c, counts[c] || 0); }).join('') +
      (none ? chip(UNASSIGNED, UNASSIGNED, none) : '') + '</div>' +
      (days.length ? days.map(function (key) {
        return '<section class="group"><h2>' + Core.dayLabel(key, new Date(), true) + '</h2><div class="grid">' +
          byDay[key].map(function (p) { return shot(p, state.selecting); }).join('') + '</div></section>';
      }).join('') : '<div class="empty"><h2>이 분류에는 사진이 없어요</h2><p>사진을 열어 분류를 고르거나, 여러 장을 골라 한꺼번에 옮길 수 있어요.</p></div>');
    view.querySelector('.chips').scrollLeft = chipScroll;
    watchImages(view);
    renderSelectBar();
  }

  function renderSelectBar() {
    var bar = $('select-bar');
    bar.hidden = !(state.selecting && state.tab === 'photos');
    $('tabs').hidden = !bar.hidden;
    if (bar.hidden) { return; }
    var off = state.selected.size ? '' : ' disabled';
    bar.innerHTML = '<button class="btn soft" data-act="select-end">취소</button>' +
      '<button class="btn soft" data-act="move"' + off + '>분류 바꾸기</button>' +
      '<button class="btn" data-act="share-selected"' + off + '>보내기</button>';
  }

  function endSelect() { state.selecting = false; state.selected.clear(); renderPhotos(); }

  function openDetail(id) {
    closeModal();
    var photo = photoById(id);
    if (!photo) { return; }
    state.detail = id;
    renderDetail();
    $('detail').classList.remove('full');
    $('detail').hidden = false;
    $('app').inert = true;
    native('setStatusBar', 'light');
    $('detail').querySelector('.scroll').scrollTop = 0;
    $('detail').querySelector('[data-act=detail-close]').focus({preventScroll: true});
  }

  function categoryChips(photo, act) {
    return '<div class="chips wrap" role="group" aria-label="분류">' + state.categories.map(function (c) {
      var on = photo.cat === c;
      return '<button class="chip' + (on ? ' on' : '') + '" aria-pressed="' + on + '" data-act="' + act + '" data-id="' +
        esc(photo.id) + '" data-v="' + esc(c) + '">' + esc(c) + '</button>';
    }).join('') + '<button class="chip" data-act="new-category" data-id="' + esc(photo.id) + '">새 분류</button></div>';
  }

  function renderDetail() {
    var photo = photoById(state.detail);
    if (!photo) { closeDetail(); return; }
    var date = new Date(photo.time);
    var when = (date.getFullYear() === new Date().getFullYear() ? '' : date.getFullYear() + '년 ') +
      (date.getMonth() + 1) + '월 ' + date.getDate() + '일 ' + Core.clock(photo.time, true);
    var old = $('detail').querySelector('.scroll'), scroll = old ? old.scrollTop : 0;
    $('detail').innerHTML = '<div class="bar"><button class="round" data-act="detail-close" aria-label="닫기">' + icon('x') +
      '</button><button class="round" data-act="share" data-v="' + esc(photo.id) + '" aria-label="사진 보내기">' + icon('share') +
      '</button></div><div class="scroll"><button class="hero" data-act="zoom" aria-label="사진 크게 보기">' + img(photo, 1600) +
      '</button><div class="info"><div class="dir"><div><h2>' + Core.directionName(photo.az) + '을 보고<br>찍었어요</h2><p>방향 ' +
      Math.round(photo.az) % 360 + '도</p></div>' + MapKit.compass(photo.az) + '</div><dl>' + row('찍은 때', when) +
      row('위치', Core.position(photo.lat, photo.lng)) + row('오차', '약 ' + Math.round(photo.acc) + 'm, ' + Core.modeNow(photo.mode)) +
      row('고도', Math.round(photo.alt) + 'm') + '</dl>' +
      (photo.dacc < 2 ? '<p class="note">찍을 때 나침반이 불안정했어요. 방향이 실제와 다를 수 있어요.</p>' : '') +
      categoryChips(photo, 'categorize') + '</div></div><div class="actions">' +
      button('show-on-map', '지도에서 보기', photo.id, 'soft') + button('share', '사진 보내기', photo.id) + '</div>';
    $('detail').querySelector('.scroll').scrollTop = scroll;
    watchImages($('detail'));
  }

  function closeDetail() {
    if ($('detail').hidden) { return; }
    $('detail').hidden = true;
    $('detail').innerHTML = '';
    state.detail = null;
    $('app').inert = false;
    native('setStatusBar', 'dark');
  }

  function shareSheet(ids) {
    openModal(title(ids.length === 1 ? '사진 보내기' : '사진 ' + ids.length + '장 보내기',
      '찍은 때와 위치, 지도 링크를 글로 함께 보낼 수 있어요. 사진 파일에도 위치가 들어 있으니 받는 사람을 확인해 주세요.') +
      '<div class="btns stack">' + button('share-go', '찍은 정보도 함께 보내기', 'info') +
      button('share-go', '사진만 보내기', 'photo', 'soft') + '</div>');
    $('modal').dataset.ids = JSON.stringify(ids);
  }

  function moveSheet() {
    openModal(title('사진 ' + state.selected.size + '장을 어디로 옮길까요?') + '<div class="chips wrap">' +
      state.categories.concat(UNASSIGNED).map(function (c) {
        return '<button class="chip" data-act="move-to" data-v="' + esc(c) + '">' + esc(c) + '</button>';
      }).join('') + '<button class="chip" data-act="new-category">새 분류</button></div>');
  }

  function setCategory(ids, name) {
    ids.forEach(function (id) { var p = photoById(id); if (p) { p.cat = name || null; } });
    native('setCategory', JSON.stringify(ids), name || '');
  }

  // ids: 이름을 정한 뒤 이 분류로 옮길 사진들, oldName: 이름을 바꿀 분류
  function nameSheet(ids, oldName) {
    openModal(title(oldName ? '분류 이름 바꾸기' : '새 분류') +
      '<form id="name-form"><input id="name" maxlength="20" autocomplete="off" enterkeyhint="done" aria-labelledby="modal-title" aria-describedby="name-error" placeholder="예: 북한산, 1층 점검">' +
      '<div class="error" id="name-error" role="alert"></div><div class="btns" style="margin-top:6px">' +
      '<button type="button" class="btn soft" data-act="' + (oldName ? 'categories' : 'close') + '">취소</button>' +
      '<button class="btn">저장</button></div></form>');
    var input = $('name');
    input.value = oldName || '';
    input.focus();
    $('name-form').addEventListener('submit', function (event) {
      event.preventDefault();
      var name = input.value.trim();
      var error = !name ? '이름을 적어 주세요.' : name === UNASSIGNED ? '이 이름은 쓸 수 없어요.'
        : name !== oldName && state.categories.indexOf(name) >= 0 ? '이미 있는 분류예요.' : '';
      if (error) { $('name-error').textContent = error; input.focus(); return; }
      if (oldName) {
        if (name !== oldName) {
          state.categories = state.categories.map(function (c) { return c === oldName ? name : c; });
          state.photos.forEach(function (p) { if (p.cat === oldName) { p.cat = name; } });
          if (state.filter === oldName) { state.filter = name; }
          native('renameCategory', oldName, name);
        }
        categoriesSheet();
      } else {
        state.categories.push(name);
        native('addCategory', name);
        if (ids.length) { moveTo(ids, name); } else { categoriesSheet(); }
      }
      render();
    });
  }

  function moveTo(ids, name) {
    var many = state.selecting;
    setCategory(ids, name === UNASSIGNED ? null : name);
    closeModal();
    if (many) { endSelect(); }
    toast((many ? ids.length + '장을 ' : '') + "'" + name + "' 분류로 " + (many ? '옮겼어요' : '저장했어요'));
    render();
  }

  function categoriesSheet() {
    openModal(title('분류 관리') + '<ul class="list">' + state.categories.map(function (c) {
      var n = state.photos.filter(function (p) { return p.cat === c; }).length;
      return '<li><button class="row" data-act="category" data-v="' + esc(c) + '"><span>' + esc(c) + '<small>사진 ' + n +
        '장</small></span>' + icon('right') + '</button></li>';
    }).join('') + '</ul><div class="btns">' + button('close', '닫기', '', 'soft') + button('new-category', '새 분류') + '</div>');
  }

  // ---------- 기록 (Pro) ----------

  function selectedDay() { return state.day === 'all' ? today() : state.day; }

  function renderRecords() {
    var view = $('view-records');
    if (!state.pro) {
      view.innerHTML = '<div class="head"><h1>기록</h1></div><div class="empty"><h2>하루를 시간순으로 다시 보기</h2>' +
        '<p>언제 어디로 움직였고 어디서 사진을 찍었는지 한 줄로 이어 보여 드려요. PDF 보고서로도 만들 수 있어요.</p>' +
        '<p>지금까지 남긴 기록도 모두 볼 수 있어요.</p>' + button('paywall', 'NOWHERE Pro 알아보기') + '</div>';
      return;
    }
    var day = selectedDay();
    needDay(day);
    var events = Core.timeline(moves[day] || [], photosOf(day));
    var waiting = !moves[day];
    view.innerHTML = '<div class="head"><h1>' + Core.dayLabel(day, new Date()) + '</h1>' +
      '<button class="link" data-act="calendar">날짜 고르기</button></div><div class="week">' +
      Core.weekOf(day).map(function (key, i) { return dayButton(key, '월화수목금토일'[i]); }).join('') + '</div>' +
      (events.length ? '<div class="tl">' + events.map(function (e, i) { return eventHtml(e, events, i); }).join('') + '</div>' +
        '<div class="above-tabs">' + button('report', icon('doc') + '보고서 만들기') + '</div>'
        : waiting ? '' : '<div class="empty" style="padding-top:8vh"><h2>' + (day === today() ? '오늘은 아직 기록이 없어요' : '이날은 기록이 없어요') + '</h2><p>앱을 켜 두고 움직이거나 사진을 찍으면 여기에 시간순으로 쌓여요.</p></div>');
    watchImages(view);
  }

  function eventHtml(event, events, index) {
    // 다음 기록까지 어떤 이동이 이어졌는지에 따라 선 모양을 정한다
    var next = events[index + 1], style = 'gap';
    for (var i = index; i >= 0 && next; i--) {
      if (events[i].type === 'move') {
        var s = events[i].segment;
        if (next.time - s.end <= Core.GAP_MS) { style = s.mode === 'VEHICLE' ? 'vehicle' : ''; }
        break;
      }
    }
    var time = '<time>' + Core.clock(event.time) + '</time><i></i>';
    if (event.type === 'photo') {
      var one = event.photos.length === 1;
      return '<div class="ev pic ' + style + '">' + time + '<div><div class="strip">' + event.photos.map(function (p) {
        return '<button class="thumb" data-act="open" data-v="' + esc(p.id) + '" aria-label="' + Core.directionName(p.az) +
          '을 보고 찍은 사진">' + img(p, 360) + '</button>';
      }).join('') + '</div><p>' + (one ? Core.directionName(event.photos[0].az) + '을 보고 찍음' : '사진 ' + event.photos.length + '장') +
        '</p></div></div>';
    }
    var segment = event.segment, length = segment.end - segment.start;
    var detail = length < 1000 ? '위치 기록 ' + segment.points.length + '개'
      : (segment.mode === 'STATIONARY' || segment.distance < 1 ? '' : Core.distanceParts(segment.distance).join('') + ', ') + Core.durationText(length);
    return '<button class="ev ' + style + '" data-act="segment" data-v="' + segment.start + '">' + time + '<div><strong>' +
      Core.modeName(segment.mode) + '</strong><p>' + detail + '</p></div></button>';
  }

  function segmentSheet(start) {
    var event = Core.timeline(moves[selectedDay()] || [], []).find(function (e) { return e.segment.start === start; });
    // 사진이 섞이지 않은 목록에서 찾으므로 구간 시작 시각은 그대로다
    if (!event) { return; }
    var s = event.segment, points = s.points;
    openModal(title(Core.modeName(s.mode), Core.clock(s.start) + '부터 ' + Core.clock(s.end) + '까지, 위치 기록 ' + points.length + '개') +
      '<ol class="list points">' + points.slice(0, 500).map(function (p) {
        return '<li><span>' + Core.clock(p[0], true) + '</span><span>' + Core.position(p[1], p[2]) + '</span><span class="sub">' +
          Math.round(p[4]) + 'm</span></li>';
      }).join('') + '</ol>' + (points.length > 500 ? '<p>처음 500개만 보여요. 보고서에는 모두 들어가요.</p>' : '') +
      '<div class="btns">' + button('close', '닫기') + '</div>');
  }

  function deleteSheet() {
    var days = Object.keys(state.days).sort().reverse();
    openModal(title('기록 지우기', days.length ? '지울 날짜를 골라 주세요.' : '저장된 기록이 없어요.') + '<ul class="list">' +
      days.map(function (key) {
        return '<li><button class="row" data-act="delete-day" data-v="' + key + '"><span>' + Core.dayLabel(key, new Date(), true) +
          '<small>위치 ' + state.days[key].m.toLocaleString('ko-KR') + '개, 사진 ' + state.days[key].p + '장</small></span>' +
          icon('right') + '</button></li>';
      }).join('') + '</ul><div class="btns">' + button('close', '닫기', '', 'soft') + '</div>');
  }

  // ---------- 설정 ----------

  function renderSettings() {
    function item(act, name, note, value) {
      return '<li><button class="row" data-act="' + act + '"' + (value ? ' data-v="' + value + '"' : '') + '><span>' + name +
        (note ? '<small>' + note + '</small>' : '') + '</span>' + icon('right') + '</button></li>';
    }
    $('view-settings').innerHTML = '<div class="head"><h1>설정</h1></div>' +
      (state.pro ? '' : '<button class="pro" data-act="paywall"><strong>NOWHERE Pro</strong><span>시간순 기록과 PDF 보고서, 날짜별 기록 지우기를 쓸 수 있어요.</span></button>') +
      '<ul class="set">' +
      (state.pro ? item('subscription', '구독 관리', 'NOWHERE Pro를 쓰고 있어요') : item('restore', '구매 복원', '전에 구독했다면 다시 불러와요')) +
      '</ul><ul class="set">' +
      item('categories', '분류 관리', state.categories.length ? esc(state.categories.join(', ')) : '아직 만든 분류가 없어요') +
      item('delete', '기록 지우기', state.pro ? '날짜를 골라 위치와 사진을 지워요' : 'Pro에서 쓸 수 있어요') +
      item('settings', '권한 설정', state.permission === 'denied' ? '위치 권한이 꺼져 있어요' : '위치, 카메라, 동작 인식') +
      '</ul><ul class="set">' + item('link', '개인정보처리방침', '', 'privacy') +
      item('link', '문의하기', 'admin@aura-technologies.co.kr', 'contact') + '</ul>' +
      '<p class="ver">기록과 사진은 이 휴대폰 안에만 저장돼요. 버전 ' + esc(state.version) + '</p>';
  }

  // ---------- 화면 바꾸기 ----------

  function render() {
    if (!state.ready) { return; }
    if (state.tab === 'map') { renderMap(); }
    if (state.tab === 'photos') { renderPhotos(); } else { renderSelectBar(); }
    if (state.tab === 'records') { renderRecords(); }
    if (state.tab === 'settings') { renderSettings(); }
    if (state.detail) { renderDetail(); }
  }

  function showTab(tab) {
    state.tab = tab;
    if (tab !== 'photos') { state.selecting = false; state.selected.clear(); }
    TABS.forEach(function (name) { $('view-' + name).hidden = name !== tab; });
    document.body.classList.toggle('on-map', tab === 'map');
    document.querySelectorAll('[data-act=tab]').forEach(function (b) {
      if (b.dataset.v === tab) { b.setAttribute('aria-current', 'page'); } else { b.removeAttribute('aria-current'); }
    });
    if (tab === 'map') { map.invalidateSize(); } else { $('view-' + tab).scrollTop = 0; }
    render();
  }

  var ACT = {
    tab: function (v) { showTab(v); },
    capture: function () { native('capture'); },
    close: closeModal,
    calendar: function () { openCalendar(); },
    month: function (v) { openCalendar(Core.parseDay(v)); },
    day: function (v) { closeModal(); setDay(v); },
    location: locationSheet,
    locate: function () {
      if (!state.live) { locationSheet(); return; }
      centerOn(state.live.lat, state.live.lng, Math.max(map.getZoom(), 16));
    },
    copy: function () { native('copyText', Core.position(state.live.lat, state.live.lng)); closeModal(); toast('좌표를 복사했어요'); },
    settings: function () { closeModal(); native('openAppSettings'); },
    filter: function (v) { state.filter = v === undefined ? null : v; renderPhotos(); },
    select: function () { state.selecting = true; state.selected.clear(); renderPhotos(); },
    'select-end': endSelect,
    pick: function (v) {
      if (state.selected.has(v)) { state.selected.delete(v); } else { state.selected.add(v); }
      renderPhotos();
      var again = document.querySelector('#view-photos .shot[data-v="' + CSS.escape(v) + '"]');
      if (again) { again.focus({preventScroll: true}); }
    },
    'pick-all': function () {
      var photos = filtered(), all = photos.every(function (p) { return state.selected.has(p.id); });
      photos.forEach(function (p) { if (all) { state.selected.delete(p.id); } else { state.selected.add(p.id); } });
      renderPhotos();
    },
    move: moveSheet,
    'move-to': function (v) { moveTo(Array.from(state.selected), v); },
    'share-selected': function () { shareSheet(Array.from(state.selected)); },
    open: function (v) { openDetail(v); },
    'detail-close': function () {
      if ($('detail').classList.contains('full')) { $('detail').classList.remove('full'); } else { closeDetail(); }
    },
    zoom: function () { $('detail').classList.toggle('full'); },
    categorize: function (v, element) {
      var photo = photoById(element.dataset.id);
      setCategory([photo.id], photo.cat === v ? null : v);
      render();
    },
    'saved-category': function (v, element) { moveTo([element.dataset.id], v); },
    'new-category': function (v, element) {
      nameSheet(element.dataset.id ? [element.dataset.id] : state.selecting ? Array.from(state.selected) : []);
    },
    share: function (v) { shareSheet([v]); },
    'share-go': function (v) {
      var ids = $('modal').dataset.ids;
      closeModal();
      native('sharePhotos', ids, v);
    },
    'show-on-map': function (v) {
      var photo = photoById(v), day = photoDay(photo);
      closeDetail();
      state.day = day; followToday = day === today(); highlighted = v; needsFit = false;
      needDay(day);
      showTab('map');
      centerOn(photo.lat, photo.lng, 17);
    },
    paywall: function () { native('openPaywall'); },
    restore: function () { native('restorePurchase'); },
    subscription: function () { native('manageSubscription'); },
    segment: function (v) { segmentSheet(Number(v)); },
    report: function () {
      var day = selectedDay();
      openModal(title('보고서 만들기', '지도와 시간순 기록, 사진을 한 문서로 묶어요. PDF로 저장할 수 있어요.') + '<div class="btns stack">' +
        button('report-go', Core.dayLabel(day, new Date()) + ' 보고서', day) + button('report-go', '전체 기간 보고서', 'all', 'soft') + '</div>');
    },
    'report-go': function (v) { closeModal(); native('openReport', v); },
    categories: categoriesSheet,
    category: function (v) {
      openModal(title(v) + '<div class="btns stack">' + button('rename', '이름 바꾸기', v) +
        button('remove-ask', '분류 지우기', v, 'soft') + button('categories', '뒤로', '', 'soft') + '</div>');
    },
    rename: function (v) { nameSheet([], v); },
    'remove-ask': function (v) {
      openModal(title("'" + v + "' 분류를 지울까요?", "사진은 지워지지 않고 '" + UNASSIGNED + "'으로 옮겨져요.") + '<div class="btns">' +
        button('categories', '취소', '', 'soft') + button('remove', '분류 지우기', v, 'danger') + '</div>');
    },
    remove: function (v) {
      state.categories = state.categories.filter(function (c) { return c !== v; });
      state.photos.forEach(function (p) { if (p.cat === v) { p.cat = null; } });
      native('removeCategory', v);
      categoriesSheet();
      render();
    },
    'delete': function () { if (state.pro) { deleteSheet(); } else { native('openPaywall'); } },
    'delete-day': function (v) {
      openModal(title(Core.dayLabel(v, new Date()) + ' 기록을 지울까요?', '위치 ' + state.days[v].m.toLocaleString('ko-KR') +
        '개와 사진 ' + state.days[v].p + '장이 이 휴대폰에서 지워져요. 되돌릴 수 없어요.') + '<div class="btns">' +
        button('delete', '취소', '', 'soft') + button('delete-go', '지우기', v, 'danger') + '</div>');
    },
    'delete-go': function (v) { closeModal(); native('deleteDay', v); },
    link: function (v) { native('openLink', v); }
  };

  document.addEventListener('click', function (event) {
    var element = event.target.closest('[data-act]');
    if (!element || element.disabled || !state.ready) { return; }
    ACT[element.dataset.act](element.dataset.v, element);
  });
  document.addEventListener('keydown', function (event) { if (event.key === 'Escape') { NW.back(); } });

  // 아이폰은 자판이 화면 위에 겹쳐 뜬다. 아래 창을 자판 위로 올린다.
  if (window.visualViewport) {
    var lift = function () {
      var hidden = innerHeight - visualViewport.height - visualViewport.offsetTop;
      document.documentElement.style.setProperty('--kb', Math.max(0, Math.round(hidden)) + 'px');
    };
    visualViewport.addEventListener('resize', lift);
    visualViewport.addEventListener('scroll', lift);
  }

  function rollover() {
    if (followToday && state.day !== today()) { state.day = today(); needsFit = true; needDay(state.day); return true; }
    return false;
  }

  // ---------- 앱이 부르는 함수 ----------

  window.NW = {
    onState: function (next) {
      Object.assign(state, next);
      state.photos.sort(function (a, b) { return a.time - b.time; });
      state.ready = true;
      moves = {};
      rollover();
      needDay(state.day);
      if (state.tab === 'records') { needDay(selectedDay()); }
      render();
    },
    onDay: function (day, rows) {
      moves[day] = rows;
      if (day === state.day || day === selectedDay()) { render(); }
    },
    // row: 새로 저장된 위치 (없으면 null)
    onLive: function (live, row) {
      var first = !state.live;
      state.live = live;
      state.permission = 'granted';
      if (row) {
        var key = Core.dayKey(new Date(row[0]));
        state.days[key] = state.days[key] || {m: 0, p: 0};
        state.days[key].m++;
        if (moves[key]) { moves[key].push(row); }
        if (moves.all) { moves.all.push(row); }
      }
      var changed = rollover();
      if (!state.ready || state.tab !== 'map') { return; }
      if (first && state.day === today()) { needsFit = true; }
      renderGps();
      drawMe();
      if (changed || first || (row && (state.day === 'all' || state.day === today()))) { renderMap(); }
    },
    onHeading: function (degrees) {
      if (!state.live) { return; }
      state.live.az = degrees;
      if (state.tab === 'map') { turnMe(); }
    },
    onPermission: function (value) {
      state.permission = value;
      if (state.ready && state.tab === 'map') { renderGps(); }
      if (state.ready && state.tab === 'settings') { renderSettings(); }
    },
    onImage: function (id, size, url) {
      var key = id + '@' + size;
      asked.delete(key);
      thumbs.set(key, url || '');
      if (thumbs.size > THUMB_LIMIT) { thumbs.delete(thumbs.keys().next().value); }
      document.querySelectorAll('[data-img="' + CSS.escape(key) + '"]').forEach(function (e) { paint(e, url); });
    },
    onCaptured: function (photo) {
      state.photos.push(photo);
      var key = photoDay(photo);
      state.days[key] = state.days[key] || {m: 0, p: 0};
      state.days[key].p++;
      closeDetail();
      render();
      openModal('<div class="saved"><div class="thumb">' + img(photo, 360) + '</div><div>' +
        title('사진을 저장했어요', Core.directionName(photo.az) + '을 보고 찍음, 위치 오차 ' + Math.round(photo.acc) + 'm') +
        '</div></div>' + (photo.dacc < 2 ? '<p class="note">나침반이 불안정해요. 휴대폰을 8자로 몇 번 돌리면 방향이 정확해져요.</p>' : '') +
        '<p style="margin-top:18px">분류를 골라 두면 나중에 찾기 쉬워요.</p>' + categoryChips(photo, 'saved-category') +
        '<div class="btns">' + button('close', '나중에', '', 'soft') + '</div>');
    },
    onDeleted: function (day) { toast(dayText(day) + ' 기록을 지웠어요'); },
    needPermission: function (kind) {
      openModal(title(kind === 'camera' ? '카메라 권한이 꺼져 있어요' : '위치 권한이 꺼져 있어요',
        kind === 'camera' ? '사진을 찍으려면 휴대폰 설정에서 NOWHERE의 카메라 사용을 허용해 주세요.'
          : '사진에 찍은 곳을 남기려면 휴대폰 설정에서 NOWHERE의 위치 사용을 허용해 주세요.') +
        '<div class="btns">' + button('close', '나중에', '', 'soft') + button('settings', '설정 열기') + '</div>');
    },
    setInsets: function (top, right, bottom, left) {
      var style = document.documentElement.style;
      style.setProperty('--nt', top + 'px'); style.setProperty('--nr', right + 'px');
      style.setProperty('--nb', bottom + 'px'); style.setProperty('--nl', left + 'px');
      if (map) { map.invalidateSize(); measurePanel(); }
    },
    toast: toast,
    // 안드로이드 뒤로 가기. 화면 안에서 처리했으면 true
    back: function () {
      if (!$('modal').hidden) { closeModal(); return true; }
      if (!$('detail').hidden) { ACT['detail-close'](); return true; }
      if (state.selecting) { endSelect(); return true; }
      if (state.tab !== 'map') { showTab('map'); return true; }
      return false;
    }
  };

  setupMap();
  showTab('map');
  native('ready');
})();
