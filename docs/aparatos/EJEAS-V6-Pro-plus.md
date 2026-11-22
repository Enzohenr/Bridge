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
- Botón de intercom (ranura A–E, por confirmar cuál): `01` pasa a `00` al apretar y vuelve a `01` solo 18,6 s después
  (busca al otro casco, no lo encuentra y desiste). Tiene avisos de voz.
- El canal se cortó una vez durante la ráfaga de botones (causa no identificada).

## Próximos pasos
- Confirmar qué letra se apretó y qué dijo la voz.
- Capturar con el registro HCI de Android lo que la app SafeRiding envía (preguntas/órdenes del protocolo).
