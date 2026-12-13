// ==UserScript==
// @name         SerienStream – Keine Popups / Popunders / Extra-Tabs
// @namespace    https://github.com/0xPandaSec/serienstream-firetv
// @version      1.2
// @description  Killt Popups/Popunders auf serienstream.to UND im Player (allisonargueworker/voe/dood) + Push-Prompt
// @author       0xPandaSec
// @match        *://serienstream.to/*
// @match        *://*.serienstream.to/*
// @match        *://serienstream.cx/*
// @match        *://*.serienstream.cx/*
// @match        *://serienstream.ro/*
// @match        *://*.serienstream.ro/*
// @match        *://allisonargueworker.com/*
// @match        *://*.allisonargueworker.com/*
// @match        *://voe.sx/*
// @match        *://*.voe.sx/*
// @match        *://voe.st/*
// @match        *://voe.su/*
// @match        *://voe.wf/*
// @match        *://dood.stream/*
// @match        *://*.dood.stream/*
// @match        *://dood.so/*
// @match        *://*.dood.so/*
// @match        *://dood.wf/*
// @match        *://dood.sh/*
// @match        *://dood.press/*
// @run-at       document-start
// @grant        none
// ==/UserScript==

(function () {
    'use strict';

    // unsafeWindow = echtes Seitenfenster (Tampermonkey-Sandbox umgehen)
    var W = (typeof unsafeWindow !== 'undefined') ? unsafeWindow : window;
    var IS_SERIEN = /(^|\.)serienstream\.(to|cx|ro|ms)$/.test(location.hostname);
    var TAG = '[SS]';

    // Ad-/Popunder-Netzwerke + bekannte Redirect-Landungen
    var AD_HOSTS = [
        'llvpn.com', 'ueuee.com', 'adbmi.com', 'hilltopads.net', 'popcash.net',
        'exoclick.com', 'propellerpops.com', 'adcash.com', 'clickadu.com',
        'coin-have.com', 'crypto-loot.com', 'webminepool.com', 'adnxs.com',
        'doubleclick.net', 'googlesyndication.com', 'periodpennavigation.com',
        'ablelaunchshorts.com'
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

    function isSerienUrl(url) {
        var h = hostnameOf(url);
        return /(^|\.)serienstream\.(to|cx|ro|ms)$/.test(h);
    }

    function log(msg) {
        try { console.log(TAG, msg); } catch (e) { }
    }

    // --- window.open-Hook: hart verankern, damit die Seite ihn nicht zurueckschreiben kann ---
    var openKiller = function (url) {
        log('window.open kassiert: ' + url);
        if (url && !IS_SERIEN && isSerienUrl(url)) {
            try { location.href = url; } catch (e) { }
        }
        return null;
    };

    function patch() {
        try {
            Object.defineProperty(W, 'open', {
                value: openKiller, writable: false, configurable: false
            });
        } catch (e) {
            try { W.open = openKiller; } catch (e2) { }
        }
        // Dialoge stumm schalten
        try { W.alert = function () { }; } catch (e) { }
        try { W.confirm = function () { return true; }; } catch (e) { }
        try { W.prompt = function () { return ''; }; } catch (e) { }
        // Push-Benachrichtigungs-Prompt automatisch ablehnen
        try {
            if (W.Notification && W.Notification.requestPermission) {
                W.Notification.requestPermission = function (cb) { if (cb) cb('denied'); };
            }
        } catch (e) { }
    }

    patch();
    document.addEventListener('DOMContentLoaded', patch);
    window.addEventListener('load', patch);

    // Re-Assertion: falls etwas window.open doch umschreibt, zurueckholen (~45s lang)
    var reAssertions = 0;
    var iv = setInterval(function () {
        reAssertions++;
        try {
            var d = Object.getOwnPropertyDescriptor(W, 'open');
            if (!d || d.writable !== false) {
                patch();
                log('window.open neu verankert');
            }
        } catch (e) { patch(); }
        if (reAssertions > 60) clearInterval(iv);
    }, 750);

    // --- Klick-Intercept: target=_blank ---
    // Serienstream-Seite: Ad-Ziele kassieren, normale Links im selben Tab oeffnen.
    // Player-Iframe: ALLES kassieren (kein iframe-eigene Navigation, die den Player braeuchte).
    document.addEventListener('click', function (e) {
        if (e.ctrlKey || e.metaKey || e.button !== 0) return;
        var t = e.target;
        var a = t && t.closest ? t.closest('a') : null;
        if (!a) return;
        var href = a.getAttribute('href') || '';
        if (!href || href.charAt(0) === '#' || href.indexOf('javascript:') === 0) return;
        if ((a.getAttribute('target') || '').toLowerCase() !== '_blank') return;
        e.preventDefault();
        log('_blank-Klick abgefangen: ' + href);
        if (!IS_SERIEN) return;
        if (isAdHost(href)) return;
        try { location.href = href; } catch (err) { }
    }, true);

    // --- Formulare mit target=_blank ---
    document.addEventListener('submit', function (e) {
        var f = e.target;
        if (f && (f.getAttribute('target') || '').toLowerCase() === '_blank') {
            e.preventDefault();
            log('Formular-Submit (target=_blank) kassiert');
        }
    }, true);

    // --- Spaeter per JS eingefuegte Ad-Links (_blank) neutralisieren ---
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

    log('aktiv auf ' + location.hostname + (IS_SERIEN ? ' (Serienstream)' : ' (Player/Frame)'));
})();