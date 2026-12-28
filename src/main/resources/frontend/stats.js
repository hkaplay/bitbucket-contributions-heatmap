/* Pure calculations for the heatmap. Does not touch the DOM; tested with Node (src/test/js). */
(function (factory) {
    if (typeof module === 'object' && module.exports) {
        module.exports = factory();
    } else {
        window.ContributionsHeatmap = {stats: factory()};
    }
})(function () {
    'use strict';
    var DAY_MS = 86400000;
    var TYPES = ['commit', 'pr', 'review'];

    // Days are handled as UTC midnights so that daylight saving time does not affect them.
    function addDays(day, count) {
        return new Date(Date.parse(day) + count * DAY_MS).toISOString().slice(0, 10);
    }

    function eachDay(from, to) {
        var days = [];
        for (var day = from; day <= to; day = addDays(day, 1)) {
            days.push(day);
        }
        return days;
    }

    /** @param counts [commit, pr, review]; @param filter 'all' or one of TYPES */
    function value(counts, filter) {
        if (!counts) {
            return 0;
        }
        return filter === 'all' ? counts[0] + counts[1] + counts[2] : counts[TYPES.indexOf(filter)];
    }

    /** 25% / 50% / 80% quantiles of the non-zero days. */
    function thresholds(values) {
        var sorted = values.filter(function (v) { return v > 0; }).sort(function (a, b) { return a - b; });
        return [0.25, 0.5, 0.8].map(function (p) {
            return sorted.length ? sorted[Math.ceil(p * sorted.length) - 1] : 0;
        });
    }

    /** 0 = no contributions, 1-4 = increasing intensity. */
    function level(v, limits) {
        if (v <= 0) {
            return 0;
        }
        return 1 + limits.filter(function (limit) { return v > limit; }).length;
    }

    function summary(days, from, to, filter) {
        var result = {total: 0, commit: 0, pr: 0, review: 0, active: 0, longest: 0, current: 0, busiest: null, busiestValue: 0};
        var run = 0;
        eachDay(from, to).forEach(function (day) {
            var counts = days[day];
            var v = value(counts, filter);
            TYPES.forEach(function (type) { result[type] += value(counts, type); });
            result.total += v;
            if (v > 0) {
                result.active++;
                run++;
                result.longest = Math.max(result.longest, run);
            } else if (day !== to) { // today is not over yet; an empty today does not break the streak
                run = 0;
            }
            if (v > result.busiestValue) {
                result.busiest = day;
                result.busiestValue = v;
            }
        });
        result.current = run;
        return result;
    }

    /** The last 13 months, oldest first: [{month: '2026-12', value: n}]. */
    function months(days, from, to, filter) {
        var totals = {};
        eachDay(from, to).forEach(function (day) {
            var month = day.slice(0, 7);
            totals[month] = (totals[month] || 0) + value(days[day], filter);
        });
        return Object.keys(totals).sort().slice(-13).map(function (month) {
            return {month: month, value: totals[month]};
        });
    }

    return {TYPES: TYPES, addDays: addDays, eachDay: eachDay, value: value, thresholds: thresholds, level: level,
        summary: summary, months: months};
});
