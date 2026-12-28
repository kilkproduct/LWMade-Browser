/* LWMade extension-host shim — content-script context.
 *
 * Minimal chrome.* surface for content scripts: runtime messaging over
 * host-routed ports (the only channel uBO content scripts use), getURL,
 * and i18n. Everything else is deliberately absent — page-facing storage
 * or tab APIs would widen the main-world injection surface for no benefit.
 *
 * Host config (injected before this script):
 *   window.__lwmadeConfig = { origin, id, messages }
 */
(function () {
'use strict';
if (window.__lwmadeContentShimInstalled) { return; }
window.__lwmadeContentShimInstalled = true;

var cfg = window.__lwmadeConfig || {};
var ORIGIN = cfg.origin || 'https://lwmade.ubo';
var EXT_ID = cfg.id || '';
var MESSAGES = cfg.messages || {};

var pending = new Map();
var seq = 0;
var nonce = cfg.nonce || '';

function bridgeSend(kind, payload) {
    window.__lwmadeHost.postMessage(JSON.stringify({ kind: kind, payload: payload || {}, nonce: nonce }));
}

function bridgeCall(kind, payload, callback) {
    var id = ++seq;
    if (callback) { pending.set(id, callback); }
    window.__lwmadeHost.postMessage(JSON.stringify({ id: id, kind: kind, payload: payload || {}, nonce: nonce }));
}

window.__lwmadeReceive = function (id, resultJson) {
    var cb = pending.get(id);
    if (!cb) { return; }
    pending.delete(id);
    var result = null;
    try { result = JSON.parse(resultJson); } catch (e) { result = null; }
    if (result && result.ok) {
        window.chrome.runtime.lastError = undefined;
        cb(result.value);
    } else {
        var message = (result && result.error) || 'extension host error';
        window.chrome.runtime.lastError = { message: message };
        try { cb(undefined); } finally { window.chrome.runtime.lastError = undefined; }
    }
};

/* Events ------------------------------------------------------------------ */

function makeEvent() {
    var listeners = [];
    return {
        addListener: function (fn) {
            if (typeof fn === 'function' && listeners.indexOf(fn) === -1) { listeners.push(fn); }
        },
        removeListener: function (fn) {
            var i = listeners.indexOf(fn);
            if (i >= 0) { listeners.splice(i, 1); }
        },
        hasListener: function (fn) { return listeners.indexOf(fn) !== -1; },
        hasListeners: function () { return listeners.length !== 0; },
        __listeners: function () { return listeners.slice(); },
        __dispatch: function (args) {
            listeners.slice().forEach(function (fn) {
                try { fn.apply(null, args); } catch (e) { console.error(e); }
            });
        }
    };
}

var runtimeOnConnect = makeEvent();
var runtimeOnMessage = makeEvent();

/* Ports ------------------------------------------------------------------- */

var ports = new Map();

function makePort(portId, name, sender) {
    var onMessage = makeEvent();
    var onDisconnect = makeEvent();
    var disconnected = false;
    var port = {
        name: name,
        sender: sender,
        onMessage: onMessage,
        onDisconnect: onDisconnect,
        postMessage: function (message) {
            if (disconnected) { return; }
            bridgeSend('portMessage', { portId: portId, message: message });
        },
        disconnect: function () {
            if (disconnected) { return; }
            disconnected = true;
            bridgeSend('portDisconnect', { portId: portId });
            ports.delete(portId);
        },
        __markDisconnected: function () { disconnected = true; }
    };
    ports.set(portId, port);
    return port;
}

window.__lwmadePortConnect = function (portId, name, senderJson) {
    var sender = null;
    try { sender = JSON.parse(senderJson); } catch (e) { sender = null; }
    var port = makePort(portId, name, sender);
    runtimeOnConnect.__dispatch([port]);
};

window.__lwmadePortMessage = function (portId, messageJson) {
    var port = ports.get(portId);
    if (!port) { return; }
    var message;
    try { message = JSON.parse(messageJson); } catch (e) { return; }
    port.onMessage.__dispatch([message, port]);
};

window.__lwmadePortDisconnect = function (portId) {
    var port = ports.get(portId);
    if (!port) { return; }
    port.__markDisconnected();
    ports.delete(portId);
    port.onDisconnect.__dispatch([port]);
};

/* runtime ----------------------------------------------------------------- */

window.__lwmadeTabMessage = function (messageJson, senderJson, requestId) {
    var message, sender;
    try {
        message = JSON.parse(messageJson);
        sender = JSON.parse(senderJson);
    } catch (e) { return; }
    var responded = false;
    var sendResponse = function (value) {
        if (responded) { return; }
        responded = true;
        bridgeSend('tabMessageResponse', { requestId: requestId, value: value });
    };
    runtimeOnMessage.__listeners().forEach(function (fn) {
        try { fn(message, sender, sendResponse); } catch (e) { console.error(e); }
    });
};

function getURL(path) {
    var p = String(path === undefined || path === null ? '' : path);
    if (p === '') { return ORIGIN + '/'; }
    return ORIGIN + (p.charAt(0) === '/' ? p : '/' + p);
}

function getMessage(name, substitutions) {
    var entry = MESSAGES[name];
    if (!entry || typeof entry.message !== 'string') { return ''; }
    var out = entry.message;
    var subs = [];
    if (Array.isArray(substitutions)) { subs = substitutions; }
    else if (substitutions !== undefined && substitutions !== null) { subs = [substitutions]; }
    subs.forEach(function (sub, i) {
        out = out.split('$' + (i + 1)).join(String(sub));
    });
    return out.replace(/\$\$/g, '$');
}

var runtime = {
    id: EXT_ID,
    lastError: undefined,
    getURL: getURL,
    getMessage: getMessage,
    onConnect: runtimeOnConnect,
    onMessage: runtimeOnMessage,
    connect: function (connectInfo) {
        var name = (connectInfo && connectInfo.name) || '';
        var portId = 'content-' + (++seq) + '-' + Math.random().toString(36).slice(2, 10);
        var port = makePort(portId, name, null);
        bridgeSend('portConnect', { portId: portId, name: name });
        return port;
    },
    sendMessage: function () {
        var args = Array.prototype.slice.call(arguments);
        var cb = null;
        if (args.length !== 0 && typeof args[args.length - 1] === 'function') { cb = args.pop(); }
        bridgeCall('runtimeSendMessage', { message: args[0] }, cb);
    }
};

var i18n = {
    getMessage: getMessage,
    getUILanguage: function () { return 'en'; }
};

var chromeApi = {
    runtime: runtime,
    i18n: i18n
};

window.chrome = chromeApi;
window.browser = chromeApi;
delete window.__lwmadeConfig;
delete window.__lwmadeHostNonce;
})();
