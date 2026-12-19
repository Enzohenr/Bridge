# Plan por etapas

Cada etapa termina con un APK que Enzo instala y prueba en el S24.

| Etapa | Qué incluye | Prueba |
|---|---|---|
| 1 (v0.1) | App mínima, servicio, token cifrado, buzón con ETag (1 s activo / 5 s reposo), filtro de autor, repo privado obligatorio, `ping`, `help`, registro | `ping` ida y vuelta |
| 2 (v0.2) | Aparatos con tres niveles (Bloqueado / Escuchar / Interactuar), catálogo por aparato, Cortar todo, aparato de prueba `loop` | Bloqueado → Escuchar → Interactuar con el aparato de prueba |
| 3 | Bluetooth clásico (`rfcomm`): discover, open/read/write/close, reconexión. Programas de pasos (`seq`) | Pantalla conocida en la KTM + `restore` |
| 4 | BLE 1: escaneo, servicios, lectura | Aparato BLE de la casa |
| 5 | BLE 2: escritura y suscripción a avisos | Mismo aparato |
| 6 (v0.5) | Red local: mDNS + SSDP, ficha UPnP, puertos comunes, TCP/UDP/HTTP solo a IPs privadas, perfil red en Explorar | TV Sharp |
| Extra | "Timbre" GitHub → ntfy → app (aviso instantáneo, ahorra batería) | Medir demora |
| Extra | Subir archivos grandes al repo (capturas, registros) | Subir un registro |
| 7 | USB serial | Por definir |

Aparte, sin programar: capturas HCI de Bluetooth (Opciones de desarrollador) y PCAPdroid
para observar lo que hace la app oficial de un aparato.
