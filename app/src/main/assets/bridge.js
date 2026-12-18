// Injected at document start into the AQSTR origin only. Provides a NIP-07 `window.nostr`
// backed by the user's NIP-55 signer app (Amber etc.), plus a few native helpers.
(function () {
  "use strict";
  if (window.aqstrApp) return;
  var port = window.aqstrNative; // androidx.webkit WebMessageListener, origin-restricted
  if (!port) return;

  var seq = 0;
  var pending = {};
  port.onmessage = function (e) {
    var msg;
    try { msg = JSON.parse(e.data); } catch (_) { return; }
    var p = pending[msg.id];
    if (!p) return;
    delete pending[msg.id];
    if (msg.error) p.reject(new Error(msg.error));
    else p.resolve(msg.result);
  };

  function call(method, params) {
    return new Promise(function (resolve, reject) {
      var id = ++seq;
      pending[id] = { resolve: resolve, reject: reject };
      port.postMessage(JSON.stringify({ id: id, method: method, params: params || {} }));
    });
  }

  var nostr = {
    getPublicKey: function () { return call("getPublicKey"); },
    signEvent: function (event) {
      return call("signEvent", {
        event: { kind: event.kind, created_at: event.created_at, tags: event.tags || [], content: event.content || "" },
      });
    },
    getRelays: function () { return Promise.resolve({}); },
  };
  Object.defineProperty(window, "nostr", { value: nostr, writable: false, configurable: false });

  window.aqstrApp = Object.freeze({
    platform: "android",
    version: "__APP_VERSION__",
    /** { configured, type: "external"|null, npub } */
    signerStatus: function () { return call("signerStatus"); },
    openSignerSettings: function () { return call("openSignerSettings"); },
    /** New-task alerts: { supported, enabled, allowed, token } */
    pushStatus: function () { return call("pushStatus"); },
    setPushEnabled: function (enabled) { return call("setPushEnabled", { enabled: !!enabled }); },
    openPushSettings: function () { return call("openPushSettings"); },
    share: function (data) { return call("share", data || {}); },
  });

  // The async Clipboard API is unreliable inside WebView; route writes through the app
  var clipboard = navigator.clipboard || {};
  try {
    clipboard.writeText = function (text) { return call("copy", { text: String(text) }); };
    if (!navigator.clipboard) Object.defineProperty(navigator, "clipboard", { value: clipboard });
  } catch (_) {}
})();
