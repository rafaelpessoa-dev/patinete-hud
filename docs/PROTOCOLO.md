# Protocolo Bluetooth — DNTOO / genéricos `A5/5A`

Documentação do protocolo usado pelo DNTOO SCOOTER BA92 e por patinetes
genéricos chineses com o mesmo esquema (app de fábrica "Lscooter"). Foi
decifrado a partir do comportamento do patinete real e do app original, e é
a base do Patinete HUD. Se o seu patinete anuncia `DNTOO SCOOTER` no
Bluetooth e expõe os serviços abaixo, provavelmente fala este protocolo.

## Serviços e características (BLE GATT)

| Função | Serviço | Característica | Direção |
|---|---|---|---|
| Telemetria (notify) | `FFE0` | `FFE4` | patinete → celular |
| Escrita de comandos | `FFE5` | `FFE9` | celular → patinete |

Fallback observado: em alguns exemplares a escrita também responde em
`FFE0`/`FFE9`. Assine as notificações de `FFE4` (com CCCD) e escreva em
`FFE9` (write ou write-without-response, o que a característica suportar).
Escritas devem ser serializadas: GATT não aceita escritas simultâneas.

## Pacotes

Todos os pacotes começam com `A5` (celular → patinete) ou `5A`
(patinete → celular), seguidos do comprimento total e do tipo. O checksum,
quando existe, é a **soma de todos os bytes anteriores & 0xFF**.

### Ajustes (celular → patinete) — 5 bytes

```
A5 05 02 MÁSCARA CHECKSUM
```

A máscara carrega **todas** as configurações de uma vez (não é um comando
por função):

```
0x80 | limite<<5 | km/h<<4 | partida<<3 | cruzeiro<<2 | trava<<1 | farol
```

| Bit | Campo | Significado |
|---|---|---|
| 7 | — | sempre 1 |
| 5 | limite | 1 = limite de velocidade removido/desbloqueado |
| 4 | unidade | 1 = km/h, 0 = mph |
| 3 | partida | 1 = sai do zero sem empurrar ("zero start"), 0 = precisa empurrão |
| 2 | cruzeiro | 1 = piloto automático/cruzeiro ativo |
| 1 | trava | 1 = patinete travado |
| 0 | farol | 1 = farol ligado |

Não há bits de marcha: **o modo de condução é somente leitura** (quem muda é
o botão físico do patinete).

### Leitura (celular → patinete) — 4 bytes, SEM checksum

```
A5 04 01 AA
```

> ⚠️ **Armadilha histórica:** enviar um 5º byte de checksum (`A5 04 01 AA 54`)
> faz o patinete interpretar o byte `AA` como máscara de ajustes
> (`AA` = limite + partida + trava, em mph). Resultado: ao conectar, o
> patinete travava, mudava para milhas e ativava a partida do zero sozinho.
> A leitura correta tem exatamente 4 bytes.

Na prática, nem a leitura é necessária ao conectar: o patinete emite
telemetria espontaneamente. O pacote de leitura também faz o patinete
**apitar**, então só envie se a telemetria parar (o Patinete HUD espera
mais de 2,5 s de silêncio).

### Telemetria (patinete → celular) — 15 bytes

```
5A 0F 01 BATERIA VEL(2) DIST_TOTAL(2) DIST_PARCIAL(2) SEGUNDOS(2) ESTADO FALHA CHECKSUM
```

| Bytes | Campo | Formato |
|---|---|---|
| 0 | `5A` | início |
| 1 | `0F` | comprimento (15) |
| 2 | `01` | tipo: telemetria |
| 3 | bateria | 0–100 (%) |
| 4–5 | velocidade | big-endian, ÷10 (na unidade configurada) |
| 6–7 | distância total | big-endian, ÷10 km — **vem zerado** nos exemplares testados |
| 8–9 | distância parcial | big-endian, ÷10 km — **vem zerado** nos exemplares testados |
| 10–11 | segundos | tempo de pilotagem do patinete |
| 12 | estado | byte de estado RX (abaixo) |
| 13 | falha | bits de falha (abaixo) |
| 14 | checksum | soma dos bytes 0–13 & 0xFF |

Como os campos de distância vêm zerados, o Patinete HUD calcula o parcial e
o odômetro integrando a velocidade no tempo.

### Resposta curta de ajuste (patinete → celular) — 5 bytes

```
5A 05 04 ESTADO CHECKSUM
```

Enviada após um pacote de ajustes, com o byte de estado já atualizado. É a
confirmação mais rápida de que o comando pegou; a telemetria seguinte também
confirma.

### Byte de estado RX

```
trava<<7 | km/h<<6 | farol<<5 | limite<<4 | partida<<3 | cruzeiro<<2 | marcha(bits 1–0)
```

Note que a ordem dos bits **não** é a mesma da máscara de envio. A marcha
ocupa os bits 1–0 (0–3) e é somente leitura. `mph` é a negação do bit 6.

### Códigos de falha (byte 13, um bit por falha)

| Bit | Falha |
|---|---|
| 0 | Comunicação com o controlador |
| 1 | Sensor Hall do motor |
| 2 | Acelerador |
| 3 | Controlador |
| 4 | Bateria com subtensão |
| 5 | Perda de fase do motor |
| 6 | Corte do freio |
| 7 | Outra |

## Lições aprendidas (para você não repetir nossos bugs)

1. **1 toque = exatamente 1 pacote.** Se a interface reabilitar os botões
   quando a telemetria volta, um clique fantasma/dedo apoiado dispara o
   segundo comando: dois bipes, farol liga e desliga. Trave novos comandos
   enquanto um aguarda confirmação e dê uma carência após confirmar.
2. **Nada ao conectar.** Só escute a telemetria espontânea. Qualquer byte
   errado no primeiro pacote vira ajuste indesejado (trava/milhas/partida).
3. **Leitura sem checksum** (ver armadilha acima).
4. **Não faça poll de leitura.** Leitura periódica = apito periódico, e
   leitura logo após um ajuste = segundo bipe por toque. A confirmação vem
   da resposta curta e da telemetria espontânea.
5. **Sincronize a interface com o estado RX**, não com o que você acha que
   enviou. Se o comando não confirmar, mostre o estado real.
6. **Travar só parado**: exija telemetria fresca e velocidade ≤ 3 km/h
   antes de enviar a trava.
7. **Nomes enganam**: o bit 3 já foi chamado de "ECO/SPORT" em versões
   antigas — é a partida. O "piloto automático" é cruzeiro. A marcha nunca
   muda pelo app porque não existe comando para isso.
