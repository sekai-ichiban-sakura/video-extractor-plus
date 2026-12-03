package com.sekai.videosaver

/**
 * 注入到页面的嗅探脚本。
 *
 * 数据来源：
 *  1. hook fetch / XHR —— 读响应头 content-type、content-length、正文里的 #EXTM3U
 *  2. DOM 扫描        —— 读 <video src> / <source src>，并给每个 video 绑定播放事件
 *  3. 播放事件        —— 只有真正播过的，才标记为 played（默认列表只看这个）
 *
 * 两个坑：
 *  - Kotlin 原始字符串里不能出现美元符号，所以不用模板字符串和正则尾锚。
 *  - onPageStarted 注入时文档还没建好，之后 document 可能被替换，
 *    所以 window 上的 hook 只做一次，document 上的监听每次注入都要重绑。
 */
object SnifferScript {

    const val JS = """
(function () {
  function post(obj) {
    try {
      if (window.VS) {
        window.__vsPosted = (window.__vsPosted || 0) + 1;
        window.VS.onMedia(JSON.stringify(obj));
      }
    } catch (e) {}
  }

  function absolute(u) {
    try { return new URL(u, location.href).href; } catch (e) { return u; }
  }

  function kindOf(url, ct) {
    var u = (url || '').toLowerCase();
    var c = (ct || '').toLowerCase();
    if (u.indexOf('.m3u8') >= 0 || c.indexOf('mpegurl') >= 0) return 'hls';
    if (u.indexOf('.mpd') >= 0 || c.indexOf('dash+xml') >= 0) return 'dash';
    if (u.indexOf('.mp4') >= 0 || u.indexOf('.m4v') >= 0 || u.indexOf('.mov') >= 0 || c.indexOf('video/') === 0) return 'mp4';
    if (u.indexOf('.mp3') >= 0 || u.indexOf('.m4a') >= 0 || u.indexOf('.aac') >= 0 || c.indexOf('audio/') === 0) return 'audio';
    return '';
  }

  function posterUrl() {
    try {
      var v = document.querySelector('video');
      if (v && v.poster) return absolute(v.poster);
      var m = document.querySelector('meta[property="og:image"]');
      if (m && m.content) return absolute(m.content);
    } catch (e) {}
    return '';
  }

  function report(url, ct, size, extra) {
    if (!url) return;
    var abs = absolute(String(url));
    if (abs.indexOf('blob:') === 0 || abs.indexOf('data:') === 0) return;
    var k = kindOf(abs, ct);
    if (!k) return;
    var seen = window.__vsSeen || (window.__vsSeen = {});
    if (seen[abs] && !(extra && extra.played)) return;
    seen[abs] = 1;
    if (k === 'hls' || k === 'dash') {
      window.__vsLastStream = { url: abs, kind: k, at: Date.now() };
    }
    var o = { url: abs, kind: k, ct: ct || '', size: size || 0, poster: posterUrl() };
    if (extra) {
      if (extra.played) o.played = 1;
      if (extra.duration) o.duration = extra.duration;
      if (extra.width) o.width = extra.width;
      if (extra.height) o.height = extra.height;
      if (extra.poster) o.poster = extra.poster;
    }
    post(o);
  }

  function onPlay(e) {
    try {
      var v = e.target;
      if (!v || v.tagName !== 'VIDEO') return;
      window.__vsPlayCaptured = (window.__vsPlayCaptured || 0) + 1;
      var src = v.currentSrc || v.src || v.getAttribute('src') || '';
      if (!src) return;
      var dur = 0;
      if (v.duration && isFinite(v.duration)) dur = Math.round(v.duration * 1000);

      // MSE 播放时 src 是 blob:，没有可下载地址。
      // 这时把最近抓到的 m3u8/mpd 当作"正在播的这个"，否则页面上永远出不来条目。
      if (src.indexOf('blob:') === 0) {
        var s = window.__vsLastStream;
        if (s && (Date.now() - s.at) < 120000) {
          report(s.url, s.kind === 'hls' ? 'application/vnd.apple.mpegurl' : '', 0, {
            played: 1,
            duration: dur,
            width: v.videoWidth || 0,
            height: v.videoHeight || 0,
            poster: v.poster ? absolute(v.poster) : ''
          });
        }
        return;
      }

      report(src, 'video/mp4', 0, {
        played: 1,
        duration: dur,
        width: v.videoWidth || 0,
        height: v.videoHeight || 0,
        poster: v.poster ? absolute(v.poster) : ''
      });
    } catch (err) {}
  }

  // 媒体事件不冒泡，必须挂到元素上。
  // 注意：只绑 play / playing —— 曾经绑过 loadedmetadata，
  // 结果页面上所有预加载的 <video> 都被当成"播过"，一次冒出十几个条目。
  function bindVideo(v) {
    if (!v || v.__vsBound) return;
    v.__vsBound = 1;
    v.addEventListener('play', onPlay);
    v.addEventListener('playing', onPlay);
  }

  function scanDom() {
    try {
      var nodes = document.querySelectorAll('video, source');
      for (var i = 0; i < nodes.length; i++) {
        var el = nodes[i];
        var src = el.currentSrc || el.src || el.getAttribute('src') || '';
        if (src) report(src, 'video/mp4', 0);
      }
      var videos = document.querySelectorAll('video');
      for (var j = 0; j < videos.length; j++) bindVideo(videos[j]);
    } catch (e) {}
  }

  if (!window.__vsHooked) {
    window.__vsHooked = true;

    var originalFetch = window.fetch;
    if (originalFetch) {
      window.fetch = function (input, init) {
        var u = (typeof input === 'string') ? input : (input && input.url) || '';
        return originalFetch.apply(this, arguments).then(function (resp) {
          try {
            var ct = resp.headers.get('content-type') || '';
            var len = resp.headers.get('content-length') || '';
            report(u, ct, parseInt(len, 10) || 0);
          } catch (e) {}
          return resp;
        });
      };
    }

    var originalOpen = XMLHttpRequest.prototype.open;
    var originalSend = XMLHttpRequest.prototype.send;

    XMLHttpRequest.prototype.open = function (m, u) {
      this.__vsUrl = u;
      return originalOpen.apply(this, arguments);
    };

    XMLHttpRequest.prototype.send = function () {
      var xhr = this;
      xhr.addEventListener('load', function () {
        try {
          var ct = xhr.getResponseHeader('content-type') || '';
          var len = xhr.getResponseHeader('content-length') || '';
          var n = parseInt(len, 10) || 0;
          var u = xhr.__vsUrl;
          report(u, ct, n);
          if (!kindOf(u, ct)) {
            var body = '';
            try {
              if (!xhr.responseType || xhr.responseType === 'text') {
                body = (xhr.responseText || '').slice(0, 300);
              } else if (xhr.responseType === 'arraybuffer' && xhr.response) {
                body = new TextDecoder('utf-8').decode(new Uint8Array(xhr.response).slice(0, 300));
              }
            } catch (e) {}
            if (body && body.indexOf('#EXTM3U') >= 0) {
              report(u, 'application/vnd.apple.mpegurl', 0);
            }
          }
        } catch (e) {}
      });
      return originalSend.apply(this, arguments);
    };
  }

  if (!document.__vsBound) {
    document.__vsBound = true;
    document.addEventListener('DOMContentLoaded', scanDom);
    window.addEventListener('load', scanDom);
    document.addEventListener('play', onPlay, true);
    document.addEventListener('playing', onPlay, true);
    setInterval(scanDom, 2500);
  }

  scanDom();
})();
"""
}
