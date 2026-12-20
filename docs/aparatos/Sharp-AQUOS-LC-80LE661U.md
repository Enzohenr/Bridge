# Sharp AQUOS LC-80LE661U (TV)

Hoja técnica en construcción, armada con Bridge 0.5 (red local) el 20-12-2026.

| Dato | Valor |
|---|---|
| Tipo | TV (80 pulgadas) |
| Software | 2.23 (respuesta a `SWVN1`) |
| Anuncios en el Wi-Fi | Solo SSDP/UPnP: `MediaRenderer:1` (renderizador DLNA "AQUOS", pila Intel, chip Realtek) |
| Puertos abiertos (lista común) | 80 (web, responde 403) y 10002 (control por IP de Sharp) |

## Control por IP (TCP 10002)
- No manda nada al conectarse y no pidió usuario ni clave.
- Mensaje = 4 letras de comando + 4 de parámetro (rellenas con espacios) + `\r`. Responde texto terminado en `\r`.

| Envío | Respuesta | Qué es |
|---|---|---|
| `POWR?   ` | `1` | Encendida |
| `MNRD1   ` | `LC80LE661U` | Modelo |
| `SWVN1   ` | `2.23` | Versión de software |
| `VOLM?   ` | `ERR` | Consulta de volumen no soportada así |
| `IAVD?   ` | `ERR` | Consulta de entrada no soportada así |
| `RCKY33  ` | `OK` | Tecla de control remoto: volumen + (verificado en pantalla) |
| `RCKY32  ` | `OK` | Tecla de control remoto: volumen − (verificado en pantalla) |

Pendiente: encendido desde apagado (`POWR1`), entradas, demás teclas `RCKY`.

## Junto a un Roku Streaming Stick 4K (ECP, puerto 8060)
Con "Control por apps móviles" en modo **Limitado**: `GET /query/active-app` responde; `GET /query/apps` → 403;
`POST /keypress/Home` → 403; `POST /launch/<id>` → 204 (abre la app). Para teclas hace falta el modo Predeterminado.
