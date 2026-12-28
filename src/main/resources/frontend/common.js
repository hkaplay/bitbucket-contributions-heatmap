(function (ns) {
    'use strict';
    var BASE = AJS.contextPath() + '/rest/contributions/1.0';

    /** Text is always written through textContent, so data such as commit messages is never parsed as HTML. */
    ns.el = function (tag, attributes, children) {
        var node = document.createElement(tag);
        Object.keys(attributes || {}).forEach(function (name) {
            var value = attributes[name];
            if (name.slice(0, 2) === 'on') {
                node.addEventListener(name.slice(2), value);
            } else if (value !== null && value !== undefined && value !== false) {
                node.setAttribute(name, value === true ? '' : value);
            }
        });
        [].concat(children === undefined ? [] : children).forEach(function (child) {
            node.appendChild(child instanceof Node ? child : document.createTextNode(String(child)));
        });
        return node;
    };

    ns.replace = function (node, children) {
        node.textContent = '';
        [].concat(children).forEach(function (child) {
            node.appendChild(child);
        });
    };

    ns.rest = function (method, path, body) {
        return fetch(BASE + path, {
            method: method,
            credentials: 'same-origin',
            headers: {'Accept': 'application/json', 'Content-Type': 'application/json', 'X-Atlassian-Token': 'no-check'},
            body: body === undefined ? undefined : JSON.stringify(body)
        }).then(function (response) {
            if (!response.ok) {
                var error = new Error('HTTP ' + response.status);
                error.status = response.status;
                throw error;
            }
            return response.json();
        });
    };

    var messages;

    /** Interface text rendered by the server; {0}, {1}… are replaced with the given values. */
    ns.text = function (key) {
        if (!messages) {
            messages = {};
            document.getElementById('contributions-messages').content.querySelectorAll('[data-key]').forEach(function (node) {
                messages[node.getAttribute('data-key')] = node.textContent;
            });
        }
        var args = arguments;
        return messages[key].replace(/\{(\d)\}/g, function (match, index) { return args[Number(index) + 1]; });
    };

    ns.message = function (type, text) {
        return ns.el('div', {'class': 'aui-message aui-message-' + type, role: type === 'error' ? 'alert' : 'status'}, text);
    };
})(window.ContributionsHeatmap);
