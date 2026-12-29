// Tests for the farbling surfaces in the REAL shield script
// (browser/src/main/assets/fingerprint/fingerprint_shield.js), run in a Node VM
// against small mocks of the browser APIs. Run with:
//   node --test browser/src/test/js/fingerprint_farbling.test.js
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const SHIELD_SRC = fs.readFileSync(
  path.join(__dirname, '..', '..', 'main', 'assets', 'fingerprint', 'fingerprint_shield.js'), 'utf8');

// Builds a window-like global. `host` is the page host; `session` mimics the
// per-process key that FingerprintShield.kt injects before the script.
function makeWindow({ host = 'example.com', topHost = null, session = 'session-A', audio = true, cachedDataTop = true } = {}) {
  const win = {};
  win.window = win;
  win.location = { hostname: host, origin: 'https://' + host, href: 'https://' + host + '/' };
  if (topHost !== null) {
    win.top = { location: { hostname: topHost } };
  } else {
    win.top = win;
  }
  if (session !== null) win.__lwmadeFpSession = session;

  // Navigator: hardwareConcurrency 12 (not a power of two), deviceMemory 6.
  class Navigator {}
  Object.defineProperty(Navigator.prototype, 'hardwareConcurrency', { configurable: true, enumerable: true, get() { return 12; } });
  Object.defineProperty(Navigator.prototype, 'deviceMemory', { configurable: true, enumerable: true, get() { return 6; } });
  win.Navigator = Navigator;

  class Screen {}
  Object.defineProperty(Screen.prototype, 'colorDepth', { configurable: true, enumerable: true, get() { return 30; } });
  Object.defineProperty(Screen.prototype, 'pixelDepth', { configurable: true, enumerable: true, get() { return 24; } });
  win.Screen = Screen;

  class CanvasRenderingContext2D {
    measureText(text) { return { width: String(text).length * 7 }; }
  }
  win.CanvasRenderingContext2D = CanvasRenderingContext2D;

  class WebGLRenderingContext {
    getParameter(p) { return p === 0x9245 ? 'Google Inc. (NVIDIA)' : p === 0x9246 ? 'ANGLE (NVIDIA, real)' : 42; }
  }
  win.WebGLRenderingContext = WebGLRenderingContext;
  class WebGL2RenderingContext extends WebGLRenderingContext {}
  win.WebGL2RenderingContext = WebGL2RenderingContext;

  if (audio) {
    class AudioBuffer {
      constructor(samples) { this._d = Float32Array.from(samples); }
      getChannelData(ch) { return this._d; }
    }
    win.AudioBuffer = AudioBuffer;
    class AnalyserNode {
      getFloatFrequencyData(arr) { for (let i = 0; i < arr.length; i++) arr[i] = -100 + i * 0.001; }
    }
    win.AnalyserNode = AnalyserNode;
  }

  win.WeakSet = WeakSet;
  win.Float32Array = Float32Array;
  win.isFinite = isFinite;
  win.String = String;
  win.Math = Math;
  win.Object = Object;
  win.Array = Array;
  win.Symbol = Symbol;
  win.Error = Error;
  return win;
}

function load(win) {
  const ctx = vm.createContext(win);
  vm.runInContext(SHIELD_SRC, ctx, { filename: 'fingerprint_shield.js' });
  return ctx;
}

test('navigator.hardwareConcurrency is bucketed down to a power of two, capped at 8', () => {
  const ctx = load(makeWindow());
  assert.equal(new ctx.Navigator().hardwareConcurrency, 8);
});

test('deviceMemory is bucketed down to a standard value', () => {
  const ctx = load(makeWindow());
  assert.equal(new ctx.Navigator().deviceMemory, 4);
});

test('values already at or below the bucket are not raised', () => {
  const win = makeWindow();
  // Replace with a low value on a fresh window.
  Object.defineProperty(win.Navigator.prototype, 'hardwareConcurrency', { configurable: true, get() { return 2; } });
  const ctx = load(win);
  assert.equal(new ctx.Navigator().hardwareConcurrency, 2);
});

test('colorDepth is capped at 24; pixelDepth is unchanged', () => {
  const ctx = load(makeWindow());
  const s = new ctx.Screen();
  assert.equal(s.colorDepth, 24);
  assert.equal(s.pixelDepth, 24);
});

test('WebGL unmasked vendor and renderer are replaced; other parameters are untouched', () => {
  const ctx = load(makeWindow());
  const gl = new ctx.WebGLRenderingContext();
  assert.equal(gl.getParameter(0x9245), 'WebKit');
  assert.equal(gl.getParameter(0x9246), 'WebKit WebGL');
  assert.equal(gl.getParameter(0x1234), 42);
});

test('WebGL2 context is also patched', () => {
  const ctx = load(makeWindow());
  const gl = new ctx.WebGL2RenderingContext();
  assert.equal(gl.getParameter(0x9246), 'WebKit WebGL');
});

test('audio: non-silent samples change slightly; silence stays exactly zero', () => {
  const ctx = load(makeWindow());
  const buf = new ctx.AudioBuffer([0, 0.5, -0.25, 0]);
  const out = buf.getChannelData(0);
  assert.equal(out[0], 0, 'silent sample must stay 0');
  assert.equal(out[3], 0, 'silent sample must stay 0');
  assert.notEqual(out[1], 0.5, 'non-silent sample should be perturbed');
  assert.ok(Math.abs(out[1] - 0.5) < 1e-5, 'perturbation must be inaudible');
});

test('audio: repeated reads of the same channel return the same values (no per-call noise)', () => {
  const ctx = load(makeWindow());
  const buf = new ctx.AudioBuffer([0.5, -0.5, 0.25]);
  const first = Array.from(buf.getChannelData(0));
  const second = Array.from(buf.getChannelData(0));
  assert.deepEqual(second, first);
});

test('audio: analyser output is stable across calls', () => {
  const ctx = load(makeWindow());
  const a = new ctx.AnalyserNode();
  const x = new Float32Array(8);
  const y = new Float32Array(8);
  a.getFloatFrequencyData(x);
  a.getFloatFrequencyData(y);
  assert.deepEqual(Array.from(y), Array.from(x));
});

test('measureText width is stable for the same text and site', () => {
  const ctx = load(makeWindow());
  const c = new ctx.CanvasRenderingContext2D();
  const w1 = c.measureText('Mmmmlli').width;
  const w2 = c.measureText('Mmmmlli').width;
  assert.equal(w1, w2);
  assert.ok(Math.abs(w1 - 49) < 0.001, 'offset must stay below 0.001px');
});

test('same session, same site: identical farbling across two loads (stable identity)', () => {
  const a = load(makeWindow({ host: 'shop.example.com' }));
  const b = load(makeWindow({ host: 'shop.example.com' }));
  const sa = new a.AudioBuffer([0.5]).getChannelData(0)[0];
  const sb = new b.AudioBuffer([0.5]).getChannelData(0)[0];
  assert.equal(sa, sb);
  assert.equal(new a.CanvasRenderingContext2D().measureText('abc').width,
    new b.CanvasRenderingContext2D().measureText('abc').width);
});

test('different sites get different farbling for the same session', () => {
  const a = load(makeWindow({ host: 'one.example' }));
  const b = load(makeWindow({ host: 'two.test' }));
  const sa = new a.AudioBuffer([0.5]).getChannelData(0)[0];
  const sb = new b.AudioBuffer([0.5]).getChannelData(0)[0];
  assert.notEqual(sa, sb, 'sites must not share an audio farbling key');
});

test('subdomains of one registrable domain share a farbling key', () => {
  const a = load(makeWindow({ host: 'www.shop.example.co.uk' }));
  const b = load(makeWindow({ host: 'cdn.shop.example.co.uk' }));
  const sa = new a.AudioBuffer([0.5]).getChannelData(0)[0];
  const sb = new b.AudioBuffer([0.5]).getChannelData(0)[0];
  assert.equal(sa, sb);
});

test('an embedded third-party frame uses the top-level site key when readable', () => {
  const embedded = load(makeWindow({ host: 'tracker.adnet.test', topHost: 'news.example' }));
  const direct = load(makeWindow({ host: 'news.example' }));
  const se = new embedded.AudioBuffer([0.5]).getChannelData(0)[0];
  const sd = new direct.AudioBuffer([0.5]).getChannelData(0)[0];
  assert.equal(se, sd, 'third-party frame must not use its own key when the top site is readable');
});

test('different session keys (process restart / private tab) give different farbling for the same site', () => {
  const a = load(makeWindow({ session: 'session-A' }));
  const b = load(makeWindow({ session: 'session-B' }));
  const sa = new a.AudioBuffer([0.5]).getChannelData(0)[0];
  const sb = new b.AudioBuffer([0.5]).getChannelData(0)[0];
  assert.notEqual(sa, sb);
});

test('missing session key still loads (fallback key), so pages keep working', () => {
  const ctx = load(makeWindow({ session: null }));
  assert.equal(new ctx.Navigator().hardwareConcurrency, 8);
});

test('a missing audio API does not stop the other surfaces from installing', () => {
  const ctx = load(makeWindow({ audio: false }));
  assert.equal(new ctx.Navigator().hardwareConcurrency, 8);
  assert.equal(new ctx.Screen().colorDepth, 24);
  assert.equal(new ctx.WebGLRenderingContext().getParameter(0x9246), 'WebKit WebGL');
});

test('loading the shield twice does not stack wrappers on WebGL', () => {
  const win = makeWindow();
  const ctx = load(win);
  vm.runInContext(SHIELD_SRC, ctx, { filename: 'fingerprint_shield.js' });
  assert.equal(new ctx.WebGLRenderingContext().getParameter(0x9246), 'WebKit WebGL');
});

// Regression: readPixels noise was skewed to -3..+1 because a signed XOR result
// went through a signed modulus. Each channel must move by at most one step, and
// both directions must occur.
test('WebGL readPixels: per-channel change is within -1..+1 and symmetric', () => {
  const win = makeWindow();
  win.WebGLRenderingContext.prototype.readPixels = function (x, y, w, h, format, type, pixels) {
    pixels.fill(128);
  };
  const ctx = load(win);
  const gl = new ctx.WebGLRenderingContext();
  const w = 128, h = 128;
  const buf = new Uint8Array(w * h * 4);
  gl.readPixels(0, 0, w, h, 0, 0, buf);
  const counts = { '-1': 0, '0': 0, '1': 0 };
  for (let i = 0; i < buf.length; i++) {
    if (i % 4 === 3) continue; // alpha is not farbled
    const d = buf[i] - 128;
    assert.ok(d === -1 || d === 0 || d === 1, `unexpected delta ${d}`);
    counts[String(d)]++;
  }
  assert.ok(counts['-1'] > 0 && counts['1'] > 0, 'both directions occur');
  // Roughly uniform: neither direction may dominate.
  const total = counts['-1'] + counts['0'] + counts['1'];
  assert.ok(counts['-1'] / total < 0.45 && counts['1'] / total < 0.45, JSON.stringify(counts));
});
