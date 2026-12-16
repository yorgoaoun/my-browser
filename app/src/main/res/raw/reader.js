/* My Browser reader mode. Runs again to switch off (reloads the page). */
(function () {
  try {
    if (document.getElementById('mb-reader')) { location.reload(); return 'off'; }
    var scores = new Map();
    var ps = document.getElementsByTagName('p');
    for (var i = 0; i < ps.length; i++) {
      var len = (ps[i].textContent || '').trim().length;
      if (len < 40 || !ps[i].parentElement) continue;
      var parent = ps[i].parentElement;
      scores.set(parent, (scores.get(parent) || 0) + len);
    }
    var best = null, top = 0;
    scores.forEach(function (v, k) { if (v > top) { top = v; best = k; } });
    if (!best || top < 500) return 'none';

    var keep = { P: 1, H2: 1, H3: 1, H4: 1, BLOCKQUOTE: 1, UL: 1, OL: 1, LI: 1, PRE: 1, CODE: 1, FIGURE: 1,
      FIGCAPTION: 1, IMG: 1, A: 1, EM: 1, STRONG: 1, B: 1, I: 1, BR: 1, SPAN: 1, SUP: 1, SUB: 1 };
    function safeUrl(u) {
      try { var x = new URL(u, location.href); return x.protocol === 'https:' ? x.href : null; } catch (e) { return null; }
    }
    /* Copies an element using only safe tags and attributes; text is copied as text. */
    function copy(node) {
      if (node.nodeType === 3) return document.createTextNode(node.nodeValue);
      if (node.nodeType !== 1 || !keep[node.tagName]) return null;
      var out = document.createElement(node.tagName === 'SPAN' ? 'span' : node.tagName.toLowerCase());
      if (node.tagName === 'A') { var h = safeUrl(node.getAttribute('href')); if (h) out.setAttribute('href', h); }
      if (node.tagName === 'IMG') {
        var s = safeUrl(node.getAttribute('src') || node.getAttribute('data-src') || '');
        if (!s) return null;
        out.setAttribute('src', s);
        out.setAttribute('alt', node.getAttribute('alt') || '');
        out.setAttribute('loading', 'lazy');
      }
      for (var c = node.firstChild; c; c = c.nextSibling) { var k = copy(c); if (k) out.appendChild(k); }
      return out;
    }

    var title = document.querySelector('h1');
    var titleText = ((title && title.textContent) || document.title || '').trim();
    var root = document.createElement('article');
    root.id = 'mb-reader';
    var h = document.createElement('h1');
    h.textContent = titleText;
    root.appendChild(h);
    var site = document.createElement('div');
    site.className = 'mb-site';
    site.textContent = location.hostname.replace(/^www\./, '');
    root.appendChild(site);
    for (var n = best.firstChild; n; n = n.nextSibling) {
      var k = copy(n);
      if (k && (k.nodeType === 1 || (k.nodeValue || '').trim())) root.appendChild(k);
    }

    var old = document.querySelectorAll('style, link[rel~="stylesheet"], script');
    for (var j = 0; j < old.length; j++) old[j].remove();
    var body = document.body;
    while (body.firstChild) body.removeChild(body.firstChild);
    while (body.attributes.length) body.removeAttribute(body.attributes[0].name);
    var css = document.createElement('style');
    css.textContent =
      'html,body{background:#0E1013!important;color:#E9ECEF!important;margin:0}' +
      '#mb-reader{font:18px/1.6 system-ui,-apple-system,Roboto,sans-serif;max-width:680px;margin:0 auto;padding:32px 20px 96px;' +
      'overflow-wrap:break-word}' +
      '#mb-reader h1{font-size:30px;line-height:1.2;letter-spacing:-0.02em;margin:0 0 8px}' +
      '#mb-reader h2,#mb-reader h3,#mb-reader h4{line-height:1.3;margin:1.6em 0 .4em}' +
      '#mb-reader .mb-site{color:#9AA1AA;font-size:14px;margin-bottom:28px}' +
      '#mb-reader a{color:#5DE2B5}#mb-reader img{max-width:100%;height:auto;border-radius:12px}' +
      '#mb-reader blockquote{margin:1em 0;padding-left:16px;border-left:3px solid #2A2F36;color:#C5CAD1}' +
      '#mb-reader pre{overflow:auto;background:#181B20;padding:12px;border-radius:8px;font-size:15px}';
    document.head.appendChild(css);
    body.appendChild(root);
    window.scrollTo(0, 0);
    return 'on';
  } catch (e) { return 'none'; }
})()
