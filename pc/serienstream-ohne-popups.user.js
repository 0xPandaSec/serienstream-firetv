// ==UserScript==
// @name         SerienStream – Keine Popups / Popunders / Extra-Tabs
// @namespace    https://github.com/0xPandaSec/serienstream-firetv
// @version      1.0
// @description  Killt auf serienstream.to alle window.open-Popups, target=_blank-Ad-Links und den Push-Prompt (gleiche Logik wie die Fire-TV-App)
// @author       0xPandaSec
// @match        *://serienstream.to/*
// @match        *://*.serienstream.to/*
// @run-at       document-start
// @grant        none
// ==/UserScript==

(function () {
    'use strict';

    // Ad-/Popunder-Netzwerke (identisch mit pihole-blocklist.txt + App-AD_JS)
    var AD_HOSTS = [
        'llvpn.com', 'ueuee.com', 'adbmi.com', 'hilltopads.net', 'popcash.net',
        'exoclick.com', 'propellerpops.com', 'adcash.com', 'clickadu.com',
        'coin-have.com', 'crypto-loot.com', 'webminepool.com', 'adnxs.com',
        'doubleclick.net', 'googlesyndication.com'
    ];

    function hostnameOf(url) {
        try { return new URL(url, location.href).hostname.toLowerCase(); } catch (e) { return ''; }
    }

    function isAdHost(url) {
        var h = hostnameOf(url);
        if (!h) return false;
        for (var i = 0; i < AD_HOSTS.length; i++) {
            if (h === AD_HOSTS[i] || h.slice(-(AD_HOSTS[i].length + 1)) === '.' + AD_HOSTS[i]) return true;
        }
        return false;
    }

    function isSerien(url) {
        var h = hostnameOf(url);
        return h === 'serienstream.to' || h.slice(-16) === '.serienstream.to';
    }

    function patch() {
        // 1) window.open kassieren (Ad-Tabs). Nur echte Serienstream-Ziele gehen im selben Tab weiter.
        window.open = function (url) {
            if (url && !isAdHost(url) && isSerien(url)) {
                try { location.href = url; } catch (e) { }
            }
            return null;
        };
        // 2) Dialoge stumm schalten
        try { window.alert = function () { }; } catch (e) { }
        try { window.confirm = function () { return true; }; } catch (e) { }
        try { window.prompt = function () { return ''; }; } catch (e) { }
        // 3) Push-Benachrichtigungs-Prompt automatisch ablehnen
        try {
            if (window.Notification && Notification.requestPermission) {
                Notification.requestPermission = function (cb) { if (cb) cb('denied'); };
            }
        } catch (e) { }
    }

    patch();
    document.addEventListener('DOMContentLoaded', patch);
    window.addEventListener('load', patch);

    // 4) Klicks auf target=_blank-Links: Ad-Links verschlucken, alles andere im selben Tab oeffnen.
    //    (Strg/Meta/Mittelklick bleiben erlaubt – da will der Nutzer bewusst einen neuen Tab.)
    document.addEventListener('click', function (e) {
        if (e.ctrlKey || e.metaKey || e.button !== 0) return;
        var t = e.target;
        var a = t && t.closest ? t.closest('a') : null;
        if (!a) return;
        var href = a.getAttribute('href') || '';
        if (!href || href.charAt(0) === '#' || href.indexOf('javascript:') === 0) return;
        if ((a.getAttribute('target') || '').toLowerCase() !== '_blank') return;
        e.preventDefault();
        if (isAdHost(href)) return; // Ad-Ziel: komplett kassieren
        try { location.href = href; } catch (err) { }
    }, true);

    // 5) Spaeter per JS eingefuegte Ad-Links (_blank) neutralisieren
    var mo = new MutationObserver(function (records) {
        for (var i = 0; i < records.length; i++) {
            var added = records[i].addedNodes;
            for (var j = 0; j < added.length; j++) {
                var n = added[j];
                if (n.nodeType !== 1) continue;
                var list = [];
                if (n.tagName === 'A') list.push(n);
                if (n.querySelectorAll) {
                    list = list.concat(Array.prototype.slice.call(n.querySelectorAll('a')));
                }
                for (var k = 0; k < list.length; k++) {
                    var la = list[k];
                    if ((la.getAttribute('target') || '') === '_blank' &&
                        isAdHost(la.getAttribute('href') || '')) {
                        la.removeAttribute('target');
                        la.removeAttribute('href');
                    }
                }
            }
        }
    });

    function startObserver() {
        if (document.documentElement) {
            mo.observe(document.documentElement, { childList: true, subtree: true });
        }
    }

    startObserver();
    document.addEventListener('DOMContentLoaded', startObserver);
})();