/* LWMade extension-host shim — background page context.
 *
 * Implements the callback-style chrome.* surface a Manifest V2 background
 * page expects, backed by the Android host through the __lwmadeHost
 * JavaScript bridge. uBO's own webext.js promisifies these callback APIs,
 * so every method accepts an optional trailing callback and reports
 * failures through chrome.runtime.lastError, exactly like Chrome.
 *
 * Host config (injected before this script):
 *   window.__lwmadeConfig = { origin, id, manifest, messages }
 */
(function () {
'use strict';
if (window.__lwmadeShimInstalled) { return; }
window.__lwmadeShimInstalled = true;
console.warn('[lwmade] shim installed');

var cfg = window.__lwmadeConfig || {};
var ORIGIN = cfg.origin || 'https://lwmade.ubo';
var EXT_ID = cfg.id || '';
var MANIFEST = cfg.manifest || {};
var MESSAGES = cfg.messages || {};

var pending = new Map();
var seq = 0;

function bridgeSend(kind, payload) {
    window.__lwmadeHost.postMessage(JSON.stringify({ kind: kind, payload: payload || {} }));
}

function bridgeCall(kind, payload, callback) {
    var id = ++seq;
    if (callback) { pending.set(id, callback); }
    window.__lwmadeHost.postMessage(JSON.stringify({ id: id, kind: kind, payload: payload || {} }));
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

/* Event objects ----------------------------------------------------------- */

var pendingTabEvents = [];
var pendingFlushRetries = 0;
function tryDispatchWatched(name, args) {
    var ev = eventRegistry.get(name);
    if (!ev) { return true; }
    var fns = ev.__listeners();
    if (fns.length === 0) { return false; }
    var ok = true;
    fns.forEach(function (fn) {
        try { fn.apply(null, args); } catch (e) { ok = false; console.error(e); }
    });
    return ok;
}
function flushPendingTabEvents() {
    if (pendingTabEvents.length === 0) { return; }
    var remaining = [];
    for (var i = 0; i < pendingTabEvents.length; i++) {
        var pendingEvent = pendingTabEvents[i];
        if (!tryDispatchWatched(pendingEvent.name, pendingEvent.args)) {
            remaining.push(pendingEvent);
        }
    }
    pendingTabEvents = remaining;
    if (remaining.length !== 0 && pendingFlushRetries < 240) {
        pendingFlushRetries++;
        setTimeout(flushPendingTabEvents, 250);
    }
}
var eventRegistry = new Map();

function makeEvent(name) {
    var listeners = [];
    var ev = {
        addListener: function (fn) {
            if (typeof fn === 'function' && listeners.indexOf(fn) === -1) { listeners.push(fn); }
            if (name.indexOf('tabs.') === 0 || name.indexOf('webNavigation.') === 0) {
                console.warn('[lwmade] listen ' + name + ' count=' + listeners.length);
                if (pendingTabEvents.length !== 0) {
                    pendingFlushRetries = 0;
                    flushPendingTabEvents();
                }
            }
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
    eventRegistry.set(name, ev);
    return ev;
}

window.__lwmadeDispatch = function (name, argsJson) {
    var ev = eventRegistry.get(name);
    if (!ev) { return; }
    var watched = name.indexOf('webNavigation.') === 0 || name.indexOf('tabs.') === 0;
    if (watched) {
        console.warn('[lwmade] dispatch ' + name + ' listeners=' + ev.__listeners().length);
    }
    var args;
    try { args = JSON.parse(argsJson); } catch (e) { return; }
    if (watched) {
        // Queue tab/navigation events until they dispatch cleanly. A
        // dropped (or mid-initialization failed) onCommitted leaves
        // the tab behind-the-scene (allow-all) in uBO; the handlers
        // are idempotent for replays, so retry until success instead
        // of assuming the first attempt landed.
        if (!tryDispatchWatched(name, args)) {
            pendingTabEvents.push({ name: name, args: args });
            if (pendingTabEvents.length > 128) { pendingTabEvents.shift(); }
            pendingFlushRetries = 0;
            setTimeout(flushPendingTabEvents, 250);
        }
        return;
    }
    ev.__dispatch(args);
};

/* Callback-API helper ----------------------------------------------------- */

// Builds a chrome-style method: pops a trailing callback, forwards the rest
// as payload (mapped), and invokes callback(result) with lastError set
// during the call on failure. The host returns one JSON value per call.
function apiMethod(kind, mapArgs) {
    return function () {
        var args = Array.prototype.slice.call(arguments);
        var cb = null;
        if (args.length !== 0 && typeof args[args.length - 1] === 'function') {
            cb = args.pop();
        }
        var payload = mapArgs ? mapArgs(args) : args;
        bridgeCall(kind, payload, cb ? function (value) { cb(value); } : null);
    };
}

/* Ports ------------------------------------------------------------------- */

var ports = new Map();

function makePort(portId, name, sender) {
    var onMessage = makeEvent('port:' + portId + ':message');
    var onDisconnect = makeEvent('port:' + portId + ':disconnect');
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

var runtimeOnConnect = makeEvent('runtime.onConnect');
var runtimeOnMessage = makeEvent('runtime.onMessage');
var runtimeOnUpdateAvailable = makeEvent('runtime.onUpdateAvailable');

window.__lwmadeRuntimeMessage = function (messageJson, senderJson, requestId) {
    var message, sender;
    try {
        message = JSON.parse(messageJson);
        sender = JSON.parse(senderJson);
    } catch (e) { return; }
    var responded = false;
    var sendResponse = function (value) {
        if (responded) { return; }
        responded = true;
        bridgeSend('runtimeMessageResponse', { requestId: requestId, value: value });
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
    getManifest: function () { return JSON.parse(JSON.stringify(MANIFEST)); },
    getURL: getURL,
    getMessage: getMessage,
    reload: function () { bridgeSend('runtime.reload', {}); },
    onConnect: runtimeOnConnect,
    onMessage: runtimeOnMessage,
    onUpdateAvailable: runtimeOnUpdateAvailable,
    connect: function (connectInfo) {
        var name = (connectInfo && connectInfo.name) || '';
        var portId = 'bg-self-' + (++seq);
        var port = makePort(portId, name, { id: EXT_ID, url: getURL('background.html') });
        port.disconnect = function () { ports.delete(portId); };
        return port;
    },
    sendMessage: function () {
        var args = Array.prototype.slice.call(arguments);
        var cb = null;
        if (args.length !== 0 && typeof args[args.length - 1] === 'function') { cb = args.pop(); }
        bridgeCall('runtimeSendMessage', { message: args[0] }, cb);
    }
};

/* storage ----------------------------------------------------------------- */

var storageOnChanged = makeEvent('storage.onChanged');
(function () {
    var addListener = storageOnChanged.addListener;
    var removeListener = storageOnChanged.removeListener;
    storageOnChanged.addListener = function (fn) {
        addListener(fn);
        // The host only pushes change events (which can carry multi-MB
        // values) when something is actually listening.
        bridgeSend('storage.onChangedListener', { active: true });
    };
    storageOnChanged.removeListener = function (fn) {
        removeListener(fn);
        bridgeSend('storage.onChangedListener', { active: storageOnChanged.hasListeners() });
    };
})();
window.__lwmadeStorageChanged = function (changesJson, areaName) {
    var changes;
    try { changes = JSON.parse(changesJson); } catch (e) { return; }
    storageOnChanged.__dispatch([changes, areaName]);
};

function storageArea(area) {
    return {
        QUOTA_BYTES: 10485760,
        get: apiMethod(area + '.get', function (args) { return { keys: args[0] === undefined ? null : args[0] }; }),
        set: function () {
            var args = Array.prototype.slice.call(arguments);
            var cb = null;
            if (args.length !== 0 && typeof args[args.length - 1] === 'function') {
                cb = args.pop();
            }
            var items = (args[0] && typeof args[0] === 'object') ? args[0] : {};
            // uBO mirrors its whole compiled/selfie cache into storage.local
            // on the boot path and awaits the write. Multi-MB values crossing
            // the bridge make the host re-serialize its entire store per set
            // (quadratic — minutes on slow hardware) and stall first boot.
            // The page-side fast cache (IndexedDB) still holds these values
            // for the session, so not persisting oversized ones is safe:
            // they are simply re-fetched/recompiled on a later boot.
            var kept = {};
            var dropped = [];
            var keys = Object.keys(items);
            for (var i = 0; i < keys.length; i++) {
                var key = keys[i];
                var serialized;
                try { serialized = JSON.stringify(items[key]); } catch (e) { serialized = undefined; }
                var size = serialized === undefined ? 0 : serialized.length;
                if (size > 1000000) {
                    dropped.push(key + '=' + size);
                } else {
                    kept[key] = items[key];
                }
            }
            if (dropped.length !== 0) {
                console.warn('[lwmade] storage.set not persisting oversized values: ' + dropped.join(', '));
            }
            if (Object.prototype.hasOwnProperty.call(items, 'availableFilterLists')) {
                // uBO persists this from loadFilterLists onDone, right
                // after freeze() — the engine-ready signal.
                window.__lwmadeEngineReady = true;
            }
            bridgeCall(area + '.set', { items: kept }, cb ? function (value) { cb(value); } : null);
        },
        remove: apiMethod(area + '.remove', function (args) { return { keys: args[0] }; }),
        clear: apiMethod(area + '.clear', function () { return {}; }),
        getBytesInUse: apiMethod(area + '.getBytesInUse', function (args) {
            return { keys: typeof args[0] === 'string' || Array.isArray(args[0]) ? args[0] : null };
        })
    };
}

/* webRequest -------------------------------------------------------------- */

var ResourceType = {
    MAIN_FRAME: 'main_frame',
    SUB_FRAME: 'sub_frame',
    STYLESHEET: 'stylesheet',
    SCRIPT: 'script',
    IMAGE: 'image',
    FONT: 'font',
    OBJECT: 'object',
    XMLHTTPREQUEST: 'xmlhttprequest',
    PING: 'ping',
    MEDIA: 'media',
    OTHER: 'other'
};

var wrListeners = { onBeforeRequest: [], onHeadersReceived: [], onCompleted: [], onErrorOccurred: [], onBeforeRedirect: [], onAuthRequired: [], onResponseStarted: [] };

function matchPattern(pattern, url) {
    if (pattern === '<all_urls>') { return url.indexOf('http://') === 0 || url.indexOf('https://') === 0; }
    var pIdx = pattern.indexOf('://');
    if (pIdx === -1) { return false; }
    var pScheme = pattern.slice(0, pIdx);
    var rest = pattern.slice(pIdx + 3);
    var slash = rest.indexOf('/');
    var pHost = slash === -1 ? rest : rest.slice(0, slash);
    var pPath = slash === -1 ? '/*' : rest.slice(slash);
    var uIdx = url.indexOf('://');
    if (uIdx === -1) { return false; }
    var uScheme = url.slice(0, uIdx);
    if (pScheme !== '*' && pScheme !== uScheme) { return false; }
    var uRest = url.slice(uIdx + 3);
    var uSlash = uRest.indexOf('/');
    var uHost = uSlash === -1 ? uRest : uRest.slice(0, uSlash);
    var uPath = uSlash === -1 ? '/' : uRest.slice(uSlash);
    if (pHost === '*') { /* any host */ }
    else if (pHost.indexOf('*.') === 0) {
        var suffix = pHost.slice(2);
        if (uHost !== suffix && uHost.slice(-(suffix.length + 1)) !== '.' + suffix) { return false; }
    } else if (pHost !== uHost) { return false; }
    if (pPath.charAt(pPath.length - 1) === '*') {
        return uPath.indexOf(pPath.slice(0, -1)) === 0;
    }
    return uPath === pPath;
}

function filtersMatch(filters, details) {
    if (!filters) { return true; }
    if (Array.isArray(filters.types) && filters.types.indexOf(details.type) === -1) { return false; }
    if (Array.isArray(filters.urls)) {
        var matched = false;
        for (var i = 0; i < filters.urls.length; i++) {
            if (matchPattern(filters.urls[i], details.url)) { matched = true; break; }
        }
        if (!matched) { return false; }
    }
    return true;
}

function wrEvent(eventName) {
    return {
        addListener: function (fn, filters) {
            if (typeof fn !== 'function') { return; }
            wrListeners[eventName].push({ fn: fn, filters: filters || null });
            console.warn('[lwmade] wr listen ' + eventName + ' count=' + wrListeners[eventName].length);
            // NOTE: onHeadersReceived registration is NOT used as an
            // engine-ready signal: in this host it fires seconds before
            // freeze() has populated the filtering tries (observed
            // buckets=0), and pre-freeze allow verdicts get cached by
            // uBO's per-tab result cache. The availableFilterLists
            // storage write in loadFilterLists' onDone — issued right
            // after freeze() — is the only readiness signal.
        },
        removeListener: function (fn) {
            var list = wrListeners[eventName];
            for (var i = list.length - 1; i >= 0; i--) {
                if (list[i].fn === fn) { list.splice(i, 1); }
            }
        },
        hasListener: function (fn) {
            return wrListeners[eventName].some(function (e) { return e.fn === fn; });
        }
    };
}

// Synchronous decision entry point used by the host's interception path.
// Returns a JSON string: {"ready":bool,"cancel":bool}
function __lwmadeHostOf(u) {
    try { return new URL(u).hostname || '?'; } catch (e) { return '?'; }
}

window.__lwmadeWebRequest = function (detailsJson) {
    var details;
    try { details = JSON.parse(detailsJson); } catch (e) { return '{"ready":false,"cancel":false}'; }
    var list = wrListeners.onBeforeRequest;
    if (list.length === 0) { return '{"ready":false,"cancel":false}'; }
    if (window.__lwmadeEngineReady !== true) {
        // Engine not frozen yet. Answering now would let uBO cache
        // pre-ready allow verdicts in its per-tab result cache (keyed
        // by doc-host/type/url with no global invalidation on reload),
        // poisoning every later verdict for that key. Report
        // not-ready instead; the host suspend mirror holds
        // subresources until readiness flips.
        return '{"ready":false,"cancel":false}';
    }
    var cancel = false;
    var results = [];
    for (var i = 0; i < list.length; i++) {
        if (!filtersMatch(list[i].filters, details)) { continue; }
        var result;
        try { result = list[i].fn(details); } catch (e) { console.error(e); result = undefined; }
        if (details.tabId > 0) {
            if (typeof window.__lwmadeVobjCount !== 'number') { window.__lwmadeVobjCount = 0; }
            if (window.__lwmadeVobjCount < 10) {
                window.__lwmadeVobjCount++;
                try { console.warn('[lwmade-vobj] url=' + details.url + ' res=' + JSON.stringify(result)); } catch (e2) {}
            }
        }
        // uBO blocks many ad scripts via $redirect rules (e.g.
        // googlesyndication -> web_accessible_resources/noopjs): traffic
        // then returns { redirectUrl } instead of { cancel: true }. The
        // host cannot serve extension-resource redirects (no WAR
        // plumbing), and those redirects are block-equivalents for ad
        // scripts, so treat redirectUrl verdicts as blocks — matching
        // Chrome's first-decisive-verdict listener semantics.
        var isBlock = result && (result.cancel === true || typeof result.redirectUrl === 'string');
        results.push(result === undefined ? 'u' : (isBlock ? 'C' : 'o'));
        if (isBlock) { cancel = true; break; }
    }
    if (typeof window.__lwmadeVerdictLogCount !== 'number') { window.__lwmadeVerdictLogCount = 0; }
    if (window.__lwmadeVerdictLogCount < 8 || cancel) {
        window.__lwmadeVerdictLogCount++;
        console.warn('[lwmade] verdict tabId=' + details.tabId + ' type=' + details.type + ' listeners=' + list.length + ' results=' + results.join(',') + ' cancel=' + cancel + ' docHost=' + __lwmadeHostOf(details.documentUrl || '') + ' initHost=' + __lwmadeHostOf(details.initiator || ''));
    }
    // One-shot full-path diagnostic (tab-scoped verdicts only): dump the
    // page-store/cache/tab-context state and replay the exact traffic
    // objects. Logs land in logcat; removed once the root cause is known.
    if (!window.__lwmadeDiagDone && details.tabId > 0) {
        window.__lwmadeDiagDone = true;
        var dom = details;
        Promise.all([
            import(location.origin + '/js/background.js'),
            import(location.origin + '/js/static-net-filtering.js')
        ]).then(function (mods) {
            var ub = mods[0].default;
            var snfe = mods[1].default;
            var ps = ub.pageStores.get(dom.tabId);
            var tc = ub.tabContextManager.mustLookup(dom.tabId);
            var f = ub.filteringContext.fromWebrequestDetails(dom);
            var mrT = snfe.matchRequest(f);
            var fp = new (Object.getPrototypeOf(f).constructor)();
            fp.setDocOriginFromURL('https://example.com/');
            fp.setType('script');
            fp.setURL(dom.url);
            var mrP = snfe.matchRequest(fp);
            f.hostname = undefined; f.domain = undefined;
            f.docHostname = undefined; f.docDomain = undefined;
            var mrT2 = snfe.matchRequest(f);
            var fr = ps ? ps.filterRequest(f) : -99;
            var res = '';
            try {
                res = performance.getEntriesByType('resource')
                    .map(function (e) { return e.name; })
                    .filter(function (n) { return n.indexOf('static-net') !== -1; })
                    .join(',').slice(0, 120);
            } catch (e) {}
            console.warn('[lwmade-diag] ps=' + (ps ? 'y' : 'n') +
                ' notReady=' + snfe.notReady +
                ' buckets=' + (snfe.bitsToBucket ? snfe.bitsToBucket.size : '?') +
                ' rawURL=' + tc.rawURL + ' tabSw=' + tc.getNetFilteringSwitch() +
                ' fT[url=' + f.url + ' hn=' + f.getHostname() + ' dom=' + f.getDomain() +
                ' docO=' + f.docOrigin + ' docHN=' + f.docHostname + ' docDom=' + f.getDocDomain() +
                ' method=' + f.method + ' frameId=' + f.frameId + ' docId=' + f.docId +
                ' alias=' + f.aliasURL + ' tabHN=' + f.tabHostname + ']' +
                ' mrT=' + mrT + ' mrP=' + mrP + ' mrT2=' + mrT2 + ' fr=' + fr +
                ' redir=' + f.redirectURL +
                ' frFilter=' + String(f.filter && f.filter.raw || '') +
                ' res=' + res);
        }).catch(function (e) {
            console.warn('[lwmade-diag] err=' + String(e && e.message || e).slice(0, 200));
        });
    }
    return JSON.stringify({ ready: true, cancel: cancel });
};

window.__lwmadeWebRequestNotify = function (eventName, detailsJson) {
    var list = wrListeners[eventName];
    if (!list || list.length === 0) { return; }
    var details;
    try { details = JSON.parse(detailsJson); } catch (e) { return; }
    list.forEach(function (entry) {
        if (!filtersMatch(entry.filters, details)) { return; }
        try { entry.fn(details); } catch (e) { console.error(e); }
    });
};

var webRequest = {
    ResourceType: ResourceType,
    MAX_HANDLER_BEHAVIOR_CHANGED_CALLS_PER_10_MINUTES: 100,
    handlerBehaviorChanged: function () { /* Host filtering is not rate-limited; nothing to do. */ },
    onBeforeRequest: wrEvent('onBeforeRequest'),
    onHeadersReceived: wrEvent('onHeadersReceived'),
    onCompleted: wrEvent('onCompleted'),
    onErrorOccurred: wrEvent('onErrorOccurred'),
    onBeforeRedirect: wrEvent('onBeforeRedirect'),
    onAuthRequired: wrEvent('onAuthRequired'),
    // Host never fires this (no response-started hook in the browser layer);
    // it exists so uBO's listener registration succeeds. Scriptlet
    // injection at response-start is therefore inert in this host.
    onResponseStarted: wrEvent('onResponseStarted'),
    // Deliberately absent: filterResponseData. uBO feature-detects it
    // (canFilterResponseData) and disables response-body filtering when it
    // is missing; pretending to support it would silently break pages.
};

/* tabs -------------------------------------------------------------------- */

var tabs = {
    get: apiMethod('tabs.get', function (args) { return { tabId: args[0] }; }),
    query: apiMethod('tabs.query', function (args) { return { queryInfo: args[0] || {} }; }),
    create: apiMethod('tabs.create', function (args) { return { createProperties: args[0] || {} }; }),
    update: apiMethod('tabs.update', function (args) { return { tabId: args[0], updateProperties: args[1] || {} }; }),
    remove: apiMethod('tabs.remove', function (args) { return { tabIds: args[0] }; }),
    reload: apiMethod('tabs.reload', function (args) {
        return { tabId: args[0], reloadProperties: args[1] || {} };
    }),
    move: apiMethod('tabs.move', function (args) { return { tabIds: args[0], moveProperties: args[1] || {} }; }),
    sendMessage: apiMethod('tabs.sendMessage', function (args) {
        return { tabId: args[0], message: args[1], options: args[2] || {} };
    }),
    executeScript: apiMethod('tabs.executeScript', function (args) {
        return { tabId: args[0], details: args[1] || {} };
    }),
    insertCSS: apiMethod('tabs.insertCSS', function (args) {
        return { tabId: args[0], details: args[1] || {} };
    }),
    removeCSS: apiMethod('tabs.removeCSS', function (args) {
        return { tabId: args[0], details: args[1] || {} };
    }),
    connect: function (tabId, connectInfo) {
        var name = (connectInfo && connectInfo.name) || '';
        var frameId = connectInfo && typeof connectInfo.frameId === 'number' ? connectInfo.frameId : 0;
        var portId = 'bg-tab-' + (++seq);
        var port = makePort(portId, name, null);
        bridgeSend('tabs.connect', { portId: portId, tabId: tabId, name: name, frameId: frameId });
        return port;
    },
    onCreated: makeEvent('tabs.onCreated'),
    onUpdated: makeEvent('tabs.onUpdated'),
    onRemoved: makeEvent('tabs.onRemoved'),
    onActivated: makeEvent('tabs.onActivated'),
    onHighlighted: makeEvent('tabs.onHighlighted'),
    onReplaced: makeEvent('tabs.onReplaced')
};

/* windows ----------------------------------------------------------------- */

var windowsApi = {
    WINDOW_ID_NONE: -1,
    get: apiMethod('windows.get', function (args) { return { windowId: args[0], getInfo: args[1] || {} }; }),
    getCurrent: apiMethod('windows.getCurrent', function (args) { return { getInfo: args[0] || {} }; }),
    create: apiMethod('windows.create', function (args) { return { createData: args[0] || {} }; }),
    update: apiMethod('windows.update', function (args) { return { windowId: args[0], updateInfo: args[1] || {} }; }),
    onCreated: makeEvent('windows.onCreated'),
    onRemoved: makeEvent('windows.onRemoved'),
    onFocusChanged: makeEvent('windows.onFocusChanged')
};

/* webNavigation ----------------------------------------------------------- */

var webNavigation = {
    onCommitted: makeEvent('webNavigation.onCommitted'),
    onCreatedNavigationTarget: makeEvent('webNavigation.onCreatedNavigationTarget'),
    onCompleted: makeEvent('webNavigation.onCompleted'),
    onDOMContentLoaded: makeEvent('webNavigation.onDOMContentLoaded'),
    onHistoryStateUpdated: makeEvent('webNavigation.onHistoryStateUpdated'),
    onReferenceFragmentUpdated: makeEvent('webNavigation.onReferenceFragmentUpdated'),
    onBeforeNavigate: makeEvent('webNavigation.onBeforeNavigate'),
    getFrame: apiMethod('webNavigation.getFrame', function (args) { return { details: args[0] || {} }; }),
    getAllFrames: apiMethod('webNavigation.getAllFrames', function (args) { return { tabId: args[0] }; })
};

/* alarms ------------------------------------------------------------------ */

var alarms = {
    create: apiMethod('alarms.create', function (args) {
        return typeof args[0] === 'string'
            ? { name: args[0], alarmInfo: args[1] || {} }
            : { name: '', alarmInfo: args[0] || {} };
    }),
    get: apiMethod('alarms.get', function (args) { return { name: args[0] }; }),
    getAll: apiMethod('alarms.getAll', function () { return {}; }),
    clear: apiMethod('alarms.clear', function (args) { return { name: args[0] }; }),
    clearAll: apiMethod('alarms.clearAll', function () { return {}; }),
    onAlarm: makeEvent('alarms.onAlarm')
};

/* browserAction ----------------------------------------------------------- */

var browserActionOnClicked = makeEvent('browserAction.onClicked');
var browserAction = {
    setBadgeText: apiMethod('browserAction.setBadgeText', function (args) { return { details: args[0] || {} }; }),
    setBadgeBackgroundColor: apiMethod('browserAction.setBadgeBackgroundColor', function (args) { return { details: args[0] || {} }; }),
    setBadgeTextColor: apiMethod('browserAction.setBadgeTextColor', function (args) { return { details: args[0] || {} }; }),
    setIcon: apiMethod('browserAction.setIcon', function (args) { return { details: args[0] || {} }; }),
    setTitle: apiMethod('browserAction.setTitle', function (args) { return { details: args[0] || {} }; }),
    onClicked: browserActionOnClicked
};

/* contextMenus ------------------------------------------------------------ */

var contextMenus = {
    create: function () {
        var args = Array.prototype.slice.call(arguments);
        var cb = null;
        if (args.length !== 0 && typeof args[args.length - 1] === 'function') { cb = args.pop(); }
        var props = args[0] || {};
        bridgeCall('contextMenus.create', { properties: props }, cb ? function (value) { cb(value); } : null);
        return props.id !== undefined ? props.id : null;
    },
    update: apiMethod('contextMenus.update', function (args) { return { id: args[0], properties: args[1] || {} }; }),
    remove: apiMethod('contextMenus.remove', function (args) { return { id: args[0] }; }),
    removeAll: apiMethod('contextMenus.removeAll', function (args) { return {}; }),
    onClicked: makeEvent('contextMenus.onClicked')
};

/* privacy ----------------------------------------------------------------- */

function privacySetting(settingName, defaultValue) {
    var stored = { set: false, value: defaultValue };
    return {
        get: apiMethod('privacy.get', function (args) {
            return { setting: settingName, details: args[0] || {} };
        }),
        set: apiMethod('privacy.set', function (args) {
            return { setting: settingName, details: args[0] || {} };
        }),
        clear: apiMethod('privacy.clear', function (args) {
            return { setting: settingName, details: args[0] || {} };
        })
    };
}

var privacy = {
    network: {
        networkPredictionEnabled: privacySetting('networkPredictionEnabled', true),
        webRTCIPHandlingPolicy: privacySetting('webRTCIPHandlingPolicy', 'default')
    },
    websites: {
        hyperlinkAuditingEnabled: privacySetting('hyperlinkAuditingEnabled', true)
    }
};

/* i18n / commands --------------------------------------------------------- */

var i18n = {
    getMessage: getMessage,
    getUILanguage: function () { return 'en'; },
    detectLanguage: function (text, cb) {
        if (typeof cb === 'function') {
            window.chrome.runtime.lastError = undefined;
            cb({ isReliable: false, languages: [] });
        }
    }
};

var commands = {
    onCommand: makeEvent('commands.onCommand')
    // No getAll: keyboard shortcuts are not surfaced by the host UI in this
    // release, so no commands are ever dispatched.
};

/* assemble ---------------------------------------------------------------- */

var storageLocal = storageArea('storage.local');

var chromeApi = {
    runtime: runtime,
    storage: {
        local: storageLocal,
        onChanged: storageOnChanged
        // sync/managed/session intentionally absent: uBO feature-detects them
        // and runs local-only, which is exactly what the host provides.
    },
    tabs: tabs,
    windows: windowsApi,
    webNavigation: webNavigation,
    webRequest: webRequest,
    alarms: alarms,
    browserAction: browserAction,
    contextMenus: contextMenus,
    privacy: privacy,
    i18n: i18n,
    commands: commands
};

window.chrome = chromeApi;
window.browser = chromeApi;
delete window.__lwmadeConfig;
})();
