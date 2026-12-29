package com.lwmade.browser.browser

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.lwmade.browser.privacy.PrivacyConfig

/**
 * Document-start fingerprinting resistance for tab WebViews.
 *
 * Android System WebView exposes no native canvas/WebGL/WebRTC privacy
 * switches, so the protections below are JavaScript-level and therefore
 * PARTIAL (see `FingerprintPolicy`): a determined site can detect that
 * prototype methods were wrapped. What this does achieve:
 *
 * - Canvas/WebGL readbacks (`getImageData`, `toDataURL`, `toBlob`,
 *   `readPixels`) get a deterministic ±1-per-channel perturbation seeded by
 *   the page origin and pixel position. The same site always sees the same
 *   altered readout (no per-load jitter that would make each visit more
 *   unique), while different sites see different results. Displayed pixels
 *   are never modified, only readbacks.
 * - WebRTC private-address ICE candidates (host candidates carrying
 *   RFC1918/link-local/ULA addresses) are dropped from `icecandidate`
 *   events, from `createOffer()`/`createAnswer()` SDP, from the
 *   `localDescription` SDP a page reads back (gathering appends fresh
 *   candidates there even when the initial SDP was filtered), and
 *   redacted from `getStats()`. Public (srflx)
 *   and relay candidates pass through, so calls still work; a site can
 *   still learn the public IP during a call, which no browser-side setting
 *   can prevent without a relay.
 *
 * Registration happens once per WebView at creation (androidx.webkit
 * 1.12.1 has no document-start removal API) and is embedded with the
 * toggle state at that moment: toggling fingerprint defenses applies to
 * newly created WebViews (new tabs / after restart).
 */
object FingerprintShield {

    fun registerIfEnabled(webView: WebView, config: PrivacyConfig) {
        if (!config.fingerprintProtectionEnabled) return
        try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                SCRIPT,
                ORIGIN_RULES,
            )
        } catch (t: Throwable) {
            // Best-effort defense in depth: never break page loading for it.
        }
    }

    /**
     * Runs the shield in the page's main world. Document-start scripts
     * execute in a world whose window expandos and RTCPeerConnection are
     * not the page's (canvas prototype patches are visible to the page,
     * but window.__lwmadeFp* markers and RTCPeerConnection are not — see
     * instrumented run 52382756881: installed=false, stage empty, while
     * canvas farbling worked). The WebRTC defenses therefore must also be
     * installed from the main world at page start.
     */
    fun injectNow(webView: WebView, config: PrivacyConfig) {
        if (!config.fingerprintProtectionEnabled) return
        try {
            webView.evaluateJavascript(SCRIPT, null)
        } catch (t: Throwable) {
            // Best-effort defense in depth: never break page loading for it.
        }
    }

    private val ORIGIN_RULES = setOf("http://*/*", "https://*/*")

    private const val SCRIPT = """
(function () {
  'use strict';
  try {
    window.__lwmadeFpStage = 'enter';
    if (window.__lwmadeFpInstalled) { return; }
    window.__lwmadeFpInstalled = true;
    window.__lwmadeFpStage = 'installed';

    var origin = '';
    try { origin = window.location.origin || window.location.href || ''; } catch (e) {}

    function seedFromString(s) {
      var h = 2166136261;
      for (var i = 0; i < s.length; i++) {
        h ^= s.charCodeAt(i);
        h = Math.imul(h, 16777619);
      }
      return h >>> 0;
    }
    var seed = seedFromString(origin);

    function noiseAt(x, y, c) {
      var h = seed ^ Math.imul(x | 0, 374761393) ^ Math.imul(y | 0, 668265263) ^ Math.imul(c + 1, 2246822519);
      h = Math.imul(h ^ (h >>> 13), 1274126177);
      return ((h ^ (h >>> 16)) % 3) - 1;
    }
    function farbleData(data, width, height, x0, y0, channels) {
      for (var y = 0; y < height; y++) {
        for (var x = 0; x < width; x++) {
          var idx = (y * width + x) * channels;
          for (var c = 0; c < 3 && c < channels; c++) {
            var v = data[idx + c] + noiseAt(x0 + x, y0 + y, c);
            data[idx + c] = v < 0 ? 0 : (v > 255 ? 255 : v);
          }
        }
      }
    }

    try {
    // ---- Canvas 2D readbacks ---------------------------------------------
    if (window.CanvasRenderingContext2D && CanvasRenderingContext2D.prototype.getImageData) {
      var origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
      CanvasRenderingContext2D.prototype.getImageData = function (x, y, w, h) {
        var img = origGetImageData.apply(this, arguments);
        try { farbleData(img.data, img.width, img.height, Math.floor(x), Math.floor(y), 4); } catch (e) {}
        return img;
      };

      var copyFarble = function (canvas) {
        var copy = document.createElement('canvas');
        copy.width = canvas.width; copy.height = canvas.height;
        var ctx = copy.getContext('2d');
        if (!ctx) { return null; }
        ctx.drawImage(canvas, 0, 0);
        var img = origGetImageData.call(ctx, 0, 0, canvas.width, canvas.height);
        farbleData(img.data, img.width, img.height, 0, 0, 4);
        ctx.putImageData(img, 0, 0);
        return copy;
      };

      if (window.HTMLCanvasElement) {
        var origToDataURL = HTMLCanvasElement.prototype.toDataURL;
        if (origToDataURL) {
          HTMLCanvasElement.prototype.toDataURL = function (type, quality) {
            try {
              var copy = copyFarble(this);
              if (copy) { return origToDataURL.call(copy, type, quality); }
            } catch (e) {}
            return origToDataURL.apply(this, arguments);
          };
        }
        var origToBlob = HTMLCanvasElement.prototype.toBlob;
        if (origToBlob) {
          HTMLCanvasElement.prototype.toBlob = function (cb, type, quality) {
            try {
              var copy2 = copyFarble(this);
              if (copy2) { return origToBlob.call(copy2, cb, type, quality); }
            } catch (e) {}
            return origToBlob.apply(this, arguments);
          };
        }
      }
    }

    } catch (e) { window.__lwmadeFpErrCanvas = String(e && e.message || e); }
    try {
    // ---- WebGL readPixels --------------------------------------------------
    function patchReadPixels(proto) {
      try {
        if (!proto || !proto.readPixels || proto.__lwmadeFpPatched) { return; }
        proto.__lwmadeFpPatched = true;
        var origReadPixels = proto.readPixels;
        proto.readPixels = function (x, y, w, h, format, type, pixels) {
          var result = origReadPixels.apply(this, arguments);
          try {
            if (pixels && pixels.BYTES_PER_ELEMENT === 1 && pixels.length >= 3 && w > 0 && h > 0) {
              var bpp = pixels.length / (w * h);
              if (bpp >= 3 && Math.floor(bpp) === bpp) {
                var pxPerRow = w;
                for (var i = 0; i < pixels.length; i++) {
                  var c = i % bpp;
                  if (c >= 3) { continue; }
                  var p = Math.floor(i / bpp);
                  var px = x + (p % pxPerRow);
                  var py = y + Math.floor(p / pxPerRow);
                  var v = pixels[i] + noiseAt(px, py, c);
                  pixels[i] = v < 0 ? 0 : (v > 255 ? 255 : v);
                }
              }
            }
          } catch (e) {}
          return result;
        };
      } catch (e) {}
    }
    if (window.WebGLRenderingContext) { patchReadPixels(WebGLRenderingContext.prototype); }
    if (window.WebGL2RenderingContext) { patchReadPixels(WebGL2RenderingContext.prototype); }

    } catch (e) { window.__lwmadeFpErrWebgl = String(e && e.message || e); }
    window.__lwmadeFpStage = 'postWebgl';
    // ---- WebRTC private-address filtering ----------------------------------
    function isPrivateIpv4(ip) {
      var p = ip.split('.');
      if (p.length !== 4) { return false; }
      var a = parseInt(p[0], 10), b = parseInt(p[1], 10);
      if (a === 10) { return true; }
      if (a === 192 && b === 168) { return true; }
      if (a === 172 && b >= 16 && b <= 31) { return true; }
      if (a === 169 && b === 254) { return true; }
      if (a === 100 && b >= 64 && b <= 127) { return true; }
      return false;
    }
    function isPrivateIpv6(ip) {
      var s = ip.toLowerCase();
      if (s === '::1' || s === '::') { return true; }
      var zone = s.indexOf('%');
      if (zone !== -1) { s = s.slice(0, zone); }
      if (s.indexOf('.') !== -1) {
        // IPv4-embedded form (::ffff:a.b.c.d): decide on the embedded v4.
        var tail = s.slice(s.lastIndexOf(':') + 1);
        if (/^\d{1,3}(\.\d{1,3}){3}$/.test(tail)) { return isPrivateIpv4(tail); }
        return false;
      }
      var first = s.split(':')[0];
      if (first === '') { first = s.split(':')[1] || '0'; }
      var h = parseInt(first, 16);
      if (isNaN(h)) { return false; }
      if ((h & 0xffc0) === 0xfe80) { return true; } // fe80::/10 link-local
      if ((h & 0xffc0) === 0xfec0) { return true; } // fec0::/10 site-local (some stacks emit it)
      if ((h & 0xfe00) === 0xfc00) { return true; } // fc00::/7 unique-local
      return false;
    }
    function hasPrivateAddress(text) {
      if (!text) { return false; }
      var tokens = String(text).split(/[\s]+/);
      for (var i = 0; i < tokens.length; i++) {
        var t = tokens[i];
        if (/^\d{1,3}(\.\d{1,3}){3}$/.test(t) && isPrivateIpv4(t)) { return true; }
        if (t.indexOf(':') !== -1 && t.indexOf('.') !== -1 && isPrivateIpv6(t)) { return true; }
        if (t.indexOf(':') >= 2 && /^[0-9a-fA-F:%]+$/.test(t) && isPrivateIpv6(t.split('%')[0])) { return true; }
      }
      return false;
    }
    function filterSdp(sdp) {
      if (typeof sdp !== 'string') { return sdp; }
      var lines = sdp.split(/\r?\n/);
      var kept = [];
      for (var i = 0; i < lines.length; i++) {
        var line = lines[i];
        if (line.indexOf('a=candidate:') === 0 && hasPrivateAddress(line)) { continue; }
        // Kept lines must not carry a private address token either
        // (e.g. an origin line): scrub the token, keep the line.
        kept.push(line.replace(/(^|\s)(\d{1,3}(?:\.\d{1,3}){3})(\s|$)/g, function (m, pre, ip, post) {
          return isPrivateIpv4(ip) ? pre + '0.0.0.0' + post : m;
        }));
      }
      return kept.join('\r\n');
    }
    function filterSessionDescription(desc) {
      if (!desc || typeof desc.sdp !== 'string') { return desc; }
      var filtered = filterSdp(desc.sdp);
      if (filtered === desc.sdp) { return desc; }
      window.__lwmadeFpLdFiltered = (window.__lwmadeFpLdFiltered || 0) + 1;
      try {
        if (typeof window.RTCSessionDescription === 'function') {
          return new window.RTCSessionDescription({ type: desc.type, sdp: filtered });
        }
      } catch (e) {}
      return {
        type: desc.type,
        sdp: filtered,
        toJSON: function () { return { type: this.type, sdp: this.sdp }; }
      };
    }
    function candidateAllowed(ev) {
      try {
        var c = ev && ev.candidate;
        if (c && c.candidate && hasPrivateAddress(c.candidate)) { return false; }
      } catch (e) {}
      return true;
    }

    var installRtcShield = function () {
      window.__lwmadeFpStage = 'fnEntry';
      if (window.__lwmadeFpRtcPatched) { return; }
      window.__lwmadeFpStage = 'postGuard';
      try {
        window.__lwmadeFpRtcSeen = typeof window.RTCPeerConnection;
    var OrigPC = window.RTCPeerConnection || window.webkitRTCPeerConnection;
    if (OrigPC) {
      // NOTE: replacing window.RTCPeerConnection does not reliably stick in
      // Blink (the assignment can fail silently against the WebIDL global),
      // and per-instance interception alone proved insufficient. The
      // defenses below therefore live on RTCPeerConnection.prototype —
      // patchable regardless of constructor replacement — plus a capture
      // interceptor ensured lazily at first use, plus RTCIceCandidate
      // address sanitization as the last-resort layer.
      var RTCProto = OrigPC.prototype;
      var origAddEventListener = RTCProto.addEventListener;

      function ensureIceInterceptor(pc) {
        try {
          installInstanceLd(pc);
          if (!pc || pc.__lwmadeFpIceGuard) { return; }
          pc.__lwmadeFpIceGuard = true;
          if (typeof origAddEventListener === 'function') {
            origAddEventListener.call(pc, 'icecandidate', function (ev) {
              if (!candidateAllowed(ev)) {
                window.__lwmadeFpBlockedIce = (window.__lwmadeFpBlockedIce || 0) + 1;
                try { ev.stopImmediatePropagation(); } catch (e) {}
              }
            }, true);
          }
        } catch (e) {}
      }

      function redactStatsReport(report) {
        try {
          var out = new Map();
          report.forEach(function (value, key) {
            var entry = value;
            try {
              var ip = value && (value.ipAddress || value.address);
              if (ip && hasPrivateAddress(String(ip))) {
                var copy = Object.assign({}, value);
                if ('ipAddress' in copy) { copy.ipAddress = ''; }
                if ('address' in copy) { copy.address = ''; }
                if ('ipAddress' in copy || 'address' in copy) { entry = copy; }
              }
            } catch (e) {}
            out.set(key, entry);
          });
          return out;
        } catch (e) { return report; }
      }

      function sanitizeCandidateString(s) {
        return String(s).split(/(\s+)/).map(function (tok) {
          if (/^\d{1,3}(\.\d{1,3}){3}$/.test(tok) && isPrivateIpv4(tok)) { return '0.0.0.0'; }
          if (tok.indexOf(':') >= 2 && /^[0-9a-fA-F:%]+$/.test(tok) && isPrivateIpv6(tok.split('%')[0])) { return '0:0:0:0:0:0:0:0'; }
          return tok;
        }).join('');
      }

      function wrapProtoMethod(name, makeWrapper) {
        try {
          var orig = RTCProto[name];
          if (typeof orig !== 'function' || orig.__lwmadeFpWrapped) { return false; }
          var wrapped = makeWrapper(orig);
          wrapped.__lwmadeFpWrapped = true;
          RTCProto[name] = wrapped;
          return true;
        } catch (e) { return false; }
      }

      var protoPatched = false;

      if (wrapProtoMethod('createOffer', function (orig) {
        return function () {
          ensureIceInterceptor(this);
          var p = orig.apply(this, arguments);
          if (p && typeof p.then === 'function') {
            return p.then(function (d) { return filterSessionDescription(d); });
          }
          return p;
        };
      })) { protoPatched = true; }

      if (wrapProtoMethod('createAnswer', function (orig) {
        return function () {
          ensureIceInterceptor(this);
          var p = orig.apply(this, arguments);
          if (p && typeof p.then === 'function') {
            return p.then(function (d) { return filterSessionDescription(d); });
          }
          return p;
        };
      })) { protoPatched = true; }

      if (wrapProtoMethod('setLocalDescription', function (orig) {
        return function (desc) {
          ensureIceInterceptor(this);
          var args = Array.prototype.slice.call(arguments);
          try {
            if (desc && typeof desc.sdp === 'string') {
              var filtered = filterSdp(desc.sdp);
              if (filtered !== desc.sdp) { args[0] = { type: desc.type, sdp: filtered }; }
            }
          } catch (e) {}
          return orig.apply(this, args);
        };
      })) { protoPatched = true; }

      if (wrapProtoMethod('addEventListener', function (orig) {
        return function (type, listener, options) {
          if (type === 'icecandidate' && typeof listener === 'function') {
            ensureIceInterceptor(this);
            var userListener = listener;
            var wrappedListener = function (ev) {
              if (candidateAllowed(ev)) { return userListener.apply(this, arguments); }
            };
            return orig.call(this, type, wrappedListener, options);
          }
          return orig.apply(this, arguments);
        };
      })) { protoPatched = true; }

      if (wrapProtoMethod('getStats', function (orig) {
        return function () {
          var p = orig.apply(this, arguments);
          if (p && typeof p.then === 'function') {
            return p.then(function (report) { return redactStatsReport(report); });
          }
          return p;
        };
      })) { protoPatched = true; }

      // Handler-attribute setter patch (best effort; the capture
      // interceptor above is the reliable backstop).
      try {
        var iceHandlerDesc = Object.getOwnPropertyDescriptor(RTCProto, 'onicecandidate');
        if (iceHandlerDesc && typeof iceHandlerDesc.set === 'function' && iceHandlerDesc.configurable) {
          var origIceHandlerSet = iceHandlerDesc.set;
          Object.defineProperty(RTCProto, 'onicecandidate', {
            configurable: true,
            enumerable: iceHandlerDesc.enumerable,
            get: iceHandlerDesc.get,
            set: function (fn) {
              ensureIceInterceptor(this);
              if (typeof fn !== 'function' || fn.__lwmadeFpWrapped) {
                return origIceHandlerSet.call(this, fn);
              }
              var userFn = fn;
              var wrappedHandler = function (ev) {
                if (candidateAllowed(ev)) { return userFn.apply(this, arguments); }
              };
              wrappedHandler.__lwmadeFpWrapped = true;
              return origIceHandlerSet.call(this, wrappedHandler);
            }
          });
          protoPatched = true;
        }
      } catch (e) {}

      // localDescription getter filter. Blink WebIDL prototype accessors
      // are non-configurable, so replacing the prototype getter often
      // fails; a per-instance own accessor (installInstanceLd, called
      // from ensureIceInterceptor on every construction/use path) is
      // the layer that reliably shadows it. Gathering appends fresh
      // candidates to the SDP a page reads back, so filtering must
      // happen on read.
      var origLdGet = null;
      function installInstanceLd(pc) {
        try {
          if (!pc || !origLdGet) { return; }
          Object.defineProperty(pc, 'localDescription', {
            configurable: true,
            enumerable: true,
            get: function () { return filterSessionDescription(origLdGet.call(this)); }
          });
          window.__lwmadeFpLdPatched = window.__lwmadeFpLdPatched || 'inst';
        } catch (e) {}
      }
      try {
        var ldDesc = Object.getOwnPropertyDescriptor(RTCProto, 'localDescription');
        if (ldDesc && typeof ldDesc.get === 'function') {
          origLdGet = ldDesc.get;
        }
        if (ldDesc && typeof ldDesc.get === 'function' && ldDesc.configurable) {
          Object.defineProperty(RTCProto, 'localDescription', {
            configurable: true,
            enumerable: ldDesc.enumerable,
            get: function () { return filterSessionDescription(origLdGet.call(this)); }
          });
          window.__lwmadeFpLdPatched = 'proto';
          protoPatched = true;
        }
      } catch (e) {}

      // Last-resort sanitization at the RTCIceCandidate level: even if a
      // private-candidate event reaches the page, the address strings it
      // can read out are scrubbed.
      try {
        var IceProto = window.RTCIceCandidate && RTCIceCandidate.prototype;
        if (IceProto) {
          ['candidate', 'address', 'relatedAddress'].forEach(function (attr) {
            try {
              var d = Object.getOwnPropertyDescriptor(IceProto, attr);
              if (!d || typeof d.get !== 'function' || !d.configurable) { return; }
              var origGet = d.get;
              Object.defineProperty(IceProto, attr, {
                configurable: true,
                enumerable: d.enumerable,
                get: function () {
                  var v = origGet.call(this);
                  if (typeof v !== 'string' || !hasPrivateAddress(v)) { return v; }
                  window.__lwmadeFpSanitizedIce = (window.__lwmadeFpSanitizedIce || 0) + 1;
                  return attr === 'candidate' ? sanitizeCandidateString(v) : '';
                }
              });
            } catch (e) {}
          });
        }
      } catch (e) {}

      var patchPC = function (pc) {
        ensureIceInterceptor(pc);
      };

      var WrappedPC = function (config, constraints) {
        var pc = new OrigPC(config, constraints);
        patchPC(pc);
        return pc;
      };
      WrappedPC.prototype = RTCProto;
      try {
        Object.keys(OrigPC).forEach(function (k) { WrappedPC[k] = OrigPC[k]; });
        if (OrigPC.generateCertificate) { WrappedPC.generateCertificate = OrigPC.generateCertificate; }
      } catch (e) {}
      WrappedPC.__lwmadeFp = true;
      var replaced = false;
      try {
        Object.defineProperty(window, 'RTCPeerConnection', {
          configurable: true, enumerable: true, writable: true, value: WrappedPC
        });
        replaced = (window.RTCPeerConnection === WrappedPC);
      } catch (e) {}
      if (!replaced) {
        try {
          window.RTCPeerConnection = WrappedPC;
          replaced = (window.RTCPeerConnection === WrappedPC);
        } catch (e) {}
      }
      try {
        if (window.webkitRTCPeerConnection) { window.webkitRTCPeerConnection = WrappedPC; }
      } catch (e) {}
      window.__lwmadeFpRtcPatched = replaced || protoPatched;
    }
      } catch (e) { window.__lwmadeFpErrRtc = String(e && e.message || e); }
    };
    installRtcShield();
    try { if (!window.__lwmadeFpRtcPatched && window.addEventListener) { window.addEventListener('load', installRtcShield); } } catch (e) {}

  } catch (e) { try { window.__lwmadeFpErrOuter = String(e && e.message || e); } catch (e2) {} /* never break the page for a privacy patch */ }
})();
"""
}
