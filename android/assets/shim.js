// Ponte nativa do Patinete HUD (APK): substitui Web Bluetooth e GPS do
// navegador por implementações Android, mantendo a interface que o site usa.
(function () {
  if (window.__patineteNative) return;
  window.__patineteNative = true;
  var N = window.PatineteNative;
  var seq = 0, callbacks = {}, watches = {}, devices = {};

  function call(fn) {
    var args = Array.prototype.slice.call(arguments, 1);
    return new Promise(function (resolve, reject) {
      var id = 'cb' + (++seq);
      callbacks[id] = { resolve: resolve, reject: reject };
      args.push(id);
      try { N[fn].apply(N, args); } catch (e) { delete callbacks[id]; reject(e); }
    });
  }
  window.__pnCb = function (id, json) {
    var cb = callbacks[id]; if (!cb) return; delete callbacks[id];
    var r; try { r = JSON.parse(json); } catch (e) { r = { erro: 'resposta inválida' }; }
    if (r && r.erro) { var err = new Error(r.erro); err.name = r.nome || 'Error'; cb.reject(err); }
    else cb.resolve(r);
  };
  function b64ToBytes(b64) {
    var bin = atob(b64), out = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }
  function bytesToB64(bytes) {
    var bin = '';
    for (var i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
    return btoa(bin);
  }
  function uuid16(u) {
    if (typeof u === 'number') return ('0000' + u.toString(16)).slice(-4);
    u = String(u).toLowerCase();
    var m = u.match(/^0000([0-9a-f]{4})-0000-1000-8000-00805f9b34fb$/);
    return m ? m[1] : u;
  }

  function makeCharacteristic(dev, serviceUuid, charUuid) {
    var listeners = [];
    var ch = {
      uuid: charUuid,
      properties: { write: true, writeWithoutResponse: true, notify: true },
      value: null,
      _listeners: listeners,
      addEventListener: function (type, fn) { if (type === 'characteristicvaluechanged') listeners.push(fn); },
      removeEventListener: function (type, fn) {
        var i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1);
      },
      startNotifications: function () {
        return call('bleStartNotify', dev.id, serviceUuid, charUuid).then(function () { return ch; });
      },
      stopNotifications: function () { return Promise.resolve(ch); },
      writeValue: function (data) { return write(data, false); },
      writeValueWithoutResponse: function (data) { return write(data, true); },
      writeValueWithResponse: function (data) { return write(data, false); }
    };
    function write(data, semResposta) {
      var bytes = data instanceof Uint8Array ? data : new Uint8Array(data.buffer || data);
      return call('bleWrite', dev.id, serviceUuid, charUuid, bytesToB64(bytes), semResposta ? 1 : 0)
        .then(function () { return undefined; });
    }
    dev._chars[serviceUuid + '/' + charUuid] = ch;
    return ch;
  }
  function makeDevice(info) {
    if (devices[info.id]) { devices[info.id].name = info.name || devices[info.id].name; return devices[info.id]; }
    var listeners = [];
    var dev = {
      id: info.id, name: info.name || 'DNTOO SCOOTER',
      _chars: {}, _services: {}, _listeners: listeners,
      addEventListener: function (type, fn) { if (type === 'gattserverdisconnected') listeners.push(fn); },
      removeEventListener: function (type, fn) {
        var i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1);
      },
      gatt: {
        connected: false,
        connect: function () {
          return call('bleConnect', dev.id).then(function (r) {
            dev.gatt.connected = true;
            dev._services = {};
            (r.services || []).forEach(function (s) {
              dev._services[uuid16(s.uuid)] = {
                uuid: s.uuid,
                getCharacteristic: function (cu) {
                  var c = uuid16(cu);
                  if ((s.chars || []).map(uuid16).indexOf(c) < 0)
                    return Promise.reject(new Error('característica não encontrada: ' + c));
                  return Promise.resolve(makeCharacteristic(dev, uuid16(s.uuid), c));
                }
              };
            });
            return {
              device: dev, connected: true,
              getPrimaryService: function (su) {
                var s = dev._services[uuid16(su)];
                return s ? Promise.resolve(s)
                         : Promise.reject(new Error('serviço não encontrado: ' + uuid16(su)));
              },
              disconnect: function () { dev.gatt.disconnect(); }
            };
          });
        },
        disconnect: function () {
          dev.gatt.connected = false;
          try { N.bleDisconnect(dev.id); } catch (e) {}
        }
      }
    };
    devices[info.id] = dev;
    return dev;
  }

  Object.defineProperty(navigator, 'bluetooth', {
    configurable: true,
    value: {
      requestDevice: function () {
        return call('bleRequestDevice').then(makeDevice);
      },
      getDevices: function () {
        return call('bleGetDevices').then(function (r) {
          return (r.devices || []).map(makeDevice);
        });
      },
      getAvailability: function () { return Promise.resolve(true); }
    }
  });

  function posObj(p) {
    return {
      coords: {
        latitude: p.lat, longitude: p.lng, accuracy: p.acc || 10,
        altitude: p.alt || null, speed: (p.speed == null ? null : p.speed),
        heading: (p.heading == null ? null : p.heading)
      },
      timestamp: p.t || Date.now()
    };
  }
  var watchSeq = 0;
  Object.defineProperty(navigator, 'geolocation', {
    configurable: true,
    value: {
      watchPosition: function (success, error) {
        var id = ++watchSeq;
        watches[id] = { success: success, error: error };
        try { N.gpsWatch(id); } catch (e) { if (error) error({ code: 2, message: String(e) }); }
        return id;
      },
      clearWatch: function (id) {
        delete watches[id];
        try { N.gpsClear(id); } catch (e) {}
      },
      getCurrentPosition: function (success, error) {
        call('gpsCurrent').then(function (p) { success(posObj(p)); },
          function (e) { if (error) error({ code: 2, message: e.message }); });
      }
    }
  });
  // Permissão de localização já concedida no Android: o site inicia o rastreio sozinho.
  if (navigator.permissions && navigator.permissions.query) {
    var origQuery = navigator.permissions.query.bind(navigator.permissions);
    navigator.permissions.query = function (desc) {
      if (desc && desc.name === 'geolocation')
        return Promise.resolve({ state: 'granted', onchange: null,
          addEventListener: function () {}, removeEventListener: function () {} });
      return origQuery(desc);
    };
  }

  window.__pnEvent = function (type, json) {
    var r; try { r = JSON.parse(json); } catch (e) { return; }
    if (type === 'notify') {
      var dev = devices[r.device]; if (!dev) return;
      var ch = dev._chars[uuid16(r.service) + '/' + uuid16(r.char)];
      if (!ch) return;
      var bytes = b64ToBytes(r.data);
      ch.value = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
      ch._listeners.slice().forEach(function (fn) { fn({ target: ch }); });
    } else if (type === 'disconnected') {
      var d = devices[r.device]; if (!d) return;
      d.gatt.connected = false;
      d._listeners.slice().forEach(function (fn) { fn({ target: d }); });
    } else if (type === 'gps') {
      var pos = posObj(r);
      Object.keys(watches).forEach(function (id) {
        try { watches[id].success(pos); } catch (e) {}
      });
    } else if (type === 'gpsErro') {
      Object.keys(watches).forEach(function (id) {
        if (watches[id].error) watches[id].error({ code: r.code || 2, message: r.erro || 'GPS indisponível' });
      });
    }
  };

  // Wake Lock: o serviço em primeiro plano + wake lock nativo já seguram o app.
  try {
    Object.defineProperty(navigator, 'wakeLock', {
      configurable: true,
      value: { request: function () {
        var lock = { released: false,
          release: function () { lock.released = true; return Promise.resolve(); },
          addEventListener: function () {}, removeEventListener: function () {} };
        return Promise.resolve(lock);
      } }
    });
  } catch (e) {}

  // Vibração nativa (padrões do alarme/avisos).
  navigator.vibrate = function (pattern) {
    try { N.vibrar(JSON.stringify(pattern)); return true; } catch (e) { return false; }
  };

  // Lanterna do alarme via câmera nativa (o WebView não expõe torch).
  if (!navigator.mediaDevices) navigator.mediaDevices = {};
  navigator.mediaDevices.getUserMedia = function () {
    var track = {
      kind: 'video', readyState: 'live',
      applyConstraints: function (c) {
        var torch = false;
        try { torch = !!(c && c.advanced && c.advanced[0] && c.advanced[0].torch); } catch (e) {}
        return call('lanterna', torch ? 1 : 0).then(function () { return undefined; });
      },
      stop: function () { try { N.lanterna(0, 'cb0'); } catch (e) {} },
      getCapabilities: function () { return { torch: true }; }
    };
    return Promise.resolve({
      getVideoTracks: function () { return [track]; },
      getTracks: function () { return [track]; }
    });
  };

  // Compartilhar JPEG pelo menu do Android.
  navigator.canShare = function (data) { return !!(data && data.files && data.files.length); };
  navigator.share = function (data) {
    if (data && data.files && data.files.length) {
      var f = data.files[0];
      return f.arrayBuffer().then(function (buf) {
        return call('compartilharArquivo', f.name || 'trajeto.jpg',
          f.type || 'image/jpeg', bytesToB64(new Uint8Array(buf)), data.text || '');
      }).then(function () { return undefined; });
    }
    return call('compartilharTexto', (data && data.title) || '', (data && data.text) || '')
      .then(function () { return undefined; });
  };

  window.PatineteHUDApp = {
    nativo: true,
    verificarAtualizacao: function () { try { N.verificarAtualizacao(); } catch (e) {} }
  };
})();
