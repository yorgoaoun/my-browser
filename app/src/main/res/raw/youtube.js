/* My Browser - YouTube helper. Safe to run many times: it installs once per page.
   Every hook is wrapped in try/catch and falls back to the original behaviour. */
(function () {
  'use strict';
  if (window.__mbYT) return;
  window.__mbYT = true;
  var AD_KEYS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams', 'adBreakParams'];

  /* 1. Remove ad fields from player data. Returns the same object, changed in place. */
  function prune(o, depth) {
    try {
      if (!o || typeof o !== 'object' || depth > 6) return o;
      for (var i = 0; i < AD_KEYS.length; i++) {
        if (Object.prototype.hasOwnProperty.call(o, AD_KEYS[i])) delete o[AD_KEYS[i]];
      }
      if (o.playerResponse) prune(o.playerResponse, depth + 1);
      if (Array.isArray(o)) for (var j = 0; j < o.length && j < 20; j++) prune(o[j], depth + 1);
      else if (o.response) prune(o.response, depth + 1);
    } catch (e) {}
    return o;
  }
  function looksLikePlayer(o) {
    try { return o && typeof o === 'object' && (o.adPlacements || o.playerAds || o.adSlots || o.playerResponse || o.streamingData); }
    catch (e) { return false; }
  }

  /* Player data already embedded in the page (first load). */
  try { prune(window.ytInitialPlayerResponse, 0); } catch (e) {}

  /* JSON.parse: prune only results that look like player data. */
  try {
    var origParse = JSON.parse;
    JSON.parse = function () {
      var r = origParse.apply(this, arguments);
      try { if (looksLikePlayer(r)) prune(r, 0); } catch (e) {}
      return r;
    };
  } catch (e) {}

  /* Ask the player API for no ads (outgoing request bodies). */
  try {
    var origStringify = JSON.stringify;
    JSON.stringify = function (value) {
      try {
        var pc = value && value.playbackContext;
        if (pc && pc.contentPlaybackContext) pc.contentPlaybackContext.isInlinePlaybackNoAd = true;
      } catch (e) {}
      return origStringify.apply(this, arguments);
    };
  } catch (e) {}

  /* fetch: prune JSON from player and next endpoints. */
  try {
    var origJson = Response.prototype.json;
    Response.prototype.json = function () {
      var url = '';
      try { url = this.url || ''; } catch (e) {}
      return origJson.apply(this, arguments).then(function (data) {
        try { if (/\/youtubei\/v1\/(player|next|browse|reel)/.test(url)) prune(data, 0); } catch (e) {}
        return data;
      });
    };
  } catch (e) {}

  /* 2. Keep playing when the page is in the background or the mini player. */
  try {
    Object.defineProperty(Document.prototype, 'hidden', { configurable: true, get: function () { return false; } });
    Object.defineProperty(Document.prototype, 'visibilityState', { configurable: true, get: function () { return 'visible'; } });
    Object.defineProperty(Document.prototype, 'webkitHidden', { configurable: true, get: function () { return false; } });
    ['visibilitychange', 'webkitvisibilitychange', 'blur'].forEach(function (t) {
      window.addEventListener(t, function (e) { e.stopImmediatePropagation(); }, true);
      document.addEventListener(t, function (e) { e.stopImmediatePropagation(); }, true);
    });
  } catch (e) {}

  /* 3. Hide ad slots, promoted items and the anti-ad-blocker dialog. */
  var CSS = [
    'ytm-promoted-sparkles-web-renderer', 'ytm-promoted-video-renderer', 'ytm-companion-ad-renderer',
    'ytm-ad-slot-renderer', 'ad-slot-renderer', 'ytm-display-ad-renderer', 'ytm-statement-banner-renderer',
    'ytm-mealbar-promo-renderer', 'ytm-in-feed-ad-layout-renderer', 'ytd-ad-slot-renderer',
    'ytd-in-feed-ad-layout-renderer', 'ytd-promoted-sparkles-web-renderer', '.ytp-ad-overlay-container',
    '.ytp-ad-image-overlay', 'ytd-enforcement-message-view-model', 'ytm-enforcement-message-view-model',
    '#masthead-ad', '.ad-container', 'ytm-rich-item-renderer:has(ytm-ad-slot-renderer)'
  ].join(',') + '{display:none!important}';
  function addStyle() {
    try {
      if (document.getElementById('mb-yt')) return;
      var s = document.createElement('style');
      s.id = 'mb-yt';
      s.textContent = CSS;
      (document.head || document.documentElement).appendChild(s);
    } catch (e) {}
  }
  addStyle();

  /* 4. Fallback: skip or fast-forward any ad that still plays, remove the block dialog. */
  setInterval(function () {
    try {
      addStyle();
      var p = document.querySelector('.ad-showing,.ad-interrupting');
      var v = document.querySelector('video');
      if (p && v) {
        v.muted = true;
        if (isFinite(v.duration) && v.duration > 0) v.currentTime = v.duration;
        var b = document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytm-skip-ad-button');
        if (b) b.click();
      } else if (v && v.muted && v.dataset.mbMuted === '1') {
        v.muted = false; delete v.dataset.mbMuted;
      }
      if (p && v) v.dataset.mbMuted = '1';
      var nag = document.querySelector('ytd-enforcement-message-view-model,ytm-enforcement-message-view-model');
      if (nag) {
        var d = nag.closest('tp-yt-paper-dialog,ytm-dialog,bottom-sheet-container') || nag;
        d.remove();
        var bd = document.querySelector('tp-yt-iron-overlay-backdrop');
        if (bd) bd.remove();
        if (v && v.paused) v.play().catch(function () {});
      }
    } catch (e) {}
  }, 300);
})();
