const test = require('node:test');
const assert = require('node:assert/strict');
const s = require('../../main/resources/frontend/stats.js');

test('filter values', () => {
    assert.equal(s.value([3, 1, 2], 'all'), 6);
    assert.equal(s.value([3, 1, 2], 'pr'), 1);
    assert.equal(s.value(undefined, 'all'), 0);
});

test('thresholds come only from quantiles of non-zero days', () => {
    assert.deepEqual(s.thresholds([0, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10]), [3, 5, 8]);
    assert.deepEqual(s.thresholds([0, 0]), [0, 0, 0]);
});

test('five levels', () => {
    const limits = [3, 5, 8];
    assert.deepEqual([0, 1, 3, 4, 5, 6, 8, 9].map(v => s.level(v, limits)), [0, 1, 1, 2, 2, 3, 3, 4]);
    assert.equal(s.level(1, s.thresholds([1, 1, 1])), 1);
});

test('streaks count from yesterday if today is empty', () => {
    const days = {'2026-01-01': [1, 0, 0], '2026-01-02': [1, 0, 0], '2026-01-03': [0, 1, 0],
        '2026-01-05': [0, 0, 1], '2026-01-06': [5, 0, 0]};
    const r = s.summary(days, '2026-01-01', '2026-01-07', 'all');
    assert.equal(r.longest, 3);
    assert.equal(r.current, 2);
    assert.equal(r.active, 5);
    assert.equal(r.total, 9);
    assert.equal(r.busiest, '2026-01-06');
    assert.equal(s.summary(days, '2026-01-01', '2026-01-08', 'all').current, 0);
    assert.equal(s.summary(days, '2026-01-01', '2026-01-07', 'commit').longest, 2);
});

test('type counts in the summary do not depend on the filter', () => {
    const r = s.summary({'2026-01-01': [4, 2, 1]}, '2026-01-01', '2026-01-01', 'pr');
    assert.deepEqual([r.total, r.commit, r.pr, r.review], [2, 4, 2, 1]);
});

test('a 53-week range has at most 13 months and daylight saving skips no day', () => {
    const months = s.months({'2026-12-25': [1, 0, 0]}, '2025-12-22', '2026-12-25', 'all');
    assert.equal(months.length, 13);
    assert.deepEqual(months.at(-1), {month: '2026-12', value: 1});
    assert.equal(s.eachDay('2025-12-22', '2026-12-25').length, 369);
    assert.equal(s.addDays('2026-03-28', 2), '2026-03-30');
});
