package com.klipzu.app.ui.browser

import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * Brave Shields-style in-page zero-video-ad engine, cosmetic hiding, anti-popunder/clickjacking
 * defusers, YouTube JSON ad pruning, VAST/IMA surrogates, and MIME-matched noop responses
 * for Android WebView (zero `@JavascriptInterface` exposure).
 */
object BraveShieldsJs {

    private val EMPTY_VAST_XML = """<?xml version="1.0" encoding="UTF-8"?><VAST version="3.0"/>""".toByteArray(Charsets.UTF_8)
    private val EMPTY_BYTES = ByteArray(0)

    /** Brave-style privacy headers sent with page loads. */
    val PRIVACY_HEADERS: Map<String, String> = mapOf(
        "DNT" to "1",
        "Sec-GPC" to "1",
    )

    /**
     * Returns a clean, MIME-matched empty/surrogate response for a blocked ad/tracker request so
     * pages don't stall waiting on failed scripts or show broken image frames.
     * For VAST/VMAP/IMA video ad requests, returns an empty `<VAST version="3.0"/>` XML document so
     * video players skip pre-roll ads immediately.
     */
    fun emptyResponseFor(url: String, engine: AdBlockEngine): WebResourceResponse {
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store",
        )
        // Video ad tags (VAST/VMAP/IMA) get an instant 200 empty VAST XML so video players skip
        // pre-rolls/mid-rolls immediately instead of stalling on a network error.
        if (engine.isVastXmlRequest(url)) {
            return WebResourceResponse("application/xml", "utf-8", 200, "OK", headers, ByteArrayInputStream(EMPTY_VAST_XML))
        }
        // All other blocked ads, trackers, banners, Flash .swf, and error monitors return HTTP 403
        // (mirrors Brave/uBlock ERR_BLOCKED_BY_CLIENT so <script>/<img>/<object> fire onerror cleanly
        // and never execute or render).
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            403,
            "Blocked by Klipzu Shields",
            headers,
            ByteArrayInputStream(EMPTY_BYTES),
        )
    }

    /**
     * Builds the idempotent Brave Shields JavaScript payload injected early (`onPageCommitVisible`,
     * `onPageStarted`, `onProgressChanged`, and `onPageFinished`):
     * 1. Injects `<style id="klipzu-shields-cosmetic">` with global + site-specific cosmetic CSS.
     * 2. Prunes YouTube ad JSON (`adPlacements`, `playerAds`, `adSlots`, `adBreakHeartbeatParams`)
     *    across `ytInitialPlayerResponse`, `JSON.parse`, and `Response.prototype.json`.
     * 3. Intercepts `fetch` & `XMLHttpRequest` for VAST/VMAP/VPAID/IMA/preroll/midroll ad tags,
     *    returning instant empty `<VAST version="3.0"/>` XML so streaming players skip ads cleanly.
     * 4. Installs `google.ima` surrogate stub + anti-adblock / popunder / push-notification defusers.
     * 5. Runs a lightweight `MutationObserver` + active `<video>` ad guard to skip/mute any in-player
     *    ad (`ad-showing`, `vjs-ad-playing`, `jw-flag-ads`, `fluid_ad_playing`, or ad-URL `<video>`),
     *    and removes transparent clickjacking overlays stacked over video players.
     */
    fun buildInjectScript(
        css: String,
        aggressive: Boolean,
        blockPopups: Boolean,
    ): String {
        val cssLiteral = jsQuote(css)
        val oauthArrayLiteral = AdBlockEngine.OAUTH_ALLOW_HOSTS.joinToString(prefix = "[", postfix = "]") { jsQuote(it) }
        return """
            (function() {
              try {
                window.__klipzuShieldsActive = true;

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

                // 2. Install idempotent Brave Shields scriptlet layer (YouTube JSON prune + VAST/IMA + anti-popunder)
                if (!window.__klipzuShieldsV3) {
                  window.__klipzuShieldsV3 = true;
                  var noop = function() { return false; };
                  var hostNow = (location.hostname || '').toLowerCase();
                  var isYouTube = hostNow.indexOf('youtube.com') !== -1;

                  // 2a. Neutralize anti-adblock & popunder script traps
                  try { window.canRunAds = true; } catch (_) {}
                  try { window.isAdBlockActive = false; } catch (_) {}
                  try { window.adblock = false; } catch (_) {}
                  try { window.google_ad_status = 1; } catch (_) {}
                  var trapNames = ['popMagic', 'BetterJsPop', 'ExoLoader', 'blockAdBlock', 'fuckAdBlock', 'sniffAdBlock', 'Pu'];
                  for (var t = 0; t < trapNames.length; t++) {
                    try {
                      Object.defineProperty(window, trapNames[t], {
                        value: { onDetected: noop, onNotDetected: function(cb){ try{cb();}catch(_){} }, check: noop, init: noop, add: noop },
                        writable: false,
                        configurable: true
                      });
                    } catch (_) {}
                  }

                  // 2b. Block spammy "Allow notifications to watch video" push-ad prompts (like Brave)
                  if (typeof window.Notification === 'function') {
                    try {
                      window.Notification.requestPermission = function(cb) {
                        if (typeof cb === 'function') { try { cb('denied'); } catch (_) {} }
                        return Promise.resolve('denied');
                      };
                    } catch (_) {}
                  }

                  // 2c. YouTube JSON Ad Pruner (strips adPlacements / playerAds / adSlots before player boots)
                  function pruneYoutubeAds(obj, depth) {
                    if (!obj || typeof obj !== 'object' || (depth || 0) > 8) return obj;
                    if (Array.isArray(obj)) {
                      for (var i = obj.length - 1; i >= 0; i--) {
                        var it = obj[i];
                        if (it && typeof it === 'object' && (
                          it.adSlotRenderer || it.promotedSparklesWebRenderer ||
                          it.promotedSparklesTextSearchRenderer || it.inFeedAdLayoutRenderer ||
                          it.promotedVideoRenderer || it.statementBannerRenderer ||
                          it.brandVideoSingletonRenderer
                        )) {
                          obj.splice(i, 1);
                        } else {
                          pruneYoutubeAds(it, (depth || 0) + 1);
                        }
                      }
                      return obj;
                    }
                    if ('adPlacements' in obj) obj.adPlacements = [];
                    if ('playerAds' in obj) obj.playerAds = [];
                    if ('adSlots' in obj) obj.adSlots = [];
                    if ('adBreakHeartbeatParams' in obj) delete obj.adBreakHeartbeatParams;
                    if ('adBreakParams' in obj) delete obj.adBreakParams;
                    if (obj.playerResponse) pruneYoutubeAds(obj.playerResponse, (depth || 0) + 1);
                    if (obj.contents) pruneYoutubeAds(obj.contents, (depth || 0) + 1);
                    return obj;
                  }

                  if (isYouTube) {
                    try { if (window.ytInitialPlayerResponse) pruneYoutubeAds(window.ytInitialPlayerResponse, 0); } catch (_) {}
                    try { if (window.ytInitialData) pruneYoutubeAds(window.ytInitialData, 0); } catch (_) {}
                    try {
                      var origJsonParse = JSON.parse;
                      JSON.parse = function(text, reviver) {
                        var parsed = origJsonParse.call(JSON, text, reviver);
                        if (window.__klipzuShieldsActive && parsed && typeof parsed === 'object' && ('adPlacements' in parsed || 'playerAds' in parsed || 'adSlots' in parsed || 'playerResponse' in parsed)) {
                          pruneYoutubeAds(parsed, 0);
                        }
                        return parsed;
                      };
                    } catch (_) {}
                  }

                  // 2d. Universal VAST / VMAP / IMA / Video-Ad fetch & XHR interceptor
                  var AD_NET_RE = /(\/pagead\/|\/gampad\/|imasdk\.googleapis\.com|doubleclick\.net|googlesyndication\.com|\/vast(\.xml|\.php|\?|\/)|\/vmap(\.xml|\?|\/)|\/vpaid\/|\/preroll|\/midroll|\/postroll|\/adtag|\/ad_tag|\/ad_break|exoclick|exosrv|exdynsrv|realsrv|magsrv|pemsrv|tsyndicate|adsterra|cpmrate|cpmgate|popads\.net|popcash|propellerads|monetag|juicyads|trafficjunky|trafficstars|springserve|spotx|fwmrm\.net|adsco\.re|yomeno\.xyz|vkcdnservice|mnaspm|xlirdr|doublepimp)/i;
                  var EMPTY_VAST = '<?xml version="1.0" encoding="UTF-8"?><VAST version="3.0"/>';

                  if (typeof window.fetch === 'function') {
                    var origFetch = window.fetch;
                    window.fetch = function(input, init) {
                      try {
                        if (!window.__klipzuShieldsActive) return origFetch.apply(window, arguments);
                        var reqUrl = typeof input === 'string' ? input : (input && input.url ? input.url : '');
                        if (reqUrl && AD_NET_RE.test(reqUrl)) {
                          var isXml = /vast|vmap|gampad|xml/i.test(reqUrl);
                          return Promise.resolve(new Response(isXml ? EMPTY_VAST : '{}', {
                            status: 200,
                            headers: { 'Content-Type': isXml ? 'application/xml' : 'application/json' }
                          }));
                        }
                        var p = origFetch.apply(window, arguments);
                        if (isYouTube && reqUrl && reqUrl.indexOf('/youtubei/v1/') !== -1) {
                          return p.then(function(res) {
                            try {
                              var origJson = res.json.bind(res);
                              res.json = function() {
                                return origJson().then(function(data) { return window.__klipzuShieldsActive ? pruneYoutubeAds(data, 0) : data; });
                              };
                            } catch (_) {}
                            return res;
                          });
                        }
                        return p;
                      } catch (_) {
                        return origFetch.apply(window, arguments);
                      }
                    };
                  }

                  if (typeof XMLHttpRequest !== 'undefined' && XMLHttpRequest.prototype) {
                    var origXhrOpen = XMLHttpRequest.prototype.open;
                    var origXhrSend = XMLHttpRequest.prototype.send;
                    XMLHttpRequest.prototype.open = function(method, url) {
                      this.__klUrl = typeof url === 'string' ? url : String(url || '');
                      return origXhrOpen.apply(this, arguments);
                    };
                    XMLHttpRequest.prototype.send = function() {
                      if (window.__klipzuShieldsActive && this.__klUrl && AD_NET_RE.test(this.__klUrl)) {
                        var self = this;
                        var isXml = /vast|vmap|gampad|xml/i.test(this.__klUrl);
                        var body = isXml ? EMPTY_VAST : '{}';
                        try {
                          Object.defineProperty(self, 'readyState', { value: 4, configurable: true });
                          Object.defineProperty(self, 'status', { value: 200, configurable: true });
                          Object.defineProperty(self, 'responseText', { value: body, configurable: true });
                          Object.defineProperty(self, 'response', { value: body, configurable: true });
                        } catch (_) {}
                        setTimeout(function() {
                          try {
                            if (typeof self.dispatchEvent === 'function' && typeof Event === 'function') {
                              self.dispatchEvent(new Event('readystatechange'));
                              self.dispatchEvent(new Event('load'));
                              self.dispatchEvent(new Event('loadend'));
                            } else {
                              if (typeof self.onreadystatechange === 'function') self.onreadystatechange();
                              if (typeof self.onload === 'function') self.onload();
                              if (typeof self.onloadend === 'function') self.onloadend();
                            }
                          } catch (_) {}
                        }, 0);
                        return;
                      }
                      return origXhrSend.apply(this, arguments);
                    };
                  }

                  // 2e. Neutralize tracker sendBeacon calls
                  if (navigator && typeof navigator.sendBeacon === 'function') {
                    var origBeacon = navigator.sendBeacon.bind(navigator);
                    navigator.sendBeacon = function(url, data) {
                      if (window.__klipzuShieldsActive && typeof url === 'string' && (AD_NET_RE.test(url) || /analytics|telemetry|pixel|track|beacon|metrics|collect/i.test(url))) {
                        return true;
                      }
                      return origBeacon(url, data);
                    };
                  }

                  // 2f. Lightweight google.ima surrogate so IMA video players resume content immediately
                  try {
                    if (!window.google) window.google = {};
                    if (!window.google.ima) {
                      var Evt = {
                        Type: {
                          ALL_ADS_COMPLETED: 'allAdsCompleted',
                          CONTENT_RESUME_REQUESTED: 'contentResumeRequested',
                          CONTENT_PAUSE_REQUESTED: 'contentPauseRequested',
                          COMPLETE: 'complete',
                          AD_ERROR: 'adError'
                        }
                      };
                      var FakeManager = function() { this._l = {}; };
                      FakeManager.prototype = {
                        addEventListener: function(t, cb) { (this._l[t] = this._l[t] || []).push(cb); },
                        removeEventListener: noop,
                        init: noop,
                        start: function() {
                          var cbs = (this._l.contentResumeRequested || []).concat(this._l.allAdsCompleted || []);
                          cbs.forEach(function(fn) { try { fn({ type: 'allAdsCompleted' }); } catch (_) {} });
                        },
                        destroy: noop, resize: noop, pause: noop, resume: noop, setVolume: noop, getRemainingTime: function(){ return 0; }
                      };
                      var FakeLoader = function() { this._l = {}; };
                      FakeLoader.prototype = {
                        addEventListener: function(t, cb) { (this._l[t] = this._l[t] || []).push(cb); },
                        requestAds: function() {
                          var self = this;
                          setTimeout(function() {
                            var mgr = new FakeManager();
                            (self._l.adsManagerLoaded || []).forEach(function(fn) {
                              try { fn({ getAdsManager: function() { return mgr; } }); } catch (_) {}
                            });
                            mgr.start();
                          }, 0);
                        },
                        contentComplete: noop, destroy: noop
                      };
                      window.google.ima = {
                        AdDisplayContainer: function() { this.initialize = noop; this.destroy = noop; },
                        AdsLoader: FakeLoader,
                        AdsManagerLoadedEvent: { Type: { ADS_MANAGER_LOADED: 'adsManagerLoaded' } },
                        AdErrorEvent: { Type: { AD_ERROR: 'adError' } },
                        AdEvent: Evt,
                        AdsRequest: function() {},
                        AdsRenderingSettings: function() {},
                        ViewMode: { NORMAL: 'normal', FULLSCREEN: 'fullscreen' },
                        settings: { setVpaidMode: noop, setLocale: noop, setDisableCustomPlaybackForIOS10Plus: noop }
                      };
                    }
                  } catch (_) {}

                  // 2g. Guard window.open against popunders & cross-site ad tabs (synced with AdBlockEngine.OAUTH_ALLOW_HOSTS)
                  if (${if (blockPopups) "true" else "false"} && typeof window.open === 'function') {
                    var origOpen = window.open;
                    var oauthHosts = $oauthArrayLiteral;
                    window.open = function(url, name, specs) {
                      try {
                        if (!window.__klipzuShieldsActive) return origOpen.apply(window, arguments);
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

                // 3. Sweep active in-player video ads (fast, zero reflow) & ad overlays (mutation-driven only)
                var aggressive = ${if (aggressive) "true" else "false"};
                var AD_SRC_RE = /(doubleclick|googlesyndication|imasdk|vast|vmap|vpaid|preroll|midroll|postroll|ad_video|videoad|video_ad|adcreative|ad_creative|exoclick|exosrv|exdynsrv|realsrv|magsrv|pemsrv|tsyndicate|adsterra|cpmrate|cpmgate|popads|juicyads|trafficjunky|trafficstars|springserve|spotx|fwmrm|oad=)/i;

                function sweepVideoAds() {
                  if (!window.__klipzuShieldsActive) return 0;
                  var count = 0;
                  try {
                    // 3a. Click any skip-ad button across YouTube, JWPlayer, FluidPlayer, Video.js, Dailymotion
                    var skipSel = '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, .fluid_ad_skip, .jw-skip, .vjs-skip-ad, button[class*="skip-ad"], button[class*="skipAd"], [class*="ad-skip"]';
                    var skipBtns = document.querySelectorAll(skipSel);
                    for (var b = 0; b < skipBtns.length; b++) {
                      try { skipBtns[b].click(); count++; } catch (_) {}
                    }

                    // 3b. Instantly fast-forward any playing video ad (no getComputedStyle reflows)
                    var adVideos = document.querySelectorAll('video');
                    for (var vIdx = 0; vIdx < adVideos.length; vIdx++) {
                      var vid = adVideos[vIdx];
                      var inAdWrap = vid.closest && vid.closest('.ad-showing, .ad-interrupting, .jw-flag-ads, .vjs-ad-playing, .fluid_ad_playing, .ima-ad-container, .video-ad');
                      var srcStr = (vid.currentSrc || vid.src || '');
                      var isAdSrc = srcStr && AD_SRC_RE.test(srcStr);
                      if (inAdWrap || isAdSrc) {
                        try {
                          vid.muted = true;
                          if (isFinite(vid.duration) && vid.duration > 0 && vid.currentTime < vid.duration - 0.1) {
                            vid.currentTime = vid.duration;
                          }
                          if (isAdSrc && !inAdWrap) {
                            vid.pause();
                            vid.removeAttribute('src');
                            vid.style.setProperty('display', 'none', 'important');
                          }
                          count++;
                        } catch (_) {}
                      }
                    }
                  } catch (_) {}
                  return count;
                }

                function sweepOverlays() {
                  if (!window.__klipzuShieldsActive) return 0;
                  var count = sweepVideoAds();
                  try {
                    // 3c. Remove third-party ad iframes & transparent clickjacking overlays (DOM mutation / initial only)
                    if (aggressive && document.body) {
                      var vw = window.innerWidth || 360;

                      var iframes = document.querySelectorAll('iframe');
                      for (var f = 0; f < iframes.length && f < 40; f++) {
                        var ifr = iframes[f];
                        if (ifr.dataset && ifr.dataset.klShieldChecked) continue;
                        var isrc = ifr.getAttribute('src') || '';
                        if (isrc && AD_SRC_RE.test(isrc)) {
                          ifr.style.setProperty('display', 'none', 'important');
                          ifr.style.setProperty('pointer-events', 'none', 'important');
                          try { ifr.src = 'about:blank'; } catch (_) {}
                          count++;
                        }
                        if (ifr.dataset) ifr.dataset.klShieldChecked = '1';
                      }

                      // Inspect only unchecked high-z-index inline overlays & blank target links (bounded to avoid jank)
                      var nodes = document.querySelectorAll('a[target="_blank"]:not([data-kl-shield-checked]), div[style*="z-index"]:not([data-kl-shield-checked]), iframe[style*="z-index"]:not([data-kl-shield-checked])');
                      for (var i = 0; i < nodes.length && i < 40; i++) {
                        var el = nodes[i];
                        if (el.dataset) el.dataset.klShieldChecked = '1';
                        if (el.querySelector('video, input, form, button[type="submit"]')) continue;
                        var inlinePos = el.style && el.style.position;
                        var inlineZ = el.style && el.style.zIndex ? parseInt(el.style.zIndex, 10) : 0;
                        if (el.tagName !== 'A' && inlineZ < 99 && inlinePos !== 'fixed' && inlinePos !== 'absolute') continue;
                        var cs = window.getComputedStyle(el);
                        if (cs.display === 'none' || cs.visibility === 'hidden') continue;
                        var pos = cs.position;
                        var z = parseInt(cs.zIndex, 10) || 0;
                        if ((pos === 'fixed' || pos === 'absolute') && z >= 99) {
                          var r = el.getBoundingClientRect();
                          var coversArea = r.width >= vw * 0.55 && r.height >= 160;
                          var textLen = (el.textContent || '').trim().length;
                          var bgTransparent = cs.backgroundColor === 'rgba(0, 0, 0, 0)' || cs.backgroundColor === 'transparent' || parseFloat(cs.opacity) < 0.08;
                          var isBlankOverlayLink = el.tagName === 'A' && coversArea && textLen < 8;
                          var isEmptyOverlay = coversArea && z >= 999 && textLen === 0 && bgTransparent && !el.querySelector('img, svg, canvas');
                          if (isBlankOverlayLink || isEmptyOverlay) {
                            el.style.setProperty('display', 'none', 'important');
                            el.style.setProperty('pointer-events', 'none', 'important');
                            count++;
                          }
                        }
                      }
                    }

                    // 3d. Count matched cosmetic-hidden ad slots for Shields UI
                    var matched = document.querySelectorAll('ins.adsbygoogle, [id^="google_ads_iframe"], [id^="div-gpt-ad"], .OUTBRAIN, [id^="taboola-"], amp-ad, ad-slot-renderer, ytm-promoted-sparkles-web-renderer, shreddit-ad-post, .ima-ad-container, .fluid_ad_container');
                    count += matched.length;
                  } catch (_) {}
                  return count;
                }

                var hiddenNow = sweepOverlays();

                if (!window.__klipzuShieldsObserver && typeof MutationObserver !== 'undefined' && document.documentElement) {
                  var timer = null;
                  var obs = new MutationObserver(function() {
                    if (!window.__klipzuShieldsActive || timer) return;
                    timer = setTimeout(function() {
                      timer = null;
                      sweepOverlays();
                    }, 350);
                  });
                  obs.observe(document.documentElement, { childList: true, subtree: true });
                  window.__klipzuShieldsObserver = obs;
                }

                // Video-ad guard: runs at 1500ms ONLY while a <video> is actively playing (zero idle CPU/battery drain!)
                function hasPlayingVideo() {
                  var vids = document.querySelectorAll('video');
                  for (var i = 0; i < vids.length; i++) {
                    if (!vids[i].paused && !vids[i].ended) return true;
                  }
                  return false;
                }
                function startVideoGuard() {
                  if (!window.__klipzuShieldsActive || window.__klipzuVideoGuard) return;
                  window.__klipzuVideoGuard = setInterval(function() {
                    try {
                      if (!window.__klipzuShieldsActive || !hasPlayingVideo()) {
                        clearInterval(window.__klipzuVideoGuard);
                        window.__klipzuVideoGuard = null;
                        return;
                      }
                      sweepVideoAds();
                    } catch (_) {}
                  }, 1500);
                }
                function syncVideoGuard() {
                  if (hasPlayingVideo()) startVideoGuard();
                  else if (window.__klipzuVideoGuard) {
                    clearInterval(window.__klipzuVideoGuard);
                    window.__klipzuVideoGuard = null;
                  }
                }
                if (!window.__klipzuVideoPlayHooks) {
                  window.__klipzuVideoPlayHooks = true;
                  var onPlayEvt = function(e) {
                    if (e && e.target && e.target.tagName === 'VIDEO') {
                      sweepVideoAds();
                      startVideoGuard();
                    }
                  };
                  var onPauseEvt = function(e) {
                    if (e && e.target && e.target.tagName === 'VIDEO') {
                      setTimeout(syncVideoGuard, 150);
                    }
                  };
                  document.addEventListener('play', onPlayEvt, true);
                  document.addEventListener('playing', onPlayEvt, true);
                  document.addEventListener('pause', onPauseEvt, true);
                  document.addEventListener('ended', onPauseEvt, true);
                }
                syncVideoGuard();

                return hiddenNow;
              } catch (e) {
                return 0;
              }
            })();
        """.trimIndent()
    }

    /** Removes injected cosmetic stylesheet & stops observers when the user turns Shields DOWN. */
    const val REMOVE_COSMETIC_JS = """
        (function() {
          try {
            window.__klipzuShieldsActive = false;
            var st = document.getElementById('klipzu-shields-cosmetic');
            if (st && st.parentNode) st.parentNode.removeChild(st);
            if (window.__klipzuShieldsObserver) {
              window.__klipzuShieldsObserver.disconnect();
              window.__klipzuShieldsObserver = null;
            }
            if (window.__klipzuVideoGuard) {
              clearInterval(window.__klipzuVideoGuard);
              window.__klipzuVideoGuard = null;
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
