# Patinete HUD — APK Android

App nativo leve (Java, sem Gradle/AndroidX): WebView carrega
https://SEU-SITE.example/ e pontes JS (`assets/shim.js`) substituem
Web Bluetooth e GPS por implementações Android (BLE GATT + LocationManager),
mantendo a interface que o site já usa. Serviço em primeiro plano
(`HudService`, tipos location + connectedDevice, wake lock parcial) mantém
GPS/Bluetooth com a tela apagada, com notificação fixa
"Patinete HUD registrando trajeto".

## Build
```bash
cd android  # com JAVA_HOME e ANDROID_HOME definidos
./build.sh   # aapt2 + javac + d8 + zipalign + apksigner
```
Saída: `patinete-hud.apk` nesta pasta. Para o update automático, copie-o
para a raiz do seu site publicado.

## Assinatura
`patinete-hud.keystore` (alias `patinetehud`), senha em `keystore-senha.txt`
(não compartilhar). **Guardar os dois**: updates futuros só instalam por cima
se assinados com a mesma chave.

## Atualização
- Conteúdo web: atualiza sozinho (vem do site publicado).
- APK nativo: o app consulta `https://SEU-SITE.example/apk-version.json`
  ao abrir e pelo botão "VERIFICAR ATUALIZAÇÃO DO APP" na aba Sistema.
  Para lançar update nativo: subir `versionCode`/`versionName` no
  AndroidManifest e em `MainActivity.VERSION_CODE`, rodar `./build.sh`,
  copiar o APK para a raiz do site, atualizar `apk-version.json` com o
  novo versionCode e republicar o site. O app baixa o APK e abre o
  instalador do Android (um toque de confirmação do usuário).

## Limitações conhecidas
- Bluetooth/GPS reais precisam de validação no aparelho + patinete.
- Lanterna do alarme via Camera2 torch (ponte nativa); som do alarme segue
  no WebView (mediaPlaybackRequiresUserGesture desligado).
- Compartilhar JPEG via ACTION_SEND nativo.
