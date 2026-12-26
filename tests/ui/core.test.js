const test = require('node:test');
const assert = require('node:assert/strict');
const Core = require('../../app/src/main/assets/ui/core.js');

const T0 = new Date(2026, 11, 24, 11, 0).getTime();
const MIN = 60000;
// 위도 0.001도는 약 111m
const move = (min, step, mode = 'WALKING', accuracy = 8) => [T0 + min * MIN, 37.5 + step * 0.001, 127, mode, accuracy];

test('방향 이름은 8방위이고 360도를 넘어도 맞는다', () => {
  assert.equal(Core.directionName(0), '북쪽');
  assert.equal(Core.directionName(350), '북쪽');
  assert.equal(Core.directionName(264), '서쪽');
  assert.equal(Core.directionName(-90), '서쪽');
  assert.equal(Core.directionName(405), '북동쪽');
});

test('이동 상태가 바뀌면 구간을 나누고 거리를 이어서 센다', () => {
  const list = Core.segments([move(0, 0), move(2, 1), move(4, 3, 'VEHICLE'), move(6, 6, 'VEHICLE')]);
  assert.deepEqual(list.map(s => s.mode), ['WALKING', 'VEHICLE']);
  assert.ok(Math.abs(list[0].distance - 111) < 1);
  assert.ok(Math.abs(list[1].distance - 556) < 2);
});

test('기록이 오래 끊긴 사이와 순간 이동은 거리로 세지 않는다', () => {
  assert.equal(Core.segments([move(0, 0), move(30, 5)]).length, 2);
  assert.equal(Core.summary([move(0, 0), move(30, 5)]).distance, 0);
  assert.equal(Core.summary([move(0, 0), move(0.1, 500)]).distance, 0);
});

test('머무는 동안의 흔들림과 오차가 큰 위치는 빼고 센다', () => {
  assert.equal(Core.summary([move(0, 0, 'STATIONARY'), move(1, 0.2, 'STATIONARY')]).distance, 0);
  assert.equal(Core.segments([move(0, 0), move(1, 50, 'WALKING', 900)])[0].points.length, 1);
});

test('이어 찍은 사진은 한 묶음이고 이동 기록과 시간순으로 섞인다', () => {
  const photo = min => ({id: 'p' + min, time: T0 + min * MIN});
  const events = Core.timeline([move(0, 0), move(5, 1), move(40, 2)], [photo(41), photo(6), photo(8)]);
  assert.deepEqual(events.map(e => e.type), ['move', 'photo', 'move', 'photo']);
  assert.equal(events[1].photos.length, 2);
});

test('기록이 없어도 오류 없이 빈 값이 나온다', () => {
  assert.deepEqual(Core.timeline([], []), []);
  assert.deepEqual(Core.summary([]), {distance: 0, duration: 0});
});

test('날짜, 시각, 거리 표시', () => {
  const now = new Date(2026, 11, 26, 9);
  assert.equal(Core.dayLabel('2026-12-26', now), '오늘');
  assert.equal(Core.dayLabel('2026-12-24', now, true), '12월 24일 목요일');
  assert.equal(Core.dayLabel('2025-01-02', now), '2025년 1월 2일');
  assert.deepEqual(Core.weekOf('2026-12-27').slice(0, 1).concat(Core.weekOf('2026-12-27').slice(-1)), ['2026-12-21', '2026-12-27']);
  assert.equal(Core.clock(new Date(2026, 0, 1, 0, 5).getTime()), '오전 12:05');
  assert.equal(Core.clock(new Date(2026, 0, 1, 12, 5, 9).getTime(), true), '오후 12:05:09');
  assert.deepEqual(Core.distanceParts(640), ['640', 'm']);
  assert.deepEqual(Core.distanceParts(6240), ['6.2', 'km']);
  assert.equal(Core.durationText(108 * MIN), '1시간 48분');
});

test('분류 이름에 든 기호는 화면 코드로 해석되지 않는다', () => {
  assert.equal(Core.escapeHtml('<img onerror="x">'), '&lt;img onerror=&quot;x&quot;&gt;');
});

test('신호 대기처럼 잠깐 멈춘 것은 이어진 이동으로 묶고 낙하는 짧아도 남긴다', () => {
  const events = Core.timeline([
    move(0, 0, 'VEHICLE'), move(3, 10, 'VEHICLE'), move(4, 10, 'STATIONARY'), move(5, 10.1, 'STATIONARY'),
    move(6, 14, 'VEHICLE'), move(9, 20, 'VEHICLE')
  ], []);
  assert.deepEqual(events.map(e => e.segment.mode), ['VEHICLE']);
  assert.equal(events[0].segment.points.length, 6);
  const fall = Core.timeline([move(0, 0), move(2, 1), move(2.1, 1, 'FALLING'), move(3, 2)], []);
  assert.ok(fall.some(e => e.segment.mode === 'FALLING'));
});

test('이동 시간 표시', () => {
  assert.deepEqual(Core.durationParts(48 * MIN), ['48', '분']);
  assert.deepEqual(Core.durationParts(108 * MIN), ['1:48', '']);
});
