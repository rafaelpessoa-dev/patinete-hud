package com.patinetehud.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Patinete HUD (APK): WebView com o site publicado + pontes nativas de
 * Bluetooth LE e GPS, para registrar com a tela apagada.
 */
public class MainActivity extends Activity {
    static final String SITE = "https://SEU-SITE.example/";
    static final String URL_VERSAO = SITE + "apk-version.json";
    static final int VERSION_CODE = 1;
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String shim = "";

    // BLE
    private BluetoothAdapter adapter;
    private BluetoothGatt gatt;
    private String gattAddress;
    private boolean bleConectado = false;
    private String cbConnect;
    private final List<String[]> filaEscrita = new ArrayList<>(); // service,char,b64,semResp,cb

    // GPS
    private LocationManager lm;
    private boolean gpsAtivo = false;
    private int gpsWatches = 0;
    private Location ultimaLocalizacao;

    private boolean servicoAtivo = false;
    private String cameraFlashId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        adapter = bm != null ? bm.getAdapter() : null;
        lm = getSystemService(LocationManager.class);
        shim = lerAsset("shim.js");

        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Color.parseColor("#050914"));
        web = new WebView(this);
        web.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        raiz.addView(web);
        setContentView(raiz);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setGeolocationEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " PatineteHUDApp/" + VERSION_CODE);
        web.addJavascriptInterface(new Ponte(), "PatineteNative");
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> request.grant(request.getResources()));
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    android.webkit.GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                injetarShim();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                injetarShim();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) {
                    view.loadDataWithBaseURL(null,
                            "<body style='background:#050914;color:#EAF6FF;font-family:sans-serif;"
                                    + "text-align:center;padding-top:40%'><h2>Sem internet</h2>"
                                    + "<p>O Patinete HUD precisa de conexão para carregar.</p>"
                                    + "<p><a style='color:#00C2FF;font-size:20px' href='" + SITE
                                    + "'>Tocar para tentar de novo</a></p></body>",
                            "text/html", "utf-8", null);
                }
            }
        });
        web.loadUrl(SITE);
        pedirPermissoes();
        ui.postDelayed(() -> verificarAtualizacao(false), 4000);
    }

    private String lerAsset(String nome) {
        try (InputStream in = getAssets().open(nome);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String linha;
            while ((linha = r.readLine()) != null) sb.append(linha).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private void injetarShim() {
        if (web != null && !shim.isEmpty()) web.evaluateJavascript(shim, null);
    }

    private void js(String codigo) {
        ui.post(() -> {
            if (web != null) web.evaluateJavascript(codigo, null);
        });
    }

    private void responder(String cb, JSONObject obj) {
        js("window.__pnCb&&window.__pnCb(" + JSONObject.quote(cb) + ","
                + JSONObject.quote(obj.toString()) + ")");
    }

    private void responderErro(String cb, String mensagem) {
        responderErro(cb, mensagem, "Error");
    }

    private void responderErro(String cb, String mensagem, String nome) {
        try {
            responder(cb, new JSONObject().put("erro", mensagem).put("nome", nome));
        } catch (Exception ignored) {
        }
    }

    private void evento(String tipo, JSONObject obj) {
        js("window.__pnEvent&&window.__pnEvent(" + JSONObject.quote(tipo) + ","
                + JSONObject.quote(obj.toString()) + ")");
    }

    // ---------- Permissões ----------
    private boolean tem(String permissao) {
        return checkSelfPermission(permissao) == PackageManager.PERMISSION_GRANTED;
    }

    private void pedirPermissoes() {
        List<String> faltam = new ArrayList<>();
        String[] lista = {
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.CAMERA
        };
        for (String p : lista) if (!tem(p)) faltam.add(p);
        if (!faltam.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Permissões do Patinete HUD")
                    .setMessage("Para funcionar, o app precisa de Bluetooth (conectar no patinete), "
                            + "localização precisa (desenhar o trajeto), notificações (aviso de registro "
                            + "com a tela apagada) e câmera (lanterna do alarme anti-furto).")
                    .setPositiveButton("Continuar", (d, w) ->
                            requestPermissions(faltam.toArray(new String[0]), 1))
                    .setNegativeButton("Agora não", null)
                    .show();
        } else {
            pedirLocalizacaoSegundoPlano();
        }
    }

    private void pedirLocalizacaoSegundoPlano() {
        if (Build.VERSION.SDK_INT >= 29 && tem(Manifest.permission.ACCESS_FINE_LOCATION)
                && !tem(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            new AlertDialog.Builder(this)
                    .setTitle("Localização o tempo todo")
                    .setMessage("Para registrar o trajeto com a tela apagada, escolha "
                            + "\"Permitir o tempo todo\" na próxima tela.")
                    .setPositiveButton("Continuar", (d, w) -> requestPermissions(
                            new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 2))
                    .setNegativeButton("Agora não", null)
                    .show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int codigo, String[] permissoes, int[] resultados) {
        super.onRequestPermissionsResult(codigo, permissoes, resultados);
        if (codigo == 1) pedirLocalizacaoSegundoPlano();
    }

    // ---------- Serviço em primeiro plano ----------
    private void atualizarServico() {
        boolean precisa = bleConectado || gpsWatches > 0;
        if (precisa && !servicoAtivo) {
            servicoAtivo = true;
            Intent i = new Intent(this, HudService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } else if (!precisa && servicoAtivo) {
            servicoAtivo = false;
            stopService(new Intent(this, HudService.class));
        }
    }

    // ---------- BLE ----------
    private SharedPreferences prefs() {
        return getSharedPreferences("patinete", MODE_PRIVATE);
    }

    private void escanear(String cb) {
        if (adapter == null || !adapter.isEnabled()) {
            responderErro(cb, "Bluetooth desligado", "NotFoundError");
            return;
        }
        if (!tem(Manifest.permission.BLUETOOTH_SCAN)) {
            pedirPermissoes();
            responderErro(cb, "Permissão de Bluetooth negada", "NotFoundError");
            return;
        }
        BluetoothLeScanner scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            responderErro(cb, "Scanner Bluetooth indisponível", "NotFoundError");
            return;
        }
        final boolean[] achou = {false};
        ScanCallback callback = new ScanCallback() {
            @Override
            public void onScanResult(int tipo, ScanResult resultado) {
                BluetoothDevice d = resultado.getDevice();
                String nome = null;
                try {
                    nome = d.getName();
                } catch (SecurityException ignored) {
                }
                if (nome == null && resultado.getScanRecord() != null)
                    nome = resultado.getScanRecord().getDeviceName();
                if (nome != null && (nome.startsWith("DNTOO") || nome.toUpperCase().contains("SCOOTER"))) {
                    if (achou[0]) return;
                    achou[0] = true;
                    try {
                        scanner.stopScan(this);
                    } catch (Exception ignored) {
                    }
                    prefs().edit().putString("endereco", d.getAddress())
                            .putString("nome", nome).apply();
                    try {
                        responder(cb, new JSONObject().put("id", d.getAddress()).put("name", nome));
                    } catch (Exception ignored) {
                    }
                }
            }

            @Override
            public void onScanFailed(int erro) {
                if (!achou[0]) responderErro(cb, "Falha na busca Bluetooth (" + erro + ")", "NotFoundError");
            }
        };
        try {
            scanner.startScan(callback);
        } catch (SecurityException e) {
            responderErro(cb, "Permissão de Bluetooth negada", "NotFoundError");
            return;
        }
        ui.postDelayed(() -> {
            if (!achou[0]) {
                achou[0] = true;
                try {
                    scanner.stopScan(callback);
                } catch (Exception ignored) {
                }
                responderErro(cb, "Patinete não encontrado. Ligue-o e tente de novo.", "NotFoundError");
            }
        }, 12000);
    }

    private UUID uuidDe(String curto) {
        if (curto.length() == 4)
            return UUID.fromString("0000" + curto + "-0000-1000-8000-00805f9b34fb");
        return UUID.fromString(curto);
    }

    private BluetoothGattCharacteristic caracteristica(String servico, String caract) {
        if (gatt == null) return null;
        BluetoothGattService s = gatt.getService(uuidDe(servico));
        return s == null ? null : s.getCharacteristic(uuidDe(caract));
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int novoEstado) {
            if (novoEstado == BluetoothProfile.STATE_CONNECTED) {
                bleConectado = true;
                atualizarServico();
                try {
                    g.requestMtu(247);
                } catch (Exception ignored) {
                }
                ui.postDelayed(() -> {
                    try {
                        g.discoverServices();
                    } catch (Exception ignored) {
                    }
                }, 600);
            } else if (novoEstado == BluetoothProfile.STATE_DISCONNECTED) {
                boolean estava = bleConectado;
                bleConectado = false;
                atualizarServico();
                if (cbConnect != null) {
                    responderErro(cbConnect, "Patinete desconectou ao conectar");
                    cbConnect = null;
                }
                if (estava && gattAddress != null) {
                    try {
                        evento("disconnected", new JSONObject().put("device", gattAddress));
                    } catch (Exception ignored) {
                    }
                }
                try {
                    g.close();
                } catch (Exception ignored) {
                }
                if (gatt == g) gatt = null;
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (cbConnect == null) return;
            String cb = cbConnect;
            cbConnect = null;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                responderErro(cb, "Não consegui ler os serviços do patinete");
                return;
            }
            try {
                JSONArray servicos = new JSONArray();
                for (BluetoothGattService s : g.getServices()) {
                    JSONArray chars = new JSONArray();
                    for (BluetoothGattCharacteristic c : s.getCharacteristics())
                        chars.put(c.getUuid().toString());
                    servicos.put(new JSONObject()
                            .put("uuid", s.getUuid().toString()).put("chars", chars));
                }
                responder(cb, new JSONObject().put("services", servicos));
            } catch (Exception e) {
                responderErro(cb, e.getMessage());
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] valor) {
            notificar(c, valor);
        }

        @Deprecated
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < 33) notificar(c, c.getValue());
        }

        private void notificar(BluetoothGattCharacteristic c, byte[] valor) {
            if (valor == null || gattAddress == null) return;
            try {
                evento("notify", new JSONObject()
                        .put("device", gattAddress)
                        .put("service", c.getService().getUuid().toString())
                        .put("char", c.getUuid().toString())
                        .put("data", Base64.encodeToString(valor, Base64.NO_WRAP)));
            } catch (Exception ignored) {
            }
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            String cb = null;
            synchronized (filaEscrita) {
                if (!filaEscrita.isEmpty()) cb = filaEscrita.remove(0)[4];
            }
            if (cb != null) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    try {
                        responder(cb, new JSONObject().put("ok", true));
                    } catch (Exception ignored) {
                    }
                } else {
                    responderErro(cb, "Falha ao escrever no patinete (" + status + ")");
                }
            }
            processarFilaEscrita();
        }
    };

    private void processarFilaEscrita() {
        String[] item;
        synchronized (filaEscrita) {
            if (filaEscrita.isEmpty() || filaEscrita.get(0)[5].equals("1")) return;
            item = filaEscrita.get(0);
            item[5] = "1";
        }
        BluetoothGattCharacteristic c = caracteristica(item[0], item[1]);
        if (c == null || gatt == null) {
            synchronized (filaEscrita) {
                filaEscrita.remove(item);
            }
            responderErro(item[4], "Patinete desconectado");
            processarFilaEscrita();
            return;
        }
        byte[] dados = Base64.decode(item[2], Base64.DEFAULT);
        int tipo = item[3].equals("1")
                ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        boolean ok;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                ok = gatt.writeCharacteristic(c, dados, tipo) == BluetoothGatt.GATT_SUCCESS;
            } else {
                c.setWriteType(tipo);
                c.setValue(dados);
                ok = gatt.writeCharacteristic(c);
            }
        } catch (SecurityException e) {
            ok = false;
        }
        if (!ok) {
            synchronized (filaEscrita) {
                filaEscrita.remove(item);
            }
            responderErro(item[4], "Falha ao enviar comando");
            processarFilaEscrita();
        } else if (tipo == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
            // Sem confirmação do rádio: libera a fila após um respiro curto.
            ui.postDelayed(() -> {
                synchronized (filaEscrita) {
                    filaEscrita.remove(item);
                }
                try {
                    responder(item[4], new JSONObject().put("ok", true));
                } catch (Exception ignored) {
                }
                processarFilaEscrita();
            }, 60);
        }
    }

    // ---------- GPS ----------
    private final LocationListener ouvinteGps = new LocationListener() {
        @Override
        public void onLocationChanged(Location loc) {
            ultimaLocalizacao = loc;
            try {
                evento("gps", posicaoJson(loc));
            } catch (Exception ignored) {
            }
        }

        @Override
        public void onProviderDisabled(String provider) {
            try {
                evento("gpsErro", new JSONObject().put("code", 2)
                        .put("erro", "GPS desligado no aparelho"));
            } catch (Exception ignored) {
            }
        }
    };

    private JSONObject posicaoJson(Location loc) throws Exception {
        return new JSONObject()
                .put("lat", loc.getLatitude())
                .put("lng", loc.getLongitude())
                .put("acc", loc.hasAccuracy() ? loc.getAccuracy() : 10)
                .put("alt", loc.hasAltitude() ? loc.getAltitude() : JSONObject.NULL)
                .put("speed", loc.hasSpeed() ? loc.getSpeed() : JSONObject.NULL)
                .put("heading", loc.hasBearing() ? loc.getBearing() : JSONObject.NULL)
                .put("t", loc.getTime());
    }

    private void iniciarGps() {
        if (gpsAtivo || lm == null) return;
        if (!tem(Manifest.permission.ACCESS_FINE_LOCATION)) {
            pedirPermissoes();
            return;
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, ouvinteGps,
                    Looper.getMainLooper());
            gpsAtivo = true;
            Location ultima = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (ultima != null) ultimaLocalizacao = ultima;
        } catch (Exception ignored) {
        }
    }

    private void pararGpsSeNinguemOlha() {
        if (gpsWatches <= 0 && gpsAtivo && lm != null) {
            try {
                lm.removeUpdates(ouvinteGps);
            } catch (Exception ignored) {
            }
            gpsAtivo = false;
        }
    }

    // ---------- Atualização do APK ----------
    void verificarAtualizacao(boolean manual) {
        new Thread(() -> {
            try {
                HttpURLConnection con = (HttpURLConnection) new URL(URL_VERSAO + "?t="
                        + System.currentTimeMillis()).openConnection();
                con.setConnectTimeout(8000);
                con.setReadTimeout(8000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(con.getInputStream(), "UTF-8"))) {
                    String linha;
                    while ((linha = r.readLine()) != null) sb.append(linha);
                }
                JSONObject v = new JSONObject(sb.toString());
                int codigo = v.optInt("versionCode", VERSION_CODE);
                String url = v.optString("url", SITE + "patinete-hud.apk");
                String notas = v.optString("notas", "");
                ui.post(() -> {
                    if (codigo > VERSION_CODE) {
                        new AlertDialog.Builder(this)
                                .setTitle("Nova versão do app")
                                .setMessage("Há uma atualização do Patinete HUD (versão "
                                        + v.optString("versionName", "") + ")."
                                        + (notas.isEmpty() ? "" : "\n\n" + notas)
                                        + "\n\nBaixar e instalar agora?")
                                .setPositiveButton("Baixar e instalar", (d, w) -> baixarApk(url))
                                .setNegativeButton("Depois", null)
                                .show();
                    } else if (manual) {
                        Toast.makeText(this, "O app já está na versão mais recente.",
                                Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                if (manual) ui.post(() -> Toast.makeText(this,
                        "Não consegui verificar atualização (sem internet?).",
                        Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private void baixarApk(String url) {
        Toast.makeText(this, "Baixando atualização...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                File dir = new File(getExternalFilesDir(null), "arquivos");
                if (!dir.exists()) dir.mkdirs();
                File destino = new File(dir, "patinete-hud.apk");
                HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
                con.setConnectTimeout(15000);
                con.setReadTimeout(60000);
                try (InputStream in = con.getInputStream();
                     FileOutputStream out = new FileOutputStream(destino)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                ui.post(() -> instalarApk(destino));
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this,
                        "Falha ao baixar a atualização: " + e.getMessage(),
                        Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void instalarApk(File arquivo) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("Permitir instalação")
                    .setMessage("Para instalar a atualização, permita que o Patinete HUD "
                            + "instale aplicativos nesta tela do Android.")
                    .setPositiveButton("Abrir configurações", (d, w) -> startActivity(
                            new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("Depois", null)
                    .show();
            return;
        }
        Uri uri = Uri.parse("content://com.patinetehud.app.files/" + arquivo.getName());
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    // ---------- Ponte JS ----------
    public class Ponte {
        @JavascriptInterface
        public void bleRequestDevice(String cb) {
            ui.post(() -> escanear(cb));
        }

        @JavascriptInterface
        public void bleGetDevices(String cb) {
            try {
                JSONArray lista = new JSONArray();
                String endereco = prefs().getString("endereco", null);
                if (endereco != null) {
                    lista.put(new JSONObject().put("id", endereco)
                            .put("name", prefs().getString("nome", "DNTOO SCOOTER")));
                }
                responder(cb, new JSONObject().put("devices", lista));
            } catch (Exception e) {
                responderErro(cb, e.getMessage());
            }
        }

        @JavascriptInterface
        public void bleConnect(String endereco, String cb) {
            ui.post(() -> {
                if (adapter == null) {
                    responderErro(cb, "Bluetooth indisponível");
                    return;
                }
                if (!tem(Manifest.permission.BLUETOOTH_CONNECT)) {
                    pedirPermissoes();
                    responderErro(cb, "Permissão de Bluetooth negada");
                    return;
                }
                if (gatt != null && endereco.equals(gattAddress) && bleConectado) {
                    // Já conectado: devolve os serviços de novo.
                    cbConnect = cb;
                    gattCallback.onServicesDiscovered(gatt, BluetoothGatt.GATT_SUCCESS);
                    return;
                }
                cbConnect = cb;
                gattAddress = endereco;
                BluetoothDevice d = adapter.getRemoteDevice(endereco);
                try {
                    gatt = d.connectGatt(MainActivity.this, false, gattCallback,
                            BluetoothDevice.TRANSPORT_LE);
                } catch (SecurityException e) {
                    cbConnect = null;
                    responderErro(cb, "Permissão de Bluetooth negada");
                }
                ui.postDelayed(() -> {
                    if (cb.equals(cbConnect)) {
                        cbConnect = null;
                        responderErro(cb, "Tempo esgotado ao conectar no patinete");
                    }
                }, 20000);
            });
        }

        @JavascriptInterface
        public void bleDisconnect(String endereco) {
            ui.post(() -> {
                if (gatt != null) {
                    try {
                        gatt.disconnect();
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void bleWrite(String endereco, String servico, String caract,
                             String dadosB64, int semResposta, String cb) {
            synchronized (filaEscrita) {
                filaEscrita.add(new String[]{servico, caract, dadosB64,
                        String.valueOf(semResposta), cb, "0"});
            }
            ui.post(MainActivity.this::processarFilaEscrita);
        }

        @JavascriptInterface
        public void bleStartNotify(String endereco, String servico, String caract, String cb) {
            ui.post(() -> {
                BluetoothGattCharacteristic c = caracteristica(servico, caract);
                if (c == null || gatt == null) {
                    responderErro(cb, "Característica de telemetria não encontrada");
                    return;
                }
                try {
                    gatt.setCharacteristicNotification(c, true);
                    BluetoothGattDescriptor desc = c.getDescriptor(CCCD);
                    if (desc != null) {
                        if (Build.VERSION.SDK_INT >= 33) {
                            gatt.writeDescriptor(desc,
                                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                        } else {
                            desc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                            gatt.writeDescriptor(desc);
                        }
                    }
                    responder(cb, new JSONObject().put("ok", true));
                } catch (Exception e) {
                    responderErro(cb, e.getMessage());
                }
            });
        }

        @JavascriptInterface
        public void gpsWatch(int id) {
            ui.post(() -> {
                gpsWatches++;
                iniciarGps();
                atualizarServico();
                if (ultimaLocalizacao != null) {
                    try {
                        evento("gps", posicaoJson(ultimaLocalizacao));
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public void gpsClear(int id) {
            ui.post(() -> {
                gpsWatches = Math.max(0, gpsWatches - 1);
                pararGpsSeNinguemOlha();
                atualizarServico();
            });
        }

        @JavascriptInterface
        public void gpsCurrent(String cb) {
            ui.post(() -> {
                iniciarGps();
                if (ultimaLocalizacao != null) {
                    try {
                        responder(cb, posicaoJson(ultimaLocalizacao));
                    } catch (Exception e) {
                        responderErro(cb, e.getMessage());
                    }
                } else {
                    responderErro(cb, "Aguardando sinal de GPS");
                }
            });
        }

        @JavascriptInterface
        public void vibrar(String padraoJson) {
            try {
                Vibrator v = getSystemService(Vibrator.class);
                if (v == null) return;
                if (padraoJson == null || padraoJson.equals("0")) {
                    v.cancel();
                    return;
                }
                JSONArray arr = new JSONArray(padraoJson.startsWith("[")
                        ? padraoJson : "[" + padraoJson + "]");
                long[] tempos = new long[arr.length()];
                for (int i = 0; i < arr.length(); i++) tempos[i] = arr.optLong(i, 0);
                if (tempos.length == 1) {
                    v.vibrate(VibrationEffect.createOneShot(tempos[0],
                            VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    v.vibrate(VibrationEffect.createWaveform(tempos, -1));
                }
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void lanterna(int ligar, String cb) {
            try {
                CameraManager cm = getSystemService(CameraManager.class);
                if (cameraFlashId == null) {
                    for (String id : cm.getCameraIdList()) {
                        Boolean flash = cm.getCameraCharacteristics(id)
                                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                        if (flash != null && flash) {
                            cameraFlashId = id;
                            break;
                        }
                    }
                }
                if (cameraFlashId == null) throw new Exception("Sem lanterna neste aparelho");
                cm.setTorchMode(cameraFlashId, ligar == 1);
                responder(cb, new JSONObject().put("ok", true));
            } catch (Exception e) {
                responderErro(cb, "Lanterna indisponível: " + e.getMessage());
            }
        }

        @JavascriptInterface
        public void compartilharArquivo(String nome, String tipo, String dadosB64,
                                        String texto, String cb) {
            new Thread(() -> {
                try {
                    File dir = new File(getExternalFilesDir(null), "arquivos");
                    if (!dir.exists()) dir.mkdirs();
                    String seguro = nome.replaceAll("[^A-Za-z0-9._-]", "_");
                    File destino = new File(dir, seguro);
                    try (FileOutputStream out = new FileOutputStream(destino)) {
                        out.write(Base64.decode(dadosB64, Base64.DEFAULT));
                    }
                    ui.post(() -> {
                        Uri uri = Uri.parse("content://com.patinetehud.app.files/" + seguro);
                        Intent i = new Intent(Intent.ACTION_SEND);
                        i.setType(tipo);
                        i.putExtra(Intent.EXTRA_STREAM, uri);
                        if (texto != null && !texto.isEmpty())
                            i.putExtra(Intent.EXTRA_TEXT, texto);
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "Compartilhar trajeto"));
                        try {
                            responder(cb, new JSONObject().put("ok", true));
                        } catch (Exception ignored) {
                        }
                    });
                } catch (Exception e) {
                    responderErro(cb, e.getMessage());
                }
            }).start();
        }

        @JavascriptInterface
        public void compartilharTexto(String titulo, String texto, String cb) {
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT, titulo);
                i.putExtra(Intent.EXTRA_TEXT, texto);
                startActivity(Intent.createChooser(i, "Compartilhar"));
                try {
                    responder(cb, new JSONObject().put("ok", true));
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public void verificarAtualizacao() {
            ui.post(() -> MainActivity.this.verificarAtualizacao(true));
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        // Não derruba BLE/GPS ao fechar a tela: o serviço segura o registro.
        super.onDestroy();
    }
}
