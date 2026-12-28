(function (ns) {
    'use strict';
    var el = ns.el;

    function showAliases(container, slug) {
        var path = '/users/' + encodeURIComponent(slug) + '/aliases';
        var notice = el('div', {});

        function fail(error) {
            ns.replace(notice, ns.message('error',
                error.status === 400 ? ns.text('contributions.alias.invalid')
                    : error.status === 409 ? ns.text('contributions.alias.conflict')
                    : error.status === 404 ? ns.text('contributions.admin.user.missing')
                    : ns.text('contributions.error')));
        }

        function render(aliases) {
            var input = el('input', {'class': 'text medium-field', type: 'email', id: 'gc-alias', required: true, autocomplete: 'off'});
            notice.textContent = '';
            ns.replace(container, [
                aliases.length ? el('ul', {'class': 'gc-list'}, aliases.map(function (email) {
                    return el('li', {}, [email, ' ', el('button', {
                        type: 'button', 'class': 'aui-button aui-button-link',
                        'aria-label': ns.text('contributions.alias.remove') + ' ' + email,
                        onclick: function () {
                            ns.rest('DELETE', path + '?email=' + encodeURIComponent(email)).then(render).catch(fail);
                        }
                    }, ns.text('contributions.alias.remove'))]);
                })) : el('p', {'class': 'gc-muted'}, ns.text('contributions.alias.none')),
                el('form', {
                    'class': 'aui gc-inline', onsubmit: function (event) {
                        event.preventDefault();
                        ns.rest('POST', path, {email: input.value}).then(render).catch(fail);
                    }
                }, [
                    el('label', {'for': 'gc-alias'}, ns.text('contributions.alias.email')), input,
                    el('button', {type: 'submit', 'class': 'aui-button'}, ns.text('contributions.alias.add'))
                ]),
                notice
            ]);
        }

        ns.replace(container, notice);
        ns.rest('GET', path).then(render).catch(fail);
    }

    function startAdmin() {
        var form = document.getElementById('contributions-settings');
        var progress = document.getElementById('contributions-progress');
        var reindex = document.getElementById('contributions-reindex');
        var notice = el('div', {});
        var fields = {
            timezone: document.getElementById('gc-timezone'),
            excluded: document.getElementById('gc-excluded'),
            parallelism: document.getElementById('gc-parallelism'),
            batchSize: document.getElementById('gc-batch')
        };
        form.appendChild(notice);
        if (Intl.supportedValuesOf) {
            ns.replace(document.getElementById('gc-zones'), Intl.supportedValuesOf('timeZone').map(function (zone) {
                return el('option', {value: zone});
            }));
        }

        function fill(settings) {
            fields.timezone.value = settings.timezone;
            fields.excluded.value = settings.excluded.join('\n');
            fields.parallelism.value = settings.parallelism;
            fields.batchSize.value = settings.batchSize;
        }

        function showError(error) {
            ns.replace(notice, ns.message('error',
                error.status === 400 ? ns.text('contributions.admin.invalid')
                    : error.status === 409 ? ns.text('contributions.admin.busy')
                    : ns.text('contributions.error')));
        }

        function refresh() {
            return ns.rest('GET', '/admin/status').then(function (status) {
                var locale = ns.text('contributions.locale');
                progress.textContent = ns.text('contributions.admin.progress', status.done, status.total, status.failed) +
                    (status.running ? ' ' + ns.text('contributions.admin.running') : '');
                reindex.disabled = status.running;
                ns.replace(document.getElementById('contributions-repos'), status.repositories.map(function (repo) {
                    return el('tr', {}, [
                        el('td', {}, repo.project + '/' + repo.repo),
                        el('td', {}, repo.lastIndexedAt ? new Date(repo.lastIndexedAt).toLocaleString(locale) : '–'),
                        el('td', {}, repo.lastError || (repo.backfillDone
                            ? ns.text('contributions.admin.done') : ns.text('contributions.admin.pending')))
                    ]);
                }));
                if (status.running) {
                    setTimeout(refresh, 5000);
                }
            }).catch(showError);
        }

        form.addEventListener('submit', function (event) {
            event.preventDefault();
            ns.rest('PUT', '/admin/settings', {
                timezone: fields.timezone.value.trim(),
                excluded: fields.excluded.value.split('\n'),
                parallelism: Number(fields.parallelism.value),
                batchSize: Number(fields.batchSize.value)
            }).then(function (settings) {
                fill(settings);
                ns.replace(notice, ns.message('success', ns.text('contributions.saved')));
                setTimeout(refresh, 1000);
            }).catch(showError);
        });
        reindex.addEventListener('click', function () {
            if (window.confirm(ns.text('contributions.admin.reindex.confirm'))) {
                reindex.disabled = true;
                ns.rest('POST', '/admin/reindex').then(function () {
                    setTimeout(refresh, 1000);
                }).catch(showError);
            }
        });
        document.getElementById('contributions-alias-user').addEventListener('submit', function (event) {
            event.preventDefault();
            showAliases(document.getElementById('contributions-aliases'), document.getElementById('gc-user').value.trim());
        });

        ns.rest('GET', '/admin/settings').then(fill).catch(showError);
        refresh();
    }

    document.addEventListener('DOMContentLoaded', function () {
        var aliases = document.getElementById('contributions-aliases');
        if (document.getElementById('contributions-admin')) {
            startAdmin();
        } else {
            showAliases(aliases, aliases.getAttribute('data-user-slug'));
        }
    });
})(window.ContributionsHeatmap);
