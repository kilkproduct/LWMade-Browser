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

    private val ORIGIN_RULES = setOf("http://*/*", "https://*/*")

    private const val SCRIPT = """
(function () {
  'use strict';
  try {
    if (window.__lwmadeFpInstalled) { return; }
    window.__lwmadeFpInstalled = true;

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
      if (s.indexOf('fe8') === 0 || s.indexOf('fe9') === 0 || s.indexOf('fea') === 0 || s.indexOf('feb') === 0) { return true; }
      if (s.indexOf('fc') === 0 || s.indexOf('fd') === 0) { return true; }
      return false;
    }
    function hasPrivateAddress(text) {
      if (!text) { return false; }
      var tokens = String(text).split(/[\s]+/);
      for (var i = 0; i < tokens.length; i++) {
        var t = tokens[i];
        if (/^\d{1,3}(\.\d{1,3}){3}$/.test(t) && isPrivateIpv4(t)) { return true; }
        if (t.indexOf(':') >= 2 && /^[0-9a-fA-F:%]+$/.test(t) && isPrivateIpv6(t.split('%')[0])) { return true; }
      }
      return false;
    }
    function filterSdp(sdp) {
      if (typeof sdp !== 'string') { return sdp; }
      var lines = sdp.split('\r\n');
      var kept = [];
      for (var i = 0; i < lines.length; i++) {
        var line = lines[i];
        if (line.indexOf('a=candidate:') === 0 && hasPrivateAddress(line)) { continue; }
        kept.push(line);
      }
      return kept.join('\r\n');
    }
    function filterSessionDescription(desc) {
      if (!desc || typeof desc.sdp !== 'string') { return desc; }
      var filtered = filterSdp(desc.sdp);
      if (filtered === desc.sdp) { return desc; }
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

    var OrigPC = window.RTCPeerConnection || window.webkitRTCPeerConnection;
    if (OrigPC) {
      // Blink dispatches handler attributes through its internal registry,
      // populated by the PROTOTYPE setter; an own-property accessor on the
      // instance does not reliably intercept on real platform objects (the
      // assignment reaches Blink's setter and the raw listener fires). Patch
      // the prototype setter once instead: every assignment is wrapped
      // before Blink stores it.
      try {
        var iceHandlerDesc = Object.getOwnPropertyDescriptor(OrigPC.prototype, 'onicecandidate');
        if (iceHandlerDesc && typeof iceHandlerDesc.set === 'function' && iceHandlerDesc.configurable) {
          var origIceHandlerSet = iceHandlerDesc.set;
          Object.defineProperty(OrigPC.prototype, 'onicecandidate', {
            configurable: true,
            enumerable: iceHandlerDesc.enumerable,
            get: iceHandlerDesc.get,
            set: function (fn) {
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
        }
      } catch (e) {}

      var patchPC = function (pc) {
        // Backstop that does not depend on handler-attribute interception:
        // a capture listener registered at construction (before any page
        // listener can exist) stops propagation of private candidates, so
        // neither addEventListener listeners nor the onicecandidate handler
        // (dispatched after capture listeners at the target) ever see them.
        try {
          var origAddFinal = pc.addEventListener.bind(pc);
          origAddFinal('icecandidate', function (ev) {
            if (!candidateAllowed(ev)) {
              window.__lwmadeFpBlockedIce = (window.__lwmadeFpBlockedIce || 0) + 1;
              try { ev.stopImmediatePropagation(); } catch (e) {}
            }
          }, true);
        } catch (e) {}
        try {
          var origAdd = pc.addEventListener.bind(pc);
          pc.addEventListener = function (type, listener, options) {
            if (type === 'icecandidate' && typeof listener === 'function') {
              var wrapped = function (ev) {
                if (candidateAllowed(ev)) { return listener.apply(this, arguments); }
              };
              return origAdd(type, wrapped, options);
            }
            return origAdd.apply(pc, arguments);
          };
        } catch (e) {}
        try {
          var origSetLocal = pc.setLocalDescription.bind(pc);
          pc.setLocalDescription = function (desc) {
            try {
              if (desc && typeof desc.sdp === 'string') {
                desc = { type: desc.type, sdp: filterSdp(desc.sdp) };
              }
            } catch (e) {}
            return origSetLocal(desc);
          };
        } catch (e) {}
        try {
          var origGetStats = pc.getStats.bind(pc);
          pc.getStats = function () {
            var p = origGetStats.apply(pc, arguments);
            if (p && typeof p.then === 'function') {
              return p.then(function (report) {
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
              });
            }
            return p;
          };
        } catch (e) {}
        try {
          var origCreateOffer = pc.createOffer.bind(pc);
          pc.createOffer = function () {
            var p = origCreateOffer.apply(pc, arguments);
            if (p && typeof p.then === 'function') {
              return p.then(function (d) { return filterSessionDescription(d); });
            }
            return p;
          };
        } catch (e) {}
        try {
          var origCreateAnswer = pc.createAnswer.bind(pc);
          pc.createAnswer = function () {
            var p = origCreateAnswer.apply(pc, arguments);
            if (p && typeof p.then === 'function') {
              return p.then(function (d) { return filterSessionDescription(d); });
            }
            return p;
          };
        } catch (e) {}
        try {
          var ldDescriptor = Object.getOwnPropertyDescriptor(OrigPC.prototype, 'localDescription');
          if (ldDescriptor && typeof ldDescriptor.get === 'function') {
            var origLocalDescriptionGet = ldDescriptor.get;
            Object.defineProperty(pc, 'localDescription', {
              configurable: true,
              enumerable: true,
              get: function () { return filterSessionDescription(origLocalDescriptionGet.call(this)); }
            });
          }
        } catch (e) {}
      };

      var WrappedPC = function (config, constraints) {
        var pc = new OrigPC(config, constraints);
        patchPC(pc);
        return pc;
      };
      WrappedPC.prototype = OrigPC.prototype;
      try {
        Object.keys(OrigPC).forEach(function (k) { WrappedPC[k] = OrigPC[k]; });
        if (OrigPC.generateCertificate) { WrappedPC.generateCertificate = OrigPC.generateCertificate; }
      } catch (e) {}
      WrappedPC.__lwmadeFp = true;
      window.RTCPeerConnection = WrappedPC;
      window.__lwmadeFpRtcPatched = (window.RTCPeerConnection === WrappedPC);
      if (window.webkitRTCPeerConnection) { window.webkitRTCPeerConnection = WrappedPC; }
    }
  } catch (e) { /* never break the page for a privacy patch */ }
})();
"""
}
