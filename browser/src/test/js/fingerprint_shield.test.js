// Executes the REAL shield script (browser/src/main/assets/fingerprint/fingerprint_shield.js)
// inside a Node VM context against a mock RTCPeerConnection. Run with: node --test browser/src/test/js
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const SHIELD_SRC = fs.readFileSync(
  path.join(__dirname, '..', '..', 'main', 'assets', 'fingerprint', 'fingerprint_shield.js'), 'utf8');

const HOST_PRIVATE = 'a=candidate:1 1 udp 2122260223 192.168.1.5 54321 typ host generation 0';
const HOST_PRIVATE_10 = 'a=candidate:2 1 udp 2122260223 10.0.0.7 54322 typ host generation 0';
const HOST_PRIVATE_V6 = 'a=candidate:3 1 udp 2122260223 fd00::1234 54323 typ host generation 0';
const HOST_LINKLOCAL_V6 = 'a=candidate:4 1 udp 2122260223 fe80::1%eth0 54324 typ host generation 0';
const SRFLX_PUBLIC = 'a=candidate:5 1 udp 1686052607 203.0.113.7 61000 typ srflx raddr 192.168.1.5 rport 54321 generation 0';
const RELAY_PUBLIC = 'a=candidate:6 1 udp 16777215 198.51.100.9 62000 typ relay raddr 203.0.113.7 rport 61000 generation 0';
const HOST_PUBLIC_V6 = 'a=candidate:7 1 udp 2122260223 2001:db8::42 54325 typ host generation 0';

function baseSdp(extra = []) {
  return [
    'v=0', 'o=- 4611731400430051336 2 IN IP4 192.168.1.5', 's=-', 't=0 0',
    'a=group:BUNDLE 0', 'm=application 9 UDP/DTLS/SCTP webrtc-datachannel',
    'c=IN IP4 192.168.1.5', 'a=mid:0', ...extra,
  ].join('\r\n') + '\r\n';
}

// Builds a fresh window with a mock native peer connection.
// nonConfigurable=true mimics Blink WebIDL prototype accessors that cannot be redefined.
function makeWindow({ nonConfigurable = false } = {}) {
  const win = {};
  win.window = win;

  class RTCSessionDescription {
    constructor(init) { this.type = init.type; this.sdp = init.sdp; }
    toJSON() { return { type: this.type, sdp: this.sdp }; }
  }
  class RTCIceCandidate {
    constructor(init) { this._c = init.candidate; this.sdpMid = init.sdpMid ?? '0'; this.sdpMLineIndex = 0; }
    get candidate() { return this._c; }
  }

  class NativePC {
    constructor() {
      this._local = null;      // {type, sdp} as set by setLocalDescription
      this._gathered = [];     // candidate lines gathered AFTER setLocalDescription
      this._listeners = [];
      this._onice = null;
      this._hostPrivate = [HOST_PRIVATE, HOST_PRIVATE_10, HOST_PRIVATE_V6, HOST_LINKLOCAL_V6];
      this._publicLines = [SRFLX_PUBLIC, RELAY_PUBLIC, HOST_PUBLIC_V6];
    }
    createOffer() { return Promise.resolve({ type: 'offer', sdp: baseSdp([...this._hostPrivate, ...this._publicLines]) }); }
    createAnswer() { return Promise.resolve({ type: 'answer', sdp: baseSdp([HOST_PRIVATE, SRFLX_PUBLIC]) }); }
    setLocalDescription(desc) {
      this._local = { type: desc && desc.type, sdp: desc && desc.sdp };
      return Promise.resolve();
    }
    // Simulates ICE gathering: candidates arrive as events and are appended to localDescription.sdp.
    __gather(line) {
      this._gathered.push(line);
      const ev = { candidate: new RTCIceCandidate({ candidate: line }) };
      for (const fn of this._listeners) fn.call(this, ev);
      if (this._onice) this._onice.call(this, ev);
    }
    __endOfCandidates() {
      const ev = { candidate: null };
      for (const fn of this._listeners) fn.call(this, ev);
      if (this._onice) this._onice.call(this, ev);
    }
    get localDescription() {
      if (!this._local) return null;
      const extra = this._gathered.map((l) => l + '\r\n').join('');
      return { type: this._local.type, sdp: this._local.sdp + extra };
    }
    getStats() {
      const m = new Map();
      m.set('L1', { type: 'local-candidate', ipAddress: '192.168.1.5', address: '192.168.1.5', port: 54321 });
      m.set('L2', { type: 'local-candidate', ipAddress: '203.0.113.7', address: '203.0.113.7', port: 61000 });
      return Promise.resolve(m);
    }
    addEventListener(type, fn) { if (type === 'icecandidate') this._listeners.push(fn); }
    removeEventListener(type, fn) { this._listeners = this._listeners.filter((f) => f !== fn); }
  }

  const accessorDesc = (get, set) => ({ configurable: !nonConfigurable, enumerable: true, get, set });
  Object.defineProperty(NativePC.prototype, 'localDescription', accessorDesc(
    Object.getOwnPropertyDescriptor(NativePC.prototype, 'localDescription') ? function () {
      if (!this._local) return null;
      const extra = this._gathered.map((l) => l + '\r\n').join('');
      return { type: this._local.type, sdp: this._local.sdp + extra };
    } : null, undefined));
  Object.defineProperty(NativePC.prototype, 'onicecandidate', accessorDesc(
    function () { return this._onice; },
    function (fn) { this._onice = fn; }));

  class RTCIceCandidateProto {} // placeholder, not used by the mock
  win.RTCSessionDescription = RTCSessionDescription;
  win.RTCIceCandidate = RTCIceCandidate;
  win.RTCPeerConnection = NativePC;
  win.webkitRTCPeerConnection = NativePC;
  win.NativePC = NativePC;
  return win;
}

function loadShield(win) {
  const ctx = vm.createContext(win);
  vm.runInContext(SHIELD_SRC, ctx, { filename: 'fingerprint_shield.js' });
  return ctx;
}

function fresh(opts) {
  const win = makeWindow(opts);
  const ctx = loadShield(win);
  return { win, ctx };
}

for (const nonConfigurable of [false, true]) {
  const label = nonConfigurable ? 'non-configurable prototype accessors' : 'configurable prototype accessors';

  test(`createOffer SDP drops private host candidates, keeps public (${label})`, async () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const offer = await pc.createOffer();
    assert.ok(!offer.sdp.includes('192.168.1.5 54321'), 'private IPv4 host candidate leaked');
    assert.ok(!offer.sdp.includes('10.0.0.7'), 'private 10/8 host candidate leaked');
    assert.ok(!offer.sdp.includes('fd00::1234'), 'private IPv6 ULA leaked');
    assert.ok(!offer.sdp.includes('fe80::1%eth0'), 'link-local IPv6 leaked');
    assert.ok(offer.sdp.includes('203.0.113.7 61000 typ srflx'), 'public srflx candidate must be kept');
    assert.ok(offer.sdp.includes('198.51.100.9 62000 typ relay'), 'relay candidate must be kept');
    assert.ok(offer.sdp.includes('2001:db8::42'), 'public IPv6 candidate must be kept');
  });

  test(`srflx raddr (private related address) is scrubbed, not the candidate (${label})`, async () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const offer = await pc.createOffer();
    assert.ok(!offer.sdp.includes('raddr 192.168.1.5'), 'raddr private address leaked');
    assert.ok(offer.sdp.includes('raddr 0.0.0.0'), 'raddr should be scrubbed to 0.0.0.0');
  });

  test(`createAnswer SDP is filtered (${label})`, async () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const answer = await pc.createAnswer();
    assert.ok(!answer.sdp.includes('192.168.1.5 54321'), 'answer leaked private host candidate');
    assert.ok(answer.sdp.includes('203.0.113.7 61000'), 'answer must keep public srflx');
  });

  test(`REGRESSION (SDP read-back after gathering): localDescription.sdp never re-exposes private candidates (${label})`, async () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    // Gathering runs AFTER setLocalDescription and appends candidates to the SDP the page reads back.
    pc.__gather(HOST_PRIVATE);
    pc.__gather(SRFLX_PUBLIC);
    const ld = pc.localDescription;
    assert.ok(!ld.sdp.includes('192.168.1.5 54321'), 'localDescription re-exposed private host candidate');
    assert.ok(ld.sdp.includes('203.0.113.7 61000 typ srflx'), 'localDescription must keep public candidate');
  });

  test(`setLocalDescription input is filtered before reaching the native stack (${label})`, async () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    await pc.setLocalDescription({ type: 'offer', sdp: baseSdp([HOST_PRIVATE, SRFLX_PUBLIC]) });
    assert.ok(!pc._local.sdp.includes('192.168.1.5 54321'), 'native stack received private candidate');
    assert.ok(pc._local.sdp.includes('203.0.113.7 61000'));
  });

  test(`icecandidate listeners never receive private candidates (addEventListener) (${label})`, () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const seen = [];
    pc.addEventListener('icecandidate', (ev) => seen.push(ev.candidate && ev.candidate.candidate));
    pc.__gather(HOST_PRIVATE);
    pc.__gather(SRFLX_PUBLIC);
    pc.__endOfCandidates();
    assert.equal(seen.filter((c) => c && c.includes('192.168.1.5')).length, 0, 'private candidate delivered');
    assert.ok(seen.some((c) => c && c.includes('203.0.113.7')), 'public candidate must be delivered');
    assert.ok(seen.includes(null), 'end-of-candidates must still be delivered');
  });

  test(`onicecandidate handler never receives private candidates (${label})`, () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const seen = [];
    pc.onicecandidate = (ev) => seen.push(ev.candidate && ev.candidate.candidate);
    pc.__gather(HOST_PRIVATE_10);
    pc.__gather(RELAY_PUBLIC);
    assert.equal(seen.filter((c) => c && c.includes('10.0.0.7')).length, 0, 'private candidate delivered via onicecandidate');
    assert.ok(seen.some((c) => c && c.includes('198.51.100.9')));
  });

  test(`removeEventListener detaches a wrapped icecandidate listener (${label})`, () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    let calls = 0;
    const fn = () => { calls++; };
    pc.addEventListener('icecandidate', fn);
    pc.removeEventListener('icecandidate', fn);
    pc.__gather(RELAY_PUBLIC);
    assert.equal(calls, 0);
  });

  test(`getStats redacts private addresses only (${label})`, async () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const report = await pc.getStats();
    assert.equal(report.get('L1').ipAddress, '');
    assert.equal(report.get('L1').address, '');
    assert.equal(report.get('L2').ipAddress, '203.0.113.7');
  });

  test(`public-only SDP passes through unchanged (${label})`, async () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const publicPeer = 'a=candidate:8 1 udp 1686052607 203.0.113.7 61001 typ srflx raddr 203.0.113.7 rport 61001 generation 0';
    const publicOnly = [
      'v=0', 'o=- 4611731400430051336 2 IN IP4 203.0.113.7', 's=-', 't=0 0',
      'm=application 9 UDP/DTLS/SCTP webrtc-datachannel', 'c=IN IP4 0.0.0.0',
      'a=mid:0', publicPeer, RELAY_PUBLIC, '',
    ].join('\r\n');
    await pc.setLocalDescription({ type: 'offer', sdp: publicOnly });
    assert.equal(pc._local.sdp, publicOnly, 'public-only SDP must be byte-identical');
  });

  test(`srflx candidate with private raddr is delivered with raddr scrubbed (${label})`, () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const seen = [];
    pc.addEventListener('icecandidate', (ev) => seen.push(ev.candidate.candidate));
    pc.__gather(SRFLX_PUBLIC);
    assert.equal(seen.length, 1, 'public srflx must not be suppressed');
    assert.ok(seen[0].includes('203.0.113.7 61000 typ srflx'));
    assert.ok(!seen[0].includes('192.168.1.5'), 'raddr must be scrubbed in the event');
  });

  test(`IPv4-mapped IPv6 private host is dropped; mapped public passes (${label})`, async () => {
    const { ctx } = fresh({ nonConfigurable });
    const pc = new ctx.RTCPeerConnection();
    const mappedPriv = 'a=candidate:9 1 udp 2122260223 ::ffff:192.168.1.5 54330 typ host generation 0';
    const mappedPub = 'a=candidate:10 1 udp 2122260223 ::ffff:203.0.113.7 54331 typ host generation 0';
    await pc.setLocalDescription({ type: 'offer', sdp: baseSdp([mappedPriv, mappedPub]) });
    assert.ok(!pc._local.sdp.includes('::ffff:192.168.1.5'), 'mapped private IPv6 leaked');
    assert.ok(pc._local.sdp.includes('::ffff:203.0.113.7'), 'mapped public IPv6 must be kept');
  });

  test(`a leaked private candidate string read via RTCIceCandidate is sanitized (${label})`, () => {
    const { ctx } = fresh({ nonConfigurable });
    const c = new ctx.RTCIceCandidate({ candidate: HOST_PRIVATE.replace('a=', '') });
    assert.ok(!c.candidate.includes('192.168.1.5'), 'RTCIceCandidate.candidate still exposes the private host');
  });
}

test('shield reports that it installed and counts filtering (diagnostics only)', async () => {
  const { win, ctx } = fresh();
  const pc = new ctx.RTCPeerConnection();
  await pc.createOffer();
  assert.ok(win.__lwmadeFpRtcPatched === true || win.__lwmadeFpRtcPatched === 'proto' || win.__lwmadeFpRtcPatched, 'shield did not report installed');
});

test('installing the shield twice does not double-wrap or break createOffer', async () => {
  const { win, ctx } = fresh();
  vm.runInContext(SHIELD_SRC, ctx);   // second injection (e.g. doc-start + evaluateJavascript)
  const pc = new ctx.RTCPeerConnection();
  const offer = await pc.createOffer();
  assert.ok(!offer.sdp.includes('192.168.1.5 54321'));
  assert.ok(offer.sdp.includes('203.0.113.7 61000'));
});
