package com.riffle.feature.reader

// WKScriptMessageHandler name the iOS footnote click-listener posts to. The Swift
// bridge registers a handler under this name and forwards the tapped fragment id.
const val FOOTNOTE_ANCHOR_IOS_BRIDGE_NAME: String = "RiffleFootnoteBridge"

// Capture-phase click listener injected into every Readium WKWebView resource on iOS.
//
// Unlike Android — whose @JavascriptInterface bridge resolves the tap synchronously and
// returns a Boolean to decide preventDefault — a WKScriptMessageHandler is async, so the
// listener cannot ask native "is this a footnote?" before the default navigation runs.
// Instead the Kotlin side precomputes the footnote target ids for the current resource
// (FootnoteResolver.footnoteTargetIds) and pushes them into `window.__riffleFootnoteIds`
// on every resource load. The listener intercepts a same-document anchor ONLY when its
// id is in that set, so cross-reference / chapter-link navigation is never disturbed.
val FOOTNOTE_ANCHOR_IOS_INSTALL_SCRIPT: String = """
    (function(){
      if (window.__riffleFootnoteListenerInstalled) return;
      window.__riffleFootnoteListenerInstalled = true;
      var isAnchor = function(el) {
        return !!el && el.nodeType === 1 && el.tagName &&
          el.tagName.toLowerCase() === 'a';
      };
      document.addEventListener('click', function(e) {
        var t = e.target;
        while (t && t.nodeType === 1 && !isAnchor(t)) t = t.parentNode;
        if (!isAnchor(t)) return;
        var href = t.getAttribute('href');
        if (!href) return;
        var id;
        if (href.charAt(0) === '#') {
          id = href.substring(1);
        } else {
          var resolved;
          try { resolved = new URL(href, document.location.href); }
          catch (err) { return; }
          var sameDoc = resolved.origin === document.location.origin &&
            resolved.pathname === document.location.pathname;
          if (!sameDoc) return;
          id = resolved.hash ? resolved.hash.substring(1) : '';
          try { id = decodeURIComponent(id); } catch (err) {}
        }
        if (!id) return;
        // hasOwnProperty, not a bare lookup: ids equal to inherited Object members
        // ('constructor', 'toString', …) would otherwise read truthy and swallow a
        // non-footnote anchor's navigation.
        if (window.__riffleFootnoteIds &&
            Object.prototype.hasOwnProperty.call(window.__riffleFootnoteIds, id)) {
          e.preventDefault();
          e.stopPropagation();
          try {
            window.webkit.messageHandlers.$FOOTNOTE_ANCHOR_IOS_BRIDGE_NAME.postMessage(id);
          } catch (err) {}
        }
      }, true);
    })();
""".trimIndent()
