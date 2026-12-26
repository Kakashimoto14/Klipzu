package com.klipzu.app.ui.browser

/**
 * Read-only DOM probe (NO @JavascriptInterface):
 * 1. Reads live SPA `location.href`, active `<video>` URLs, resolution (`videoHeight`), duration, & poster
 * 2. Extracts smart active title & author across YouTube Shorts/Watch SPAs, Facebook, TikTok, and generic sites
 * 3. Resolves best thumbnail (`poster`, YouTube `videoDetails`, `og:image`, `twitter:image`, or live `<video>` frame)
 * 4. On Facebook pages, extracts embedded `browser_native_*` / `playable_url*` / `dash_manifest` scripts
 */
internal val DOM_PROBE_JS: String = buildDomProbeJs(captureFrame = false)

internal fun buildDomProbeJs(captureFrame: Boolean = false): String = """
    (function() {
      try {
        var href = location.href || null;
        var urls = [];
        var poster = null;
        var duration = null;
        var videoHeight = 0;
        var hasVideoEl = false;
        var activeVid = null;
        var vids = document.querySelectorAll('video');
        for (var i = 0; i < vids.length; i++) {
          var v = vids[i];
          var rect = v.getBoundingClientRect ? v.getBoundingClientRect() : { width: 0, height: 0, top: 0 };
          var visible = rect.width > 80 && rect.height > 80 && rect.bottom > 0 && rect.top < (window.innerHeight || 900);
          if (v.videoWidth > 120 || v.readyState >= 1 || v.currentSrc || v.src) hasVideoEl = true;
          if ((!v.paused && visible) || (!activeVid && visible && (v.readyState >= 1 || v.videoHeight > 0))) {
            activeVid = v;
          }
          if (v.videoHeight > videoHeight) videoHeight = v.videoHeight;
          if (!poster && v.poster && v.poster.indexOf('http') === 0) poster = v.poster;
          if (!duration && v.duration && isFinite(v.duration) && v.duration > 0) duration = v.duration;
          if (v.currentSrc && v.currentSrc.indexOf('http') === 0) urls.push(v.currentSrc);
          if (v.src && v.src.indexOf('http') === 0) urls.push(v.src);
          var srcs = v.querySelectorAll('source');
          for (var j = 0; j < srcs.length; j++) {
            if (srcs[j].src && srcs[j].src.indexOf('http') === 0) urls.push(srcs[j].src);
          }
        }
        if (activeVid) {
          if (activeVid.duration && isFinite(activeVid.duration) && activeVid.duration > 0) duration = activeVid.duration;
          if (activeVid.videoHeight > 0) videoHeight = activeVid.videoHeight;
          if (activeVid.poster && activeVid.poster.indexOf('http') === 0) poster = activeVid.poster;
        }

        var canon = null;
        var linkEl = document.querySelector('link[rel="canonical"]');
        if (linkEl && linkEl.href) canon = linkEl.href;
        if (!canon) {
          var og = document.querySelector('meta[property="og:url"]');
          if (og && og.content) canon = og.content;
        }

        function firstText(sels) {
          for (var k = 0; k < sels.length; k++) {
            var el = document.querySelector(sels[k]);
            if (el) {
              var t = (el.textContent || el.getAttribute('content') || '').replace(/\s+/g, ' ').trim();
              if (t.length >= 2) return t;
            }
          }
          return null;
        }

        var activeTitle = null;
        var author = null;
        var ytThumb = null;
        var host = (location.hostname || '').toLowerCase();

        if (host.indexOf('youtube.com') !== -1) {
          // YouTube Shorts & Watch mobile SPA live DOM title & channel
          activeTitle = firstText([
            'ytm-reel-video-renderer[is-active] yt-shorts-video-title-view-model',
            'ytm-reel-video-renderer[is-active] h2.reel-player-header-title',
            'ytm-reel-video-renderer[is-active] .ytShortsVideoTitleViewModelShortsVideoTitle',
            'ytm-reel-video-renderer[is-active] .reel-player-header-title',
            'yt-shorts-video-title-view-model',
            '.ytShortsVideoTitleViewModelShortsVideoTitle',
            'h2.reel-player-header-title',
            '.slim-video-information-title .yt-core-attributed-string',
            '.slim-video-information-title',
            'h2.slim-video-information-title',
            'h1.ytd-watch-metadata'
          ]);
          author = firstText([
            'ytm-reel-video-renderer[is-active] .ytReelChannelBarViewModelChannelName',
            '.ytReelChannelBarViewModelChannelName',
            '.slim-owner-channel-name',
            'ytm-reel-player-header-renderer a'
          ]);
          try {
            var vd = window.ytInitialPlayerResponse && window.ytInitialPlayerResponse.videoDetails;
            if (vd) {
              var idInHref = (href || '').match(/(?:shorts\/|[?&]v=)([A-Za-z0-9_-]{11})/);
              if (!idInHref || vd.videoId === idInHref[1]) {
                if (!activeTitle && vd.title) activeTitle = vd.title;
                if (!author && vd.author) author = vd.author;
                var thumbs = vd.thumbnail && vd.thumbnail.thumbnails;
                if (thumbs && thumbs.length > 0) ytThumb = thumbs[thumbs.length - 1].url;
              }
            }
          } catch (_) {}
        }

        var ogTitle = firstText(['meta[property="og:title"]', 'meta[name="twitter:title"]']);
        var h1Title = firstText(['h1', 'article h2', '[data-testid*="title"]']);
        var ogImg = firstText(['meta[property="og:image"]', 'meta[name="twitter:image"]', 'meta[property="og:image:secure_url"]']);

        var bestThumb = poster || ytThumb || ogImg || null;
        var frameData = null;
        // Fallback live frame snapshot ONLY when Download is explicitly tapped and no HTTP thumbnail exists
        if (${if (captureFrame) "true" else "false"} && !bestThumb && host.indexOf('youtube.com') === -1 && activeVid && activeVid.videoWidth > 60 && activeVid.videoHeight > 60) {
          try {
            var cv = document.createElement('canvas');
            var w = 320;
            var h = Math.max(120, Math.round(w * (activeVid.videoHeight / activeVid.videoWidth)));
            cv.width = w;
            cv.height = h;
            cv.getContext('2d').drawImage(activeVid, 0, 0, w, h);
            frameData = cv.toDataURL('image/jpeg', 0.65);
          } catch (_) {}
        }

        var fbChunks = [];
        if (host.indexOf('facebook.com') !== -1) {
          var scripts = document.querySelectorAll('script');
          for (var s = 0; s < scripts.length; s++) {
            var txt = scripts[s].textContent || '';
            if (txt.length > 50 && txt.length < 350000 &&
               (txt.indexOf('browser_native_hd_url') !== -1 ||
                txt.indexOf('browser_native_sd_url') !== -1 ||
                txt.indexOf('playable_url') !== -1 ||
                txt.indexOf('progressive_url') !== -1 ||
                txt.indexOf('dash_manifest') !== -1)) {
              fbChunks.push(txt);
              if (fbChunks.length >= 4) break;
            }
          }
        }
        return JSON.stringify({
          href: href,
          canonical: canon,
          activeTitle: activeTitle,
          ogTitle: ogTitle,
          h1Title: h1Title,
          docTitle: document.title || null,
          author: author,
          thumbnail: bestThumb,
          frameData: frameData,
          duration: duration,
          videoHeight: videoHeight,
          hasVideoEl: hasVideoEl,
          videos: urls,
          fbHtml: fbChunks.join('\n')
        });
      } catch (e) {
        return JSON.stringify({ href: location.href || null, canonical: null, videos: [], hasVideoEl: false, fbHtml: '' });
      }
    })();
""".trimIndent()
