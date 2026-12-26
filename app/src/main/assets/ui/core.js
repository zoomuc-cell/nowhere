// 화면 없이 계산만 하는 함수들. 안드로이드·아이폰 앱이 함께 쓴다. (검사: node --test tests/ui)
(function (root) {
  'use strict';

  // 이보다 오래 기록이 끊기면(앱을 껐거나 멈춰 있었으면) 이어진 이동으로 보지 않는다
  var GAP_MS = 10 * 60 * 1000;
  // 위치 오차가 이보다 큰 점은 거리와 경로에서 뺀다
  var MAX_ACCURACY_M = 100;
  var MAX_SPEED_MPS = 90;

  var MODES = {
    STATIONARY: '머무름',
    WALKING: '걷기',
    VEHICLE: '차로 이동',
    ELEVATOR: '엘리베이터',
    FALLING: '낙하 감지'
  };
  // 사진을 찍은 순간이나 지금의 상태를 말할 때
  var MODES_NOW = {
    STATIONARY: '멈춰 있음',
    WALKING: '걷는 중',
    VEHICLE: '차로 이동 중',
    ELEVATOR: '엘리베이터 안',
    FALLING: '낙하 감지'
  };
  var DIRECTIONS = ['북', '북동', '동', '남동', '남', '남서', '서', '북서'];
  var WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'];

  function modeName(mode) { return MODES[mode] || '이동 상태 모름'; }

  function modeNow(mode) { return MODES_NOW[mode] || '이동 상태 모름'; }

  function normDeg(deg) { return ((deg % 360) + 360) % 360; }

  function directionName(deg) { return DIRECTIONS[Math.round(normDeg(deg) / 45) % 8] + '쪽'; }

  // move = [시각(ms), 위도, 경도, 이동 상태, 오차(m)]
  function distanceM(a, b) {
    var rad = Math.PI / 180;
    var dLat = (b[1] - a[1]) * rad, dLng = (b[2] - a[2]) * rad;
    var h = Math.pow(Math.sin(dLat / 2), 2) +
      Math.cos(a[1] * rad) * Math.cos(b[1] * rad) * Math.pow(Math.sin(dLng / 2), 2);
    return 2 * 6371000 * Math.asin(Math.min(1, Math.sqrt(h)));
  }

  function usable(moves) {
    return moves.filter(function (m) { return m[4] <= MAX_ACCURACY_M; });
  }

  // 같은 이동 상태가 이어지는 구간으로 나눈다
  function segments(moves) {
    var result = [], current = null, previous = null;
    usable(moves).forEach(function (move) {
      var gap = previous ? move[0] - previous[0] : Infinity;
      var far = previous ? distanceM(previous, move) : 0;
      var broken = gap > GAP_MS || (previous && far > MAX_SPEED_MPS * Math.max(1, gap / 1000));
      if (!current || broken || move[3] !== current.mode) {
        var joined = current && !broken;
        current = {mode: move[3], start: move[0], end: move[0], distance: 0, points: joined ? [previous] : []};
        if (joined) { current.start = previous[0]; }
        result.push(current);
      }
      if (current.points.length) {
        // 멈춰 있을 때 GPS가 흔들려 생긴 거리는 세지 않는다
        if (current.mode !== 'STATIONARY') { current.distance += far; }
      }
      current.points.push(move);
      current.end = move[0];
      previous = move;
    });
    return result;
  }

  // 신호 대기처럼 잠깐 바뀐 상태를 앞뒤 구간에 합쳐 시간순 목록이 잘게 쪼개지지 않게 한다.
  // 낙하와 엘리베이터는 짧아도 남긴다.
  function condense(list) {
    function brief(s) {
      var length = s.end - s.start;
      if (s.mode === 'STATIONARY') { return length < 3 * 60000; }
      return (s.mode === 'WALKING' || s.mode === 'VEHICLE') && length < 60000 && s.distance < 30;
    }
    return list.reduce(function (out, segment) {
      var last = out[out.length - 1];
      var near = last && segment.start - last.end <= GAP_MS;
      if (near && (segment.mode === last.mode || brief(segment) || brief(last))) {
        if (segment.mode !== last.mode && brief(last) && !brief(segment)) { last.mode = segment.mode; }
        last.points = last.points.concat(segment.points.filter(function (p) { return p[0] > last.end; }));
        last.distance += segment.distance;
        last.end = segment.end;
      } else {
        out.push({mode: segment.mode, start: segment.start, end: segment.end,
          distance: segment.distance, points: segment.points.slice()});
      }
      return out;
    }, []);
  }

  function summary(moves) {
    return segments(moves).reduce(function (sum, segment) {
      if (segment.mode !== 'STATIONARY') {
        sum.distance += segment.distance;
        sum.duration += segment.end - segment.start;
      }
      return sum;
    }, {distance: 0, duration: 0});
  }

  // 이동 구간과 사진을 시간순으로 합친다. 5분 안에 이어 찍은 사진은 한 묶음으로 보여 준다.
  function timeline(moves, photos) {
    var events = condense(segments(moves)).map(function (segment) {
      return {type: 'move', time: segment.start, segment: segment};
    }).concat(photos.map(function (photo) {
      return {type: 'photo', time: photo.time, photos: [photo]};
    }));
    events.sort(function (a, b) { return a.time - b.time; });
    return events.reduce(function (list, event) {
      var last = list[list.length - 1];
      if (event.type === 'photo' && last && last.type === 'photo' &&
          event.time - last.photos[last.photos.length - 1].time <= 5 * 60 * 1000) {
        last.photos.push(event.photos[0]);
      } else {
        list.push(event);
      }
      return list;
    }, []);
  }

  function pad(n) { return (n < 10 ? '0' : '') + n; }

  function dayKey(date) {
    return date.getFullYear() + '-' + pad(date.getMonth() + 1) + '-' + pad(date.getDate());
  }

  function parseDay(key) {
    var parts = key.split('-').map(Number);
    return new Date(parts[0], parts[1] - 1, parts[2]);
  }

  function dayLabel(key, now, withWeekday) {
    var date = parseDay(key);
    if (key === dayKey(now)) { return '오늘'; }
    var year = date.getFullYear() === now.getFullYear() ? '' : date.getFullYear() + '년 ';
    return year + (date.getMonth() + 1) + '월 ' + date.getDate() + '일' +
      (withWeekday ? ' ' + WEEKDAYS[date.getDay()] + '요일' : '');
  }

  // 월요일부터 일요일까지
  function weekOf(key) {
    var date = parseDay(key);
    var offset = (date.getDay() + 6) % 7;
    return [0, 1, 2, 3, 4, 5, 6].map(function (i) {
      return dayKey(new Date(date.getFullYear(), date.getMonth(), date.getDate() - offset + i));
    });
  }

  function clock(ms, withSeconds) {
    var date = new Date(ms), hour = date.getHours();
    var text = (hour < 12 ? '오전 ' : '오후 ') + (hour % 12 || 12) + ':' + pad(date.getMinutes());
    return withSeconds ? text + ':' + pad(date.getSeconds()) : text;
  }

  function distanceParts(meters) {
    if (meters < 1000) { return [String(Math.round(meters)), 'm']; }
    return [(meters / 1000).toFixed(meters < 100000 ? 1 : 0), 'km'];
  }

  function durationText(ms) {
    var minutes = Math.round(ms / 60000);
    if (minutes < 1) { return '1분 미만'; }
    if (minutes < 60) { return minutes + '분'; }
    return Math.floor(minutes / 60) + '시간' + (minutes % 60 ? ' ' + (minutes % 60) + '분' : '');
  }

  // 한 시간이 넘으면 1:48, 아니면 48분
  function durationParts(ms) {
    var minutes = Math.round(ms / 60000);
    if (minutes < 60) { return [String(minutes), '분']; }
    return [Math.floor(minutes / 60) + ':' + pad(minutes % 60), ''];
  }

  function position(lat, lng) { return lat.toFixed(6) + ', ' + lng.toFixed(6); }

  function escapeHtml(text) {
    return String(text).replace(/[&<>"']/g, function (c) {
      return {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c];
    });
  }

  // 바라본 방향을 나타내는 부채꼴 SVG 경로 (중심 0,0, 위쪽이 북)
  function conePath(radius, deg, width) {
    function point(angle) {
      var rad = angle * Math.PI / 180;
      return (radius * Math.sin(rad)).toFixed(2) + ' ' + (-radius * Math.cos(rad)).toFixed(2);
    }
    return 'M0 0L' + point(deg - width / 2) + 'A' + radius + ' ' + radius + ' 0 0 1 ' + point(deg + width / 2) + 'Z';
  }

  var api = {
    GAP_MS: GAP_MS, modeName: modeName, modeNow: modeNow, condense: condense, directionName: directionName, normDeg: normDeg, distanceM: distanceM,
    segments: segments, summary: summary, timeline: timeline, dayKey: dayKey, dayLabel: dayLabel,
    weekOf: weekOf, clock: clock, distanceParts: distanceParts, durationText: durationText,
    escapeHtml: escapeHtml, durationParts: durationParts, position: position, conePath: conePath, parseDay: parseDay
  };
  if (typeof module !== 'undefined') { module.exports = api; } else { root.Core = api; }
})(this);
