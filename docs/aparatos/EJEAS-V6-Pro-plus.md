# EJEAS V6 Pro+ (intercomunicador de casco)

Hoja técnica en construcción, armada con Bridge. Dirección: `00:12:6F:61:06:D2`.

## Lo que se sabe de fuentes públicas
- Botones: MOTOR/A (encender), B, C, D, E, Teléfono, Volumen +/−. A–E son las 5 "ranuras" de intercom
  (cada una empareja/conecta con un casco distinto; apretar la misma conecta/desconecta).
- App oficial: **SafeRiding** (Shenzhen EJEAS). Controla grupo de intercom, música, radio FM, apagado.
  No se encontró documentación pública del protocolo.

## Bluetooth
- Clase 0x418 (audio, audífonos). Tipo: clásico + LE. Batería informada a Android (80 % el 22-11-2026).
- Servicios: SPP (1101), HSP, A2DP fuente y receptor, AVRCP, HFP y HFP AG.
- **SPP abre sin problemas** (uuid 1101, seguro).

## Protocolo por el puerto serie (hipótesis)
Trama: `BB <tipo> <largo> <datos…largo> <xx> BB`. `xx` hasta ahora siempre `00` (¿control?).

Al abrir el canal manda solo 4 tramas en ~1 s (saludo/estado):
```
BB 01 06 | 00 s 00 04 00 00 | 00 BB    s = estado intercom (ver abajo)
BB 03 0A | 00 00 00 00 00 00 00 00 00 00 | 00 BB
BB 04 06 | 01 01 00 FC A3 BA | 00 BB
BB 0C 08 | 80 25 90 3D 00 FC A3 BA | 00 BB
```

| Tipo | Observado | Hipótesis |
|---|---|---|
| 01 | se repite cuando cambia el estado del intercom | estado; byte 2 = intercom (00 = buscando/activo, 01 = reposo) |
| 03 | 10 bytes en cero | ¿grupo/ranuras A–E sin conexión? |
| 04 | `01 01 00 FC A3 BA` | ¿dirección parcial / identificador? |
| 0C | `80 25 90 3D 00 FC A3 BA` | ¿versión / dirección? (`FC A3 BA` repetido con 04) |

## Pruebas (22-11-2026)
- Volumen +: no manda nada por SPP (va por AVRCP).
- Botón **B** (ranura de intercom B): `01` pasa a `00` al apretar y vuelve a `01` solo 18,6 s después
  (busca al otro casco, no lo encuentra y desiste). Tiene avisos de voz.
- Ranuras C–E y botón A (ícono de moto): varias pulsaciones dieron solo la trama `01` alternando 00/01,
  a veces en pares 01→00 separados ~3 s (deja una búsqueda y empieza otra). **La trama 01 no dice qué letra**:
  solo "intercom ocupado/buscando" (00) o "en reposo" (01). La letra quizá esté en la trama 03 (no se reenvía).
- Disposición física (foto 22-11-2026): B arriba izq., C abajo izq., E arriba der., D abajo der.,
  Teléfono (verde) y MOTOR/A (ícono de moto) al centro, Vol − arriba y Vol + abajo, botón chico redondo arriba.
- El canal se cortó una vez durante la ráfaga de botones (causa no identificada).

## Próximos pasos
- Capturar con el registro HCI de Android lo que la app SafeRiding envía (preguntas/órdenes del protocolo).

## Exploración automática (05-12-2026, Bridge v0.4.3, nivel 2)
- Bridge reconoció solo el formato: abre/cierra BB, largo en pos. 2, tipo en pos. 1, 1 byte extra antes del cierre.
- **Hipótesis nueva:** trama 01, posición 6 = nivel de batería en barras: `04` con 80 % (22-11) y `03` con 50 % (05-12).
- Botones multimedia llegan por AVRCP (volumen −, pausa). Volumen desde el celular: el usuario no notó cambio.
- Devolverle sus tipos vacíos (`BB 01 00 00 BB`, `BB 03…`, `BB 04…`, `BB 0C…`): sin respuesta.
  Probable: las órdenes usan otros tipos o requieren el byte extra/datos. Siguiente: captura de SafeRiding o nivel 3.
- "AT" no lo entiende (lo que llegó fueron tramas 01 espontáneas).
- Barrido nivel 3 manual (05-12-2026): tipos 02, 05–0B, 0D–13 enviados vacíos (`BB tt 00 00 BB`), uno por uno con
  vigilancia. Ninguno respondió ni cortó la conexión. Tras 11–13 llegaron tramas 01 (estado intercom) que también
  aparecen solas cada ~5–15 s, así que probablemente no son respuesta. Conclusión: el V6 ignora órdenes vacías;
  probablemente exige datos, un byte de control correcto o tipos fuera de ese rango.
