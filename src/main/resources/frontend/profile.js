// Texts are read from the page, so everything is set up once the DOM is ready.
document.addEventListener('DOMContentLoaded', function () {
    'use strict';
    var ns = window.ContributionsHeatmap;
    var stats = ns.stats;
    var el = ns.el;
    var REPO_LIMIT = 10;
    var LABELS = {
        all: ns.text('contributions.filter.all'),
        commit: ns.text('contributions.commit'),
        pr: ns.text('contributions.pr'),
        review: ns.text('contributions.review')
    };
    var UNITS = {
        commit: ns.text('contributions.unit.commit'),
        pr: ns.text('contributions.unit.pr'),
        review: ns.text('contributions.unit.review')
    };
    var NONE = ns.text('contributions.none');
    var locale = ns.text('contributions.locale');
    var number = new Intl.NumberFormat(locale);

    function format(day, options) {
        return new Intl.DateTimeFormat(locale, Object.assign({timeZone: 'UTC'}, options)).format(new Date(day));
    }

    /** "23 Dec 2026 Wed" */
    function dayText(day) {
        return format(day, {day: 'numeric'}) + ' ' + format(day, {month: 'short'}) + ' ' + day.slice(0, 4) + ' ' +
            format(day, {weekday: 'short'});
    }

    function countsText(counts, filter) {
        var parts = stats.TYPES.filter(function (type) {
            return (filter === 'all' || filter === type) && stats.value(counts, type) > 0;
        }).map(function (type) {
            return number.format(stats.value(counts, type)) + ' ' + UNITS[type];
        });
        return parts.length ? parts.join(', ') : NONE;
    }

    function start(root) {
        var userPath = '/users/' + encodeURIComponent(root.getAttribute('data-user-slug'));
        var state = {filter: 'all', selected: null, allRepos: false};
        var data;
        var focusedDay;
        var dayRequest = 0;
        var tooltip = el('div', {'class': 'gc-tooltip', 'aria-hidden': 'true', hidden: true});
        var sections = {
            tiles: el('dl', {'class': 'gc-tiles'}),
            filter: el('div', {'class': 'gc-filter', role: 'group', 'aria-label': ns.text('contributions.filter')}),
            heatmap: el('div', {'class': 'gc-card'}),
            day: el('section', {'class': 'gc-card', hidden: true, tabindex: '-1', 'aria-live': 'polite'}),
            months: el('div', {'class': 'gc-card'}),
            repos: el('div', {'class': 'gc-card'})
        };

        window.addEventListener('scroll', hideTooltip, {passive: true, capture: true});

        Promise.all([ns.rest('GET', userPath + '/calendar'), ns.rest('GET', userPath + '/repos')]).then(function (loaded) {
            data = {calendar: loaded[0], repos: loaded[1]};
            focusedDay = data.calendar.to;
            ns.replace(root, [
                sections.filter, sections.tiles, sections.heatmap, sections.day, sections.months, sections.repos,
                el('p', {'class': 'gc-muted'}, ns.text('contributions.timezone', data.calendar.timezone)),
                tooltip
            ]);
            render();
            var scroller = sections.heatmap.querySelector('.gc-scroll');
            scroller.scrollLeft = scroller.scrollWidth; // show the most recent weeks on narrow screens
        }).catch(function () {
            ns.replace(root, ns.message('error', ns.text('contributions.error')));
        });

        function render() {
            renderFilter();
            renderTiles();
            renderHeatmap();
            renderMonths();
            renderRepos();
        }

        function renderFilter() {
            var hadFocus = sections.filter.contains(document.activeElement);
            ns.replace(sections.filter, ['all'].concat(stats.TYPES).map(function (filter) {
                return el('button', {
                    type: 'button', 'class': 'aui-button', 'aria-pressed': String(state.filter === filter),
                    onclick: function () {
                        state.filter = filter;
                        render();
                    }
                }, LABELS[filter]);
            }));
            if (hadFocus) {
                sections.filter.querySelector('[aria-pressed="true"]').focus();
            }
        }

        function renderTiles() {
            var s = stats.summary(data.calendar.days, data.calendar.from, data.calendar.to, state.filter);
            ns.replace(sections.tiles, [
                [ns.text('contributions.stat.total'), s.total],
                [ns.text('contributions.stat.commit'), s.commit],
                [ns.text('contributions.stat.pr'), s.pr],
                [ns.text('contributions.stat.review'), s.review],
                [ns.text('contributions.stat.active'), s.active],
                [ns.text('contributions.stat.longest'), s.longest],
                [ns.text('contributions.stat.current'), s.current],
                [ns.text('contributions.stat.busiest'), s.busiest ? dayText(s.busiest) : '–',
                    s.busiest ? countsText(data.calendar.days[s.busiest], state.filter) : null]
            ].map(function (tile) {
                var text = typeof tile[1] === 'number' ? number.format(tile[1]) : tile[1];
                return el('div', {'class': 'gc-tile'}, [
                    el('dt', {}, tile[0]),
                    el('dd', {'class': typeof tile[1] === 'number' ? 'gc-figure' : 'gc-figure gc-figure-text'}, text)
                ].concat(tile[2] ? el('dd', {'class': 'gc-muted'}, tile[2]) : []));
            }));
        }

        function renderHeatmap() {
            var calendar = data.calendar;
            var days = stats.eachDay(calendar.from, calendar.to);
            var limits = stats.thresholds(days.map(function (day) { return stats.value(calendar.days[day], state.filter); }));
            var grid = el('div', {
                'class': 'gc-grid', role: 'group', 'aria-label': ns.text('contributions.heatmap'),
                'aria-describedby': 'gc-hint', onkeydown: moveFocus
            });
            days.forEach(function (day) {
                var counts = calendar.days[day];
                var text = countsText(counts, state.filter) + ' · ' + dayText(day);
                grid.appendChild(el('button', {
                    type: 'button', 'class': 'gc-cell gc-level-' + stats.level(stats.value(counts, state.filter), limits),
                    'data-day': day, 'aria-label': text, 'aria-pressed': String(state.selected === day),
                    tabindex: day === focusedDay ? '0' : '-1',
                    onclick: function () { selectDay(day); },
                    onmouseenter: function (event) { showTooltip(event.currentTarget, text); },
                    onfocus: function (event) { showTooltip(event.currentTarget, text); },
                    onmouseleave: hideTooltip, onblur: hideTooltip
                }));
            });

            var monthLabels = el('div', {'class': 'gc-months', 'aria-hidden': 'true'});
            var firstOfMonth = days.findIndex(function (day) { return day.slice(8) === '01'; });
            days.forEach(function (day, index) {
                // The partial month at the start is not labeled if it would collide with the next month's label.
                if (day.slice(8) === '01' || (index === 0 && firstOfMonth >= 21)) {
                    monthLabels.appendChild(el('span', {style: 'grid-column:' + (Math.floor(index / 7) + 1)}, format(day, {month: 'short'})));
                }
            });
            var weekdays = el('div', {'class': 'gc-weekdays', 'aria-hidden': 'true'}, days.slice(0, 7).map(function (day, row) {
                return el('span', {}, row % 2 === 0 ? format(day, {weekday: 'short'}) : '');
            }));
            var legend = el('div', {'class': 'gc-legend', 'aria-hidden': 'true'},
                [ns.text('contributions.less')].concat([0, 1, 2, 3, 4].map(function (level) {
                    return el('span', {'class': 'gc-cell gc-level-' + level});
                }), ns.text('contributions.more')));

            var old = sections.heatmap.querySelector('.gc-scroll');
            var scrollLeft = old ? old.scrollLeft : 0;
            var scroller = el('div', {'class': 'gc-scroll'},
                el('div', {'class': 'gc-calendar'}, [monthLabels, weekdays, grid]));
            ns.replace(sections.heatmap, [
                el('h3', {}, ns.text('contributions.heatmap')), scroller,
                el('div', {'class': 'gc-foot'}, [
                    el('span', {'class': 'gc-muted', id: 'gc-hint'}, Object.keys(calendar.days).length
                        ? ns.text('contributions.heatmap.hint') : ns.text('contributions.empty')),
                    legend
                ])
            ]);
            scroller.scrollLeft = scrollLeft;
        }

        function moveFocus(event) {
            var step = {ArrowUp: -1, ArrowDown: 1, ArrowLeft: -7, ArrowRight: 7}[event.key];
            var day = event.target.getAttribute('data-day');
            var target = step && day ? stats.addDays(day, step)
                : event.key === 'Home' ? data.calendar.from : event.key === 'End' ? data.calendar.to : null;
            if (!target) {
                return;
            }
            event.preventDefault();
            var next = sections.heatmap.querySelector('[data-day="' + target + '"]');
            if (next) {
                event.target.setAttribute('tabindex', '-1');
                next.setAttribute('tabindex', '0');
                focusedDay = target;
                next.focus();
            }
        }

        function showTooltip(target, text) {
            tooltip.textContent = text;
            tooltip.hidden = false;
            var cell = target.getBoundingClientRect();
            var box = tooltip.getBoundingClientRect();
            var left = Math.min(Math.max(8, cell.left + cell.width / 2 - box.width / 2), document.documentElement.clientWidth - box.width - 8);
            var top = cell.top - box.height - 6;
            tooltip.style.left = left + 'px';
            tooltip.style.top = (top < 8 ? cell.bottom + 6 : top) + 'px';
        }

        function hideTooltip() {
            tooltip.hidden = true;
        }

        function selectDay(day) {
            var previous = sections.heatmap.querySelector('[aria-pressed="true"]');
            if (previous) {
                previous.setAttribute('aria-pressed', 'false');
            }
            state.selected = day;
            var request = ++dayRequest;
            sections.heatmap.querySelector('[data-day="' + day + '"]').setAttribute('aria-pressed', 'true');
            sections.day.hidden = false;
            ns.replace(sections.day, el('p', {'class': 'gc-muted'}, ns.text('contributions.loading')));
            ns.rest('GET', userPath + '/day/' + day).then(function (detail) {
                if (request === dayRequest) {
                    renderDay(day, detail);
                }
            }).catch(function () {
                if (request === dayRequest) {
                    ns.replace(sections.day, ns.message('error', ns.text('contributions.error')));
                }
            });
        }

        function closeDay() {
            var cell = sections.heatmap.querySelector('[data-day="' + state.selected + '"]');
            dayRequest++;
            state.selected = null;
            sections.day.hidden = true;
            cell.setAttribute('aria-pressed', 'false');
            cell.focus();
        }

        function renderDay(day, detail) {
            function list(title, items, label) {
                return items.length ? [el('h4', {}, title + ' (' + items.length + ')'), el('ul', {'class': 'gc-list'}, items.map(function (item) {
                    return el('li', {}, [
                        el('a', {href: item.url}, label(item)), ' ',
                        el('span', {'class': 'gc-muted'}, item.project + '/' + item.repo)
                    ]);
                }))] : [];
            }
            var pullRequest = function (pr) { return '#' + pr.id + ' ' + pr.title; };
            var lists = [].concat(
                list(LABELS.commit, detail.commits, function (c) { return c.id.slice(0, 11) + ' ' + (c.message || ''); }),
                list(LABELS.pr, detail.prs, pullRequest),
                list(LABELS.review, detail.reviews, pullRequest));
            ns.replace(sections.day, [
                el('div', {'class': 'gc-foot'}, [
                    el('h3', {}, dayText(day)),
                    el('button', {type: 'button', 'class': 'aui-button aui-button-subtle', onclick: closeDay},
                        ns.text('contributions.day.close'))
                ])
            ].concat(detail.truncated ? el('p', {'class': 'gc-muted'}, ns.text('contributions.day.truncated')) : [],
                lists.length ? el('div', {'class': 'gc-day-lists', tabindex: '0', role: 'group', 'aria-label': dayText(day)}, lists) : el('p', {}, NONE)));
        }

        function renderMonths() {
            var months = stats.months(data.calendar.days, data.calendar.from, data.calendar.to, state.filter);
            var max = Math.max.apply(null, months.map(function (m) { return m.value; }).concat(1));
            ns.replace(sections.months, [
                el('h3', {}, ns.text('contributions.months')),
                el('div', {'class': 'gc-scroll'}, el('ol', {'class': 'gc-columns'}, months.map(function (m) {
                    var day = m.month + '-01';
                    return el('li', {title: format(day, {month: 'long', year: 'numeric'}) + ': ' + number.format(m.value)}, [
                        el('span', {'class': 'gc-column-value'}, number.format(m.value)),
                        el('span', {'class': 'gc-column-track', 'aria-hidden': 'true'},
                            el('span', {'class': 'gc-column gc-series-' + state.filter, style: 'height:' + (100 * m.value / max) + '%'})),
                        el('span', {'class': 'gc-muted'}, format(day, {month: 'short'}) +
                            (m.month.slice(5) === '01' || m === months[0] ? ' ' + m.month.slice(2, 4) : ''))
                    ]);
                })))
            ]);
        }

        function renderRepos() {
            var types = state.filter === 'all' ? stats.TYPES : [state.filter];
            var rows = data.repos.map(function (repo) {
                var counts = [repo.commits, repo.prs, repo.reviews];
                return {repo: repo, counts: counts, value: stats.value(counts, state.filter)};
            }).filter(function (row) { return row.value > 0; }).sort(function (a, b) { return b.value - a.value; });
            var max = rows.length ? rows[0].value : 1;
            var shown = state.allRepos ? rows : rows.slice(0, REPO_LIMIT);
            var children = [el('h3', {}, ns.text('contributions.repos'))];
            if (state.filter === 'all' && rows.length) {
                children.push(el('div', {'class': 'gc-legend'}, types.map(function (type) {
                    return el('span', {}, [el('i', {'class': 'gc-swatch gc-series-' + type, 'aria-hidden': 'true'}), LABELS[type]]);
                })));
            }
            children.push(rows.length ? el('ul', {'class': 'gc-bars'}, shown.map(function (row) {
                var text = countsText(row.counts, state.filter);
                return el('li', {title: text}, [
                    el('a', {href: row.repo.url}, row.repo.project + '/' + row.repo.repo),
                    el('span', {'class': 'gc-bar', 'aria-hidden': 'true'}, types.filter(function (type) {
                        return stats.value(row.counts, type) > 0;
                    }).map(function (type) {
                        return el('span', {'class': 'gc-series-' + type, style: 'width:' + (100 * stats.value(row.counts, type) / max) + '%'});
                    })),
                    el('span', {'class': 'gc-bar-value'}, text)
                ]);
            })) : el('p', {'class': 'gc-muted'}, ns.text('contributions.empty')));
            if (rows.length > shown.length) {
                children.push(el('button', {
                    type: 'button', 'class': 'aui-button aui-button-link', onclick: function () {
                        state.allRepos = true;
                        renderRepos();
                    }
                }, ns.text('contributions.repos.all', rows.length)));
            }
            ns.replace(sections.repos, children);
        }
    }

    start(document.getElementById('contributions-profile'));
});
