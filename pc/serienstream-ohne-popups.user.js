// ==UserScript==
// @name         SerienStream – Keine Popups / Popunders / Extra-Tabs
// @namespace    https://github.com/0xPandaSec/serienstream-firetv
// @version      1.3
// @description  Dynamische Popup-Blockierung (keine Domainliste): alles Fremde wird kassiert, auch wenn serienstream die Ad-Domains rotiert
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
    var SERIEN_RE = /(^|\.)serienstream\.(to|cx|ro|ms)$/;
    var IS_SERIEN = SERIEN_RE.test(location.hostname);
    var TAG = '[SS]';

    function hostnameOf(url) {
        try { return new URL(url, location.href).hostname.toLowerCase(); } catch (e) { return ''; }
    }

    function log(msg) {
        try { console.log(TAG, msg); } catch (e) { }
    }

    /**
     * DYNAMISCHE REGEL (statt statischer Domainliste):
     *  - Player-Frame (voe/dood/allisonargueworker/…): ALLES kassieren.
     *    Der Player braucht nie ein Popup — der Popunder sitzt genau hier.
     *  - Serienstream-Frame: nur serienstream-Origin + relative Ziele gehen
     *    im selben Tab weiter; JEDE fremde Domain (neu oder alt) wird kassiert.
     * =>Wenn serienstream die Ad-Domains rotiert, greift die Regel automatisch.
     */
    function decide(url) {
        if (!IS_SERIEN) return 'kill';
        var h = hostnameOf(url);
        if (!h) return 'nav';
        if (SERIEN_RE.test(h)) return 'nav';
        return 'kill';
    }

    var openKiller = function (url) {
        var action = decide(url);
        if (action === 'nav') {
            try { location.href = url; } catch (e) { }
            log('window.open im selben Tab: ' + url);
        } else {
            log('window.open GEBLOCKT (fremde/unbekannte Domain): ' + url);
        }
        return null;
    };

    function patch() {
        // window.open hart verankern (Seite kann den Hook nicht zurueckschreiben)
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

    // Re-Assertion: falls etwas window.open doch umschreibt, zurueckholen (~45s)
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

    /**
     * Klick-Intercept: target=_blank.
     * Serienstream: immer im selben Tab (keine Extra-Tabs, Links bleiben nutzbar).
     * Player-Frame: kassieren (keine Navigation — wuerde den Player ersetzen).
     * Strg/Meta/Mittelklick bleiben dem Nutzer ueberlassen (bewusster neuer Tab).
     */
    document.addEventListener('click', function (e) {
        if (e.ctrlKey || e.metaKey || e.button !== 0) return;
        var t = e.target;
        var a = t && t.closest ? t.closest('a') : null;
        if (!a) return;
        var href = a.getAttribute('href') || '';
        if (!href || href.charAt(0) === '#' || href.indexOf('javascript:') === 0) return;
        if ((a.getAttribute('target') || '').toLowerCase() !== '_blank') return;
        e.preventDefault();
        if (IS_SERIEN) {
            log('_blank im selben Tab geoffnet: ' + href);
            try { location.href = href; } catch (err) { }
        } else {
            log('_blank im Player-Frame GEBLOCKT: ' + href);
        }
    }, true);

    // Formulare mit target=_blank: gleiche Regel
    document.addEventListener('submit', function (e) {
        var f = e.target;
        if (f && (f.getAttribute('target') || '').toLowerCase() === '_blank') {
            e.preventDefault();
            log('Formular-Submit (target=_blank) ' + (IS_SERIEN ? 'im selben Tab' : 'GEBLOCKT (Player-Frame)'));
        }
    }, true);

    /**
     * Spaeter per JS eingefuegte target=_blank-Links neutralisieren —
     * ohne Liste: ALLEN Ankern wird target=_blank abgenommen (dynamisch).
     */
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
                    if ((la.getAttribute('target') || '') === '_blank') {
                        la.removeAttribute('target');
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

    log('aktiv (dynamische Regel, keine Domainliste) auf ' + location.hostname +
        (IS_SERIEN ? ' [Serienstream]' : ' [Player-Frame]'));
})();