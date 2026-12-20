package com.klipzu.app.ui.browser

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * Brave Shields-style in-page cosmetic hiding, anti-popunder/clickjacking defusers, and
 * MIME-matched noop/VAST responses for Android WebView (zero `@JavascriptInterface` exposure).
 */
object BraveShieldsJs {

    // 1x1 transparent GIF so blocked ad images collapse cleanly without broken-image icons
    private val TRANSPARENT_GIF = byteArrayOf(
        0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
        0x80.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
        0x21, 0xF9.toByte(), 0x04, 0x01, 0x00, 0x00, 0x00, 0x00,
        0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
        0x02, 0x02, 0x44, 0x01, 0x00, 0x3B,
    )
    private val EMPTY_VAST_XML = """<?xml version="1.0" encoding="UTF-8"?><VAST version="3.0"/>""".toByteArray(Charsets.UTF_8)
    private val EMPTY_JS = "/* kl-shield */".toByteArray(Charsets.UTF_8)
    private val EMPTY_BYTES = ByteArray(0)

    /**
     * Returns a clean, MIME-matched empty/surrogate response for a blocked ad/tracker request so
     * pages don't stall waiting on failed scripts or show broken image frames.
     * For VAST/VMAP video ad requests, returns an empty `<VAST version="3.0"/>` XML document so
     * video players skip pre-roll ads immediately.
     */
    fun emptyResponseFor(url: String, engine: AdBlockEngine): WebResourceResponse {
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store",
        )
        if (engine.isVastXmlRequest(url)) {
            return WebResourceResponse("application/xml", "utf-8", 200, "OK", headers, ByteArrayInputStream(EMPTY_VAST_XML))
        }
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".js") || path.endsWith(".mjs") ->
                WebResourceResponse("application/javascript", "utf-8", 200, "OK", headers, ByteArrayInputStream(EMPTY_JS))
            path.endsWith(".css") ->
                WebResourceResponse("text/css", "utf-8", 200, "OK", headers, ByteArrayInputStream(EMPTY_BYTES))
            path.endsWith(".gif") || path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".webp") || path.endsWith(".svg") ->
                WebResourceResponse("image/gif", null, 200, "OK", headers, ByteArrayInputStream(TRANSPARENT_GIF))
            path.endsWith(".json") ->
                WebResourceResponse("application/json", "utf-8", 200, "OK", headers, ByteArrayInputStream("{}".toByteArray()))
            path.endsWith(".html") || path.endsWith(".htm") ->
                WebResourceResponse("text/html", "utf-8", 200, "OK", headers, ByteArrayInputStream(EMPTY_BYTES))
            else ->
                WebResourceResponse("text/plain", "utf-8", 200, "OK", headers, ByteArrayInputStream(EMPTY_BYTES))
        }
    }

    /**
     * Builds the JavaScript payload injected on `onPageStarted` / `onPageFinished` when Shields are UP:
     * 1. Injects `<style id="klipzu-shields-cosmetic">` with compiled global + site-specific CSS rules.
     * 2. Installs idempotent anti-popunder (`window.open`) + anti-adblock defusers.
     * 3. Runs a lightweight throttled `MutationObserver` to neutralize transparent clickjacking overlays
     *    over video players and auto-skip YouTube ad slots, returning the hidden element count.
     */
    fun buildInjectScript(
        css: String,
        aggressive: Boolean,
        blockPopups: Boolean,
    ): String {
        val cssLiteral = jsQuote(css)
        return """
            (function() {
              try {
                // 1. Inject or update Brave-style cosmetic hiding stylesheet
                var css = $cssLiteral;
                if (css && css.length > 0) {
                  var styleId = 'klipzu-shields-cosmetic';
                  var st = document.getElementById(styleId);
                  if (!st) {
                    st = document.createElement('style');
                    st.id = styleId;
                    (document.head || document.documentElement).appendChild(st);
                  }
                  if (st.textContent !== css) st.textContent = css;
                }

                // 2. Neutralize common anti-adblock & popunder script globals (idempotent)
                if (!window.__klipzuShieldsDefused) {
                  window.__klipzuShieldsDefused = true;
                  try { window.canRunAds = true; } catch (_) {}
                  try { window.isAdBlockActive = false; } catch (_) {}
                  try { window.adblock = false; } catch (_) {}
                  try { window.google_ad_status = 1; } catch (_) {}
                  var noop = function() { return false; };
                  var trapNames = ['popMagic', 'BetterJsPop', 'ExoLoader', 'blockAdBlock', 'fuckAdBlock', 'sniffAdBlock'];
                  for (var t = 0; t < trapNames.length; t++) {
                    try {
                      Object.defineProperty(window, trapNames[t], {
                        value: { onDetected: noop, onNotDetected: function(cb){ try{cb();}catch(_){} }, check: noop, init: noop, add: noop },
                        writable: false,
                        configurable: true
                      });
                    } catch (_) {}
                  }

                  // 3. Guard window.open against popunders / cross-site ad tabs
                  if (${if (blockPopups) "true" else "false"} && typeof window.open === 'function') {
                    var origOpen = window.open;
                    var oauthHosts = ['accounts.google.com', 'appleid.apple.com', 'login.microsoftonline.com', 'facebook.com', 'github.com'];
                    window.open = function(url, name, specs) {
                      try {
                        if (!url || url === 'about:blank') return { closed: true, close: noop, focus: noop, blur: noop, document: { write: noop, close: noop } };
                        var u = new URL(String(url), location.href);
                        var isSameHost = u.hostname === location.hostname || u.hostname.endsWith('.' + location.hostname);
                        var isOauth = oauthHosts.some(function(h) { return u.hostname === h || u.hostname.endsWith('.' + h); });
                        if (isSameHost || isOauth) return origOpen.apply(window, arguments);
                        return { closed: true, close: noop, focus: noop, blur: noop };
                      } catch (_) {
                        return { closed: true, close: noop, focus: noop, blur: noop };
                      }
                    };
                  }
                }

                // 4. Clean dynamic ad overlays, transparent clickjacking shields, & YouTube ad slots
                var aggressive = ${if (aggressive) "true" else "false"};
                var hiddenNow = 0;

                function sweepAds() {
                  var count = 0;
                  try {
                    // YouTube mobile / web ad skipper (matches Brave's built-in YouTube ad shield)
                    var host = location.hostname || '';
                    if (host.indexOf('youtube.com') !== -1) {
                      var skipBtns = document.querySelectorAll('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, button[class*="skip-ad"]');
                      for (var b = 0; b < skipBtns.length; b++) {
                        try { skipBtns[b].click(); count++; } catch (_) {}
                      }
                      var adPlayer = document.querySelector('.ad-showing video');
                      if (adPlayer && isFinite(adPlayer.duration) && adPlayer.duration > 0) {
                        adPlayer.muted = true;
                        adPlayer.currentTime = adPlayer.duration;
                        count++;
                      }
                    }

                    // Remove transparent full-screen clickjacking overlays over video players
                    if (aggressive && document.body) {
                      var vw = window.innerWidth || 360;
                      var vh = window.innerHeight || 640;
                      var nodes = document.querySelectorAll('a[target="_blank"], div[style*="z-index"], iframe[style*="z-index"]');
                      for (var i = 0; i < nodes.length && i < 120; i++) {
                        var el = nodes[i];
                        if (el.dataset && el.dataset.klShieldChecked) continue;
                        if (el.querySelector('video, input, form, button[type="submit"]')) continue;
                        var cs = window.getComputedStyle(el);
                        if (cs.display === 'none' || cs.visibility === 'hidden') continue;
                        var pos = cs.position;
                        var z = parseInt(cs.zIndex, 10) || 0;
                        if ((pos === 'fixed' || pos === 'absolute') && z >= 9999) {
                          var r = el.getBoundingClientRect();
                          var coversScreen = r.width >= vw * 0.65 && r.height >= vh * 0.45;
                          var textLen = (el.textContent || '').trim().length;
                          var bgTransparent = cs.backgroundColor === 'rgba(0, 0, 0, 0)' || cs.backgroundColor === 'transparent' || parseFloat(cs.opacity) < 0.08;
                          var isBlankOverlayLink = el.tagName === 'A' && coversScreen && textLen < 8;
                          var isEmptyOverlay = coversScreen && textLen === 0 && bgTransparent && !el.querySelector('img, svg, canvas');
                          if (isBlankOverlayLink || isEmptyOverlay) {
                            el.style.setProperty('display', 'none', 'important');
                            el.style.setProperty('pointer-events', 'none', 'important');
                            count++;
                          }
                        }
                        if (el.dataset) el.dataset.klShieldChecked = '1';
                      }
                    }

                    // Count matched hidden ad slots for Shields UI breakdown
                    var matched = document.querySelectorAll('ins.adsbygoogle, [id^="google_ads_iframe"], [id^="div-gpt-ad"], .OUTBRAIN, [id^="taboola-"], amp-ad, ad-slot-renderer, ytm-promoted-sparkles-web-renderer, shreddit-ad-post');
                    count += matched.length;
                  } catch (_) {}
                  return count;
                }

                hiddenNow = sweepAds();

                if (!window.__klipzuShieldsObserver && typeof MutationObserver !== 'undefined' && document.documentElement) {
                  var timer = null;
                  var obs = new MutationObserver(function() {
                    if (timer) return;
                    timer = setTimeout(function() {
                      timer = null;
                      sweepAds();
                    }, 350);
                  });
                  obs.observe(document.documentElement, { childList: true, subtree: true });
                  window.__klipzuShieldsObserver = obs;
                }
                return hiddenNow;
              } catch (e) {
                return 0;
              }
            })();
        """.trimIndent()
    }

    /** Removes injected cosmetic stylesheet when the user turns Shields DOWN for a site. */
    const val REMOVE_COSMETIC_JS = """
        (function() {
          try {
            var st = document.getElementById('klipzu-shields-cosmetic');
            if (st && st.parentNode) st.parentNode.removeChild(st);
            if (window.__klipzuShieldsObserver) {
              window.__klipzuShieldsObserver.disconnect();
              window.__klipzuShieldsObserver = null;
            }
          } catch (_) {}
        })();
    """

    private fun jsQuote(s: String): String {
        val sb = StringBuilder(s.length + 16)
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
