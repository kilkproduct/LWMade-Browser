(function () {
  'use strict';
  try {
    window.__lwmadeFpStage = 'enter';
    if (window.__lwmadeFpInstalled) { return; }
    window.__lwmadeFpInstalled = true;
    window.__lwmadeFpStage = 'installed';

    // Farbling key = (process session key, first-party site). The session key
    // is generated once per app process by FingerprintShield.kt, so values stay
    // stable across reloads and tabs while the app runs but change after a
    // restart: a site cannot correlate a device across browser sessions.
    // The site is the registrable domain (eTLD+1) of the TOP-LEVEL page when it
    // is readable, so third-party frames embedded on different sites do not
    // share one farbling key. A cross-origin frame cannot read the top page,
    // so it falls back to its own host (documented limitation).
    var SESSION = (typeof window.__lwmadeFpSession === 'string') ? window.__lwmadeFpSession : 'unset';

    var TWO_LEVEL_SUFFIXES = ['co', 'com', 'org', 'net', 'gov', 'edu', 'ac'];
    function registrableDomain(host) {
      if (!host || /^[0-9.]+$/.test(host) || host.indexOf(':') !== -1) { return host || ''; }
      var parts = host.split('.');
      if (parts.length <= 2) { return host; }
      var n = parts.length;
      if (parts[n - 1].length === 2 && TWO_LEVEL_SUFFIXES.indexOf(parts[n - 2]) !== -1 && n >= 3) {
        return parts.slice(n - 3).join('.');
      }
      return parts.slice(n - 2).join('.');
    }
    function siteHost() {
      try {
        var top = window.top;
        if (top && top !== window && top.location && top.location.hostname) {
          return top.location.hostname;
        }
      } catch (e) { /* cross-origin top: use own host */ }
      try { return window.location.hostname || ''; } catch (e) { return ''; }
    }
    var SITE = registrableDomain(siteHost());

    function seedFromString(s) {
      var h = 2166136261;
      for (var i = 0; i < s.length; i++) {
        h ^= s.charCodeAt(i);
        h = Math.imul(h, 16777619);
      }
      return h >>> 0;
    }
    var seed = seedFromString(SESSION + '|' + SITE);
    // Shared mixer for the non-pixel surfaces (audio, font metrics).
    function mix(a, b) {
      var h = seed ^ Math.imul(a | 0, 374761393) ^ Math.imul(b | 0, 668265263);
      h = Math.imul(h ^ (h >>> 13), 1274126177);
      return ((h ^ (h >>> 16)) >>> 0) / 4294967296;
    }

    function noiseAt(x, y, c) {
      var h = seed ^ Math.imul(x | 0, 374761393) ^ Math.imul(y | 0, 668265263) ^ Math.imul(c + 1, 2246822519);
      h = Math.imul(h ^ (h >>> 13), 1274126177);
      // Unsigned before the modulus: a signed XOR result makes % return -2..2,
      // which skewed the readback noise to -3..+1.
      return ((h ^ (h >>> 16)) >>> 0) % 3 - 1;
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
    // ---- Surfaces added in the Brave-style farbling pass --------------------
    // Each block is wrapped separately: one missing API never disables another.

    // AudioContext: non-silent samples get a ~1e-7 perturbation (below audible
    // and below float32 resolution near 1.0 for most samples). Silence stays
    // silent. Each buffer channel is perturbed once, so repeated reads agree.
    try {
      var farbledArrays = (typeof WeakSet === 'function') ? new WeakSet() : null;
      if (window.AudioBuffer && AudioBuffer.prototype.getChannelData && farbledArrays) {
        var origGetChannelData = AudioBuffer.prototype.getChannelData;
        AudioBuffer.prototype.getChannelData = function (channel) {
          var arr = origGetChannelData.apply(this, arguments);
          try {
            if (arr && !farbledArrays.has(arr)) {
              farbledArrays.add(arr);
              for (var i = 0; i < arr.length; i++) {
                if (arr[i] !== 0) {
                  arr[i] = arr[i] + (mix(i, channel | 0) - 0.5) * 2e-7;
                }
              }
              countMarker('__lwmadeFpAudio');
            }
          } catch (e) {}
          return arr;
        };
      }
      var analyserProto = window.AnalyserNode && AnalyserNode.prototype;
      if (analyserProto && analyserProto.getFloatFrequencyData) {
        var origFreq = analyserProto.getFloatFrequencyData;
        analyserProto.getFloatFrequencyData = function (arr) {
          origFreq.apply(this, arguments);
          try {
            for (var i = 0; i < arr.length; i++) {
              if (isFinite(arr[i])) { arr[i] = arr[i] + (mix(i, 7) - 0.5) * 1e-4; }
            }
          } catch (e) {}
        };
      }
    } catch (e) { window.__lwmadeFpErrAudio = String(e && e.message || e); }

    // Font measurement: TextMetrics.width gets a sub-0.001px per-site offset.
    // Visually invisible, but it breaks exact width matching used to detect
    // installed fonts. Stable per (session, site, text).
    try {
      if (window.CanvasRenderingContext2D && CanvasRenderingContext2D.prototype.measureText) {
        var origMeasure = CanvasRenderingContext2D.prototype.measureText;
        CanvasRenderingContext2D.prototype.measureText = function (text) {
          var m = origMeasure.apply(this, arguments);
          try {
            var t = String(text);
            var off = (mix(seedFromString(t), t.length) - 0.5) * 0.001;
            Object.defineProperty(m, 'width', { value: m.width + off, configurable: true });
          } catch (e) {}
          return m;
        };
      }
    } catch (e) { window.__lwmadeFpErrText = String(e && e.message || e); }

    // Navigator hardware: bucket to coarse values that most sites handle the
    // same way. Values already at or below the bucket are unchanged.
    function floorPow2(n) {
      var p = 1;
      while (p * 2 <= n) { p *= 2; }
      return p;
    }
    function floorBucket(n, buckets) {
      var out = buckets[0];
      for (var i = 0; i < buckets.length; i++) { if (buckets[i] <= n) { out = buckets[i]; } }
      return out;
    }
    try {
      var NavProto = window.Navigator && Navigator.prototype;
      if (NavProto) {
        var hcDesc = findDescriptor(NavProto, 'hardwareConcurrency');
        if (hcDesc && typeof hcDesc.get === 'function' && hcDesc.configurable) {
          var origHc = hcDesc.get;
          Object.defineProperty(NavProto, 'hardwareConcurrency', {
            configurable: true, enumerable: hcDesc.enumerable,
            get: function () {
              var n = origHc.call(this);
              return typeof n === 'number' && n > 0 ? Math.min(floorPow2(n), 8) : n;
            }
          });
        }
        var dmDesc = findDescriptor(NavProto, 'deviceMemory');
        if (dmDesc && typeof dmDesc.get === 'function' && dmDesc.configurable) {
          var origDm = dmDesc.get;
          Object.defineProperty(NavProto, 'deviceMemory', {
            configurable: true, enumerable: dmDesc.enumerable,
            get: function () {
              var v = origDm.call(this);
              return typeof v === 'number' && v > 0 ? floorBucket(v, [0.25, 0.5, 1, 2, 4, 8]) : v;
            }
          });
        }
      }
    } catch (e) { window.__lwmadeFpErrNav = String(e && e.message || e); }

    // Screen colour depth: capped at 24 bits (the common panel depth). Values
    // at or below 24 are unchanged. Screen size and DPR are NOT changed: they
    // drive layout and media queries, so altering them breaks sites.
    try {
      var ScreenProto = window.Screen && Screen.prototype;
      if (ScreenProto) {
        ['colorDepth', 'pixelDepth'].forEach(function (attr) {
          var d = findDescriptor(ScreenProto, attr);
          if (!d || typeof d.get !== 'function' || !d.configurable) { return; }
          var orig = d.get;
          Object.defineProperty(ScreenProto, attr, {
            configurable: true, enumerable: d.enumerable,
            get: function () { var v = orig.call(this); return typeof v === 'number' ? Math.min(v, 24) : v; }
          });
        });
      }
    } catch (e) { window.__lwmadeFpErrScreen = String(e && e.message || e); }

    // WebGL: the unmasked vendor/renderer strings identify the GPU driver. They
    // are replaced with the generic WebKit values that every device returns
    // without the debug-info extension. Other parameters are untouched.
    var UNMASKED_VENDOR = 0x9245;
    var UNMASKED_RENDERER = 0x9246;
    function patchUnmaskedParams(proto) {
      try {
        if (!proto || !proto.getParameter || proto.__lwmadeFpParam) { return; }
        proto.__lwmadeFpParam = true;
        var origGetParameter = proto.getParameter;
        proto.getParameter = function (pname) {
          if (pname === UNMASKED_VENDOR) { return 'WebKit'; }
          if (pname === UNMASKED_RENDERER) { return 'WebKit WebGL'; }
          return origGetParameter.apply(this, arguments);
        };
      } catch (e) {}
    }
    if (window.WebGLRenderingContext) { patchUnmaskedParams(WebGLRenderingContext.prototype); }
    if (window.WebGL2RenderingContext) { patchUnmaskedParams(WebGL2RenderingContext.prototype); }

    // ---- WebRTC private-address filtering ----------------------------------
    // Policy: a host candidate whose ADDRESS FIELD is private is dropped
    // everywhere it can be read (SDP in/out, icecandidate events, stats).
    // Other private addresses in kept lines (e.g. srflx raddr) are scrubbed to
    // the unspecified address, so public srflx/relay candidates still work.
    // Public addresses are never touched.
    var rtcStats = window.__lwmadeFpRtcStats || (window.__lwmadeFpRtcStats = {});
    function bumpRtc(k) { rtcStats[k] = (rtcStats[k] || 0) + 1; }
    function countMarker(name) { window[name] = (window[name] || 0) + 1; }

    function stripZone(s) { var z = s.indexOf('%'); return z === -1 ? s : s.slice(0, z); }

    function parseIpv4(s) {
      var m = /^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(s);
      if (!m) { return null; }
      var out = [];
      for (var i = 1; i <= 4; i++) {
        var n = parseInt(m[i], 10);
        if (n > 255) { return null; }
        out.push(n);
      }
      return out;
    }

    function isPrivateV4Octets(o) {
      return o[0] === 10 || o[0] === 127 ||
        (o[0] === 172 && o[1] >= 16 && o[1] <= 31) ||
        (o[0] === 192 && o[1] === 168) ||
        (o[0] === 169 && o[1] === 254) ||
        (o[0] === 100 && o[1] >= 64 && o[1] <= 127);
    }

    // Returns 8 numeric groups, or null when the text is not an IPv6 address.
    function parseIpv6(text) {
      var s = stripZone(String(text)).toLowerCase();
      var lastColon = s.lastIndexOf(':');
      if (lastColon !== -1 && s.indexOf('.', lastColon) !== -1) {
        var v4 = parseIpv4(s.slice(lastColon + 1));
        if (!v4) { return null; }
        s = s.slice(0, lastColon + 1) + ((v4[0] << 8) | v4[1]).toString(16) +
          ':' + ((v4[2] << 8) | v4[3]).toString(16);
      }
      var parts = s.split('::');
      if (parts.length > 2) { return null; }
      var head = parts[0] ? parts[0].split(':') : [];
      var groups;
      if (parts.length === 2) {
        var rest = parts[1] ? parts[1].split(':') : [];
        var fill = 8 - head.length - rest.length;
        if (fill < 0) { return null; }
        groups = head.slice();
        for (var f = 0; f < fill; f++) { groups.push('0'); }
        groups = groups.concat(rest);
      } else {
        groups = head;
      }
      if (groups.length !== 8) { return null; }
      var out = [];
      for (var i = 0; i < 8; i++) {
        if (!/^[0-9a-f]{1,4}$/.test(groups[i])) { return null; }
        out.push(parseInt(groups[i], 16));
      }
      return out;
    }

    function isPrivateIpv6(text) {
      var g = parseIpv6(text);
      if (!g) { return false; }
      var i;
      var allZero = true;
      for (i = 0; i < 8; i++) { if (g[i] !== 0) { allZero = false; break; } }
      if (allZero) { return true; }                                   // ::
      var loopback = true;
      for (i = 0; i < 7; i++) { if (g[i] !== 0) { loopback = false; break; } }
      if (loopback && g[7] === 1) { return true; }                    // ::1
      if ((g[0] & 0xfe00) === 0xfc00) { return true; }                // fc00::/7 unique-local
      if ((g[0] & 0xffc0) === 0xfe80) { return true; }                // fe80::/10 link-local
      if ((g[0] & 0xffc0) === 0xfec0) { return true; }                // fec0::/10 site-local
      var mapped = true;
      for (i = 0; i < 5; i++) { if (g[i] !== 0) { mapped = false; break; } }
      if (mapped && g[5] === 0xffff) {                                // ::ffff:a.b.c.d
        return isPrivateV4Octets([g[6] >> 8, g[6] & 255, g[7] >> 8, g[7] & 255]);
      }
      return false;
    }

    function isPrivateAddress(text) {
      if (!text) { return false; }
      var t = stripZone(String(text));
      if (/^[0-9.]+$/.test(t)) {
        var o = parseIpv4(t);
        return !!o && isPrivateV4Octets(o);
      }
      if (t.indexOf(':') !== -1) { return isPrivateIpv6(t); }
      return false;
    }

    function scrubAddressToken(tok) {
      if (!isPrivateAddress(tok)) { return tok; }
      return tok.indexOf(':') !== -1 ? '::' : '0.0.0.0';
    }

    // Returns the candidate line to expose, or null to drop it.
    // Accepts "a=candidate:..." (SDP) and "candidate:..." (ICE event) forms.
    function sanitizeCandidateLine(line) {
      var s = String(line);
      var idx = s.indexOf('candidate:');
      if (idx === -1) { return s; }
      var fields = s.slice(idx + 10).replace(/^\s+|\s+$/g, '').split(/\s+/);
      // foundation, component, transport, priority, ADDRESS, port, ...
      if (fields.length > 4 && isPrivateAddress(fields[4])) { return null; }
      return s.replace(/\S+/g, scrubAddressToken);
    }

    function filterSdp(sdp) {
      if (typeof sdp !== 'string') { return sdp; }
      var lines = sdp.split(/\r?\n/);
      var out = [];
      var changed = false;
      for (var i = 0; i < lines.length; i++) {
        var line = lines[i];
        if (line.indexOf('a=candidate:') === 0) {
          var kept = sanitizeCandidateLine(line);
          if (kept === null) { changed = true; bumpRtc('sdpDropped'); continue; }
          if (kept !== line) { changed = true; bumpRtc('sdpScrubbed'); }
          out.push(kept);
        } else if (line.charAt(1) === '=' && (line.charAt(0) === 'c' || line.charAt(0) === 'o')) {
          var scrubbed = line.replace(/\S+/g, scrubAddressToken);
          if (scrubbed !== line) { changed = true; }
          out.push(scrubbed);
        } else {
          out.push(line);
        }
      }
      return changed ? out.join('\r\n') : sdp;
    }

    function filterDescription(desc) {
      if (!desc || typeof desc.sdp !== 'string') { return desc; }
      var filtered = filterSdp(desc.sdp);
      if (filtered === desc.sdp) { return desc; }
      countMarker('__lwmadeFpLdFiltered');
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

    // Returns the event to deliver to page code, or null to suppress it.
    function sanitizeIceEvent(ev) {
      var c = ev && ev.candidate;
      if (!c || typeof c.candidate !== 'string') { return ev; }   // end-of-candidates passes through
      var kept = sanitizeCandidateLine(c.candidate);
      if (kept === null) {
        countMarker('__lwmadeFpBlockedIce');
        bumpRtc('iceBlocked');
        return null;
      }
      if (kept === c.candidate) { return ev; }
      countMarker('__lwmadeFpSanitizedIce');
      var nc;
      try {
        nc = new window.RTCIceCandidate({ candidate: kept, sdpMid: c.sdpMid, sdpMLineIndex: c.sdpMLineIndex });
      } catch (e) {
        nc = { candidate: kept, sdpMid: c.sdpMid, sdpMLineIndex: c.sdpMLineIndex };
      }
      return { type: ev.type, candidate: nc, target: ev.target, currentTarget: ev.currentTarget };
    }

    function redactStatsReport(report) {
      try {
        var out = new Map();
        report.forEach(function (value, key) {
          var entry = value;
          if (value && typeof value === 'object') {
            var copy = null;
            var fields = ['ipAddress', 'address', 'relatedAddress'];
            for (var i = 0; i < fields.length; i++) {
              var f = fields[i];
              if (typeof value[f] === 'string' && isPrivateAddress(value[f])) {
                if (!copy) { copy = Object.assign({}, value); }
                copy[f] = '';
                bumpRtc('statsRedacted');
              }
            }
            if (copy) { entry = copy; }
          }
          out.set(key, entry);
        });
        return out;
      } catch (e) { return report; }
    }

    function findDescriptor(obj, name) {
      var o = obj;
      while (o) {
        var d = Object.getOwnPropertyDescriptor(o, name);
        if (d) { return d; }
        o = Object.getPrototypeOf(o);
      }
      return null;
    }

    var RtcProto = window.RTCPeerConnection && window.RTCPeerConnection.prototype;
    var iceWrappers = typeof WeakMap === 'function' ? new WeakMap() : null;   // pc -> Map(listener -> wrapper)
    var hookedInstances = typeof WeakSet === 'function' ? new WeakSet() : null;

    function wrapIceHandler(fn) {
      return function (ev) {
        var out = sanitizeIceEvent(ev);
        if (out === null) { return undefined; }
        return fn.call(this, out);
      };
    }

    // Per-instance layer: own accessors shadow the native ones even where
    // the prototype accessors cannot be redefined (non-configurable).
    function ensureInstance(pc) {
      if (!pc || typeof pc !== 'object' || !hookedInstances || hookedInstances.has(pc) || !RtcProto) { return; }
      hookedInstances.add(pc);
      ['localDescription', 'currentLocalDescription', 'pendingLocalDescription'].forEach(function (name) {
        var base = findDescriptor(RtcProto, name);
        if (!base || typeof base.get !== 'function') { return; }
        try {
          Object.defineProperty(pc, name, {
            configurable: true,
            enumerable: true,
            get: function () { return filterDescription(base.get.call(this)); }
          });
          window.__lwmadeFpLdPatched = window.__lwmadeFpLdPatched || 'inst';
        } catch (e) {}
      });
      var iceBase = findDescriptor(RtcProto, 'onicecandidate');
      if (iceBase && typeof iceBase.get === 'function' && typeof iceBase.set === 'function') {
        var current = null;
        try { current = iceBase.get.call(pc); } catch (e) {}
        try {
          Object.defineProperty(pc, 'onicecandidate', {
            configurable: true,
            enumerable: true,
            get: function () { return current; },
            set: function (fn) {
              current = fn;
              iceBase.set.call(this, typeof fn === 'function' ? wrapIceHandler(fn) : fn);
            }
          });
          if (typeof current === 'function') { iceBase.set.call(pc, wrapIceHandler(current)); }
        } catch (e) {}
      }
    }

    function patchMethod(name, factory) {
      if (!RtcProto) { return false; }
      var desc = findDescriptor(RtcProto, name);
      if (!desc || typeof desc.value !== 'function') { return false; }
      if (desc.value.__lwmadeFp) { return true; }
      var wrapped = factory(desc.value);
      wrapped.__lwmadeFp = true;
      try {
        Object.defineProperty(RtcProto, name, {
          configurable: true, writable: true, enumerable: desc.enumerable, value: wrapped
        });
        return true;
      } catch (e) {
        try { RtcProto[name] = wrapped; return RtcProto[name] === wrapped; } catch (e2) { return false; }
      }
    }

    function sdpPromiseFactory(orig) {
      return function () {
        ensureInstance(this);
        var p = orig.apply(this, arguments);
        if (p && typeof p.then === 'function') {
          return p.then(function (d) { return filterDescription(d); });
        }
        return p;
      };
    }

    function setLocalFactory(orig) {
      return function (desc) {
        ensureInstance(this);
        var args = Array.prototype.slice.call(arguments);
        if (desc && typeof desc.sdp === 'string') {
          var filtered = filterSdp(desc.sdp);
          if (filtered !== desc.sdp) { args[0] = { type: desc.type, sdp: filtered }; }
        }
        return orig.apply(this, args);
      };
    }

    function addListenerFactory(orig) {
      return function (type, listener, options) {
        ensureInstance(this);
        if (type === 'icecandidate' && listener &&
            (typeof listener === 'function' || typeof listener.handleEvent === 'function') && iceWrappers) {
          var map = iceWrappers.get(this);
          if (!map) { map = new Map(); iceWrappers.set(this, map); }
          var wrapper = map.get(listener);
          if (!wrapper) {
            wrapper = function (ev) {
              var out = sanitizeIceEvent(ev);
              if (out === null) { return undefined; }
              if (typeof listener === 'function') { return listener.call(this, out); }
              return listener.handleEvent(out);
            };
            map.set(listener, wrapper);
          }
          return orig.call(this, type, wrapper, options);
        }
        return orig.apply(this, arguments);
      };
    }

    function removeListenerFactory(orig) {
      return function (type, listener, options) {
        if (type === 'icecandidate' && listener && iceWrappers) {
          var map = iceWrappers.get(this);
          var wrapper = map && map.get(listener);
          if (wrapper) {
            map.delete(listener);
            return orig.call(this, type, wrapper, options);
          }
        }
        return orig.apply(this, arguments);
      };
    }

    function statsFactory(orig) {
      return function () {
        var p = orig.apply(this, arguments);
        if (p && typeof p.then === 'function') {
          return p.then(redactStatsReport);
        }
        return p;
      };
    }

    function installRtcShield() {
      window.__lwmadeFpRtcSeen = typeof window.RTCPeerConnection;
      if (!RtcProto) { window.__lwmadeFpRtcPatched = false; return; }
      patchMethod('createOffer', sdpPromiseFactory);
      patchMethod('createAnswer', sdpPromiseFactory);
      patchMethod('setLocalDescription', setLocalFactory);
      patchMethod('addEventListener', addListenerFactory);
      patchMethod('removeEventListener', removeListenerFactory);
      patchMethod('getStats', statsFactory);
      var probe = findDescriptor(RtcProto, 'createOffer');
      window.__lwmadeFpRtcPatched = !!(probe && probe.value && probe.value.__lwmadeFp);
    }

    // Diagnostics: RTCIceCandidate getters are a last-resort layer.
    var IceProto = window.RTCIceCandidate && window.RTCIceCandidate.prototype;
    if (IceProto) {
      ['candidate', 'address', 'relatedAddress'].forEach(function (attr) {
        var d = findDescriptor(IceProto, attr);
        if (!d || typeof d.get !== 'function' || !d.configurable) { return; }
        var origGet = d.get;
        try {
          Object.defineProperty(IceProto, attr, {
            configurable: true,
            enumerable: d.enumerable,
            get: function () {
              var v = origGet.call(this);
              if (typeof v !== 'string') { return v; }
              if (attr === 'candidate') {
                var kept = sanitizeCandidateLine(v);
                if (kept === null) { return ''; }
                if (kept !== v) { countMarker('__lwmadeFpSanitizedIce'); }
                return kept;
              }
              if (!isPrivateAddress(v)) { return v; }
              countMarker('__lwmadeFpSanitizedIce');
              return '';
            }
          });
        } catch (e) {}
      });
    }

    try {
      installRtcShield();
    } catch (e) { window.__lwmadeFpErrRtc = String(e && e.message || e); }

  } catch (e) { try { window.__lwmadeFpErrOuter = String(e && e.message || e); } catch (e2) {} /* never break the page for a privacy patch */ }
})();
