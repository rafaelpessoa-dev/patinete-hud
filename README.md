# Patinete HUD 🛴💙

Painel completo para patinetes elétricos **DNTOO** (testado no BA92) e modelos
genéricos que usam o mesmo protocolo Bluetooth `A5/5A` — aqueles que o app de
fábrica chama de "Lscooter". Nasceu porque o app original era limitado e o
código-fonte dele se perdeu; o protocolo foi decifrado e documentado em
[docs/PROTOCOLO.md](docs/PROTOCOLO.md).

> ⚠️ **Use por sua conta e risco.** Este projeto mexe com comandos reais do
> patinete (trava, limite de velocidade, partida). Teste parado, em local
> seguro, e respeite a legislação local de velocidade (no Brasil, a Resolução
> Contran 996/2023 limita autopropelidos a 32 km/h). Sem garantia de nenhum
> tipo — veja a [licença MIT](LICENSE).

## O que ele faz

- **Painel**: velocímetro (vários estilos), bateria, autonomia estimada em km
  e minutos (com consumo aprendido do seu uso real), parcial, média só em
  movimento, marcha (somente leitura) e os botões do patinete: farol, trava,
  cruzeiro, partida (empurrão/do zero), limite de velocidade e unidade
  km/h↔mph — sempre sincronizados com a telemetria real.
- **Mapa GPS** (OpenStreetMap): trajeto em alta precisão, cards das últimas
  10 sessões com foto do mapa + km/média/máxima/% de bateria, compartilhar o
  trajeto como JPEG, exportar GPX.
- **Odômetros e estatísticas**: total acumulado (protegido, sem botão de
  zerar), parcial zerável, km por semana/mês, gráfico de bateria das
  últimas 12h, lembrete de manutenção a cada 500 km.
- **Alarme anti-furto** com botão próprio: se mexerem no patinete travado, o
  celular apita alto, vibra e pisca a lanterna.
- **17 skins** que mudam cor, fonte e o tipo do velocímetro.
- **Backup na nuvem** (opcional): odômetro, parcial, autonomia, consumo e
  sessões salvos num Worker + KV gratuitos da Cloudflare.
- **APK Android** (opcional): o mesmo app dentro de um app nativo leve, com
  Bluetooth e GPS nativos e serviço em primeiro plano — registra o trajeto
  **com a tela apagada**, coisa que o navegador não permite. O conteúdo vem
  do site, então atualiza sozinho; o APK em si tem checagem de atualização.

## Estrutura do repositório

| Pasta | O que é |
|---|---|
| [`web/`](web/) | O PWA inteiro: um `index.html` com CSS/JS inline, service worker, manifest e Leaflet local |
| [`android/`](android/) | Projeto do APK (Java nativo, sem Gradle/AndroidX; build manual) |
| [`worker/`](worker/) | Worker da Cloudflare do backup na nuvem |
| [`docs/PROTOCOLO.md`](docs/PROTOCOLO.md) | O protocolo Bluetooth documentado |

## Como usar o PWA

Requer **Chrome no Android** (Web Bluetooth) e **HTTPS**.

1. Hospede a pasta `web/` em qualquer hospedagem estática gratuita
   (Cloudflare Pages, GitHub Pages, Netlify…).
2. Abra o endereço no Chrome do celular, toque em **CONECTAR PATINETE** e
   escolha o `DNTOO SCOOTER` na lista. Nas próximas vezes ele conecta direto
   no patinete conhecido.
3. Opcional: instale como app pelo menu do Chrome ("Adicionar à tela
   inicial").

Para testar local: `cd web && python3 -m http.server 8000` — mas Bluetooth
só funciona em HTTPS ou `localhost`, então o teste real é no celular com o
site publicado.

### Backup na nuvem (opcional)

1. Crie um namespace KV e um Worker na Cloudflare (plano gratuito) com o
   código de [`worker/sync-worker.js`](worker/sync-worker.js), binding `DADOS`
   apontando para o seu KV.
2. Ajuste o CORS do Worker para o domínio do seu site.
3. No `web/index.html`, troque `https://SEU-WORKER.workers.dev/api/sync`
   pela URL do seu Worker.

Cada aparelho gera um **código de sincronização** (aba Sistema); os dados
ficam numa chave derivada dele. Guarde o código: com ele dá para recuperar
tudo em outro celular. O odômetro total na nuvem nunca anda para trás.

## Como compilar o APK

Pré-requisitos: JDK 17+ e Android SDK (platform 35, build-tools 35).

```bash
export JAVA_HOME=/caminho/do/jdk
export ANDROID_HOME=/caminho/do/android-sdk
cd android
# aponte o app para o SEU site publicado:
#   src/com/patinetehud/app/MainActivity.java  ->  SITE = "https://SEU-SITE.example/"
./build.sh
```

O `build.sh` compila, empacota e assina o APK. Na primeira vez ele gera uma
keystore própria (`patinete-hud.keystore` + senha em `keystore-senha.txt`) —
**guarde os dois e nunca os publique**: atualizações futuras só instalam por
cima se forem assinadas com a mesma chave. Eles já estão no `.gitignore`.

Atualização do APK: o app consulta `apk-version.json` no seu site; se houver
`versionCode` maior, baixa o APK novo e abre o instalador do Android (um
toque de confirmação). Detalhes em [android/README.md](android/README.md).

## Regras de ouro (não quebre)

1. **1 toque = exatamente 1 pacote de ajustes.** Versões antigas enviavam
   dois comandos por toque (dois bipes; o farol ligava e desligava). O app
   tem trava de comando aguardando confirmação, carência pós-confirmação e
   rejeição de clique fantasma para isso nunca voltar.
2. **Nada é enviado ao conectar** — só escuta da telemetria espontânea. A
   leitura só sai se a telemetria parar por mais de 2,5 s.
3. **A leitura tem 4 bytes, sem checksum** (`A5 04 01 AA`). Um 5º byte faz o
   patinete interpretar `AA` como máscara de ajustes: trava, muda para
   milhas e ativa partida do zero sozinho. Foi assim que aprendemos.

Detalhes completos em [docs/PROTOCOLO.md](docs/PROTOCOLO.md).

## Licença

[MIT](LICENSE) — use, copie e melhore, dando crédito. Leaflet é da equipe do
Leaflet (BSD-2-Clause, ver `web/vendor/LEAFLET-LICENSE.txt`); mapas ©
colaboradores do OpenStreetMap.
