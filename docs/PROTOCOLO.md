# Protocolo v1

## Comando
Comentario en un issue del repo. Solo cuenta la **primera línea**:

```
CMD {"v":1,"t":"<transporte>","op":"<operación>","dev":"<aparato>","args":{...}}
```

- `v`: versión del protocolo (opcional, 1).
- `t`: transporte (opcional, `sys`). Hoy: `sys`, `rfcomm`, `net`. Luego: `ble`, `usb`.
- `op`: operación. Comunes: `discover`, `info`, `open`, `read`, `write`, `subscribe`, `close`, `seq`.
- `dev`: dirección del aparato (MAC en `rfcomm`, IPv4 de la casa en `net`), si aplica.
- `args`: argumentos. Los bytes van siempre en hexadecimal (`"hex":"0A0B"`).
- `nota`: para qué mando el comando (opcional). Queda en el catálogo del aparato.
- Atajo: `CMD ping` = `CMD {"t":"sys","op":"ping"}`.

## Respuesta
```
RESP <id del comentario CMD>
```json
{"v":1,"ok":true,"code":"OK","ms":12,"msg":"...","data":{...}}
```
```

Códigos: `OK`, `BLOQUEADO`, `ESPERANDO_PERMISO`, `TIEMPO_AGOTADO`, `ERROR`, `MAL_FORMADO`.
Respuestas de más de ~60.000 caracteres se recortan (`"truncado":true`).

## Sesiones
Cada investigación usa su propio issue. La app lee los comentarios de **todo el repo** en
una sola consulta y responde en el mismo issue del comando. El issue `#1` es el de control:
ahí la app avisa `RESP inicio` al encenderse.

## Niveles por aparato (se cambian solo en el celular)
| Nivel | Qué permite |
|---|---|
| Bloqueado | Nada. Todo aparato nuevo parte así. |
| Escuchar | Conectarse, leer, recibir lo que manda, pedir info. |
| Interactuar | Además, enviarle comandos. |

Cada operación es *general* (no apunta a un aparato: buscar, ayuda), *de escuchar* o *de interactuar*.
Un comando a un aparato sin el nivel necesario responde `BLOQUEADO` y el aparato aparece en la app.
Lo que se hace en Escuchar e Interactuar queda en el **catálogo** del aparato
(`files/catalogo/<id>.jsonl`): operación, argumentos, resultado, tiempo y nota.
**Cortar todo** apaga el puente y baja todo lo que estaba en Interactuar a Escuchar.

Identificador de aparato: `<transporte>:<dev>`, p. ej. `loop:prueba`, `rfcomm:AA:BB:CC:DD:EE:FF`.

## Operaciones disponibles (v0.4)
| t | op | Grupo | Qué hace |
|---|---|---|---|
| sys | ping | general | Estado del puente |
| sys | help | general | Transportes y operaciones por grupo |
| sys | devices | general | Aparatos conocidos con su nivel y tamaño de catálogo |
| sys | catalog | general | `args: {"id":"loop:prueba","max":50}`: últimas entradas del catálogo (no si está Bloqueado) |
| sys | knowledge | general | `args: {"id":"rfcomm:AA:.."}`: conocimiento de sus categorías (sin id: todo) |
| sys | report | general | `args: {"id":"rfcomm:AA:.."}`: último borrador de hoja técnica de la exploración |
| loop | discover | general | (solo pruebas internas) Aparato de prueba `prueba` |
| loop | info | escuchar | Describe el aparato de prueba |
| loop | read | escuchar | Entrega lo recibido |
| loop | write | interactuar | `args: {"hex":"0A0B"}`: lo guarda como eco |
| rfcomm | bonded | general | Aparatos emparejados con el celular (nombre, tipo, servicios). Los anota como Bloqueado |
| rfcomm | info | escuchar | `dev`=MAC. Servicios (SDP actualizado), batería, tipo, si está conectado |
| rfcomm | open | escuchar | `args: {"uuid":"1101"}` (por defecto SPP) o `{"channel":3}`; `"secure":false` opcional |
| rfcomm | read | escuchar | `args: {"ms":1000}`: espera y entrega lo recibido (hex \| ascii, con tiempo) |
| rfcomm | close | escuchar | Cierra el canal |
| rfcomm | write | interactuar | `args: {"hex":"0A0B","wait":500}`: envía y entrega lo recibido después |
| rfcomm | seq | interactuar | `args: {"steps":[{"write":"01"},{"wait":200},{"read":1000}]}` máx 100 pasos / 30 s |

Eventos espontáneos de Bluetooth (conectado, desconectado, emparejamiento) se anotan solos en el
catálogo de los aparatos que estén en Escuchar o Interactuar.


## Conocimiento por categoría (v0.4.1)
Lo aprendido se guarda por `tipo:<tipo>`, `fabricante:<f>`, `modelo:<f>|<m>` y `firmware:<f>|<m>|<fw>`
(`files/conocimiento.json`): resultados de pruebas, formato de mensajes reconocido y lista negra.
Un aparato nuevo hereda lo de su modelo, fabricante y tipo. La lista negra aplica por fabricante/modelo/firmware.

## Exploración (pestaña Explorar, v0.4.1)
Pruebas genéricas por perfil (`explore/Probes.kt`): general, puerto serie, audio. Sets: automáticas / de usuario
(preguntas Sí/No con aviso y vibración). Riesgo 0 (no envía nada propio), 1 (controles estándar), 2 (devolver sus
propios tipos vacíos), 3 (barrido de tipos desconocidos con variantes: vacío, 1 dato, byte de control CERO/SUMA/XOR;
máx 60 envíos; se pausa al salir de Explorar; salta lo ya probado en el mismo modelo). Nivel máximo: Escuchar → 0,
Interactuar → 3. Los tipos que el aparato manda solo antes de enviarle nada se tratan como ruido. Resguardos (`explore/Guard.kt`):
nunca protocolos de actualización de firmware (GAIA `FF 01`), máx 256 bytes, lista negra, máx 20 envíos con 2,5 s
entre cada uno, vigilancia (si cierra el canal o se desconecta: lista negra y se detiene).


## Red local: transporte `net` (v0.5)
El aparato (`dev`) es su IPv4 de la red de la casa, p. ej. `192.168.1.20` → id `net:192.168.1.20`.
Solo se aceptan 10.x, 172.16–31.x, 192.168.x y 169.254.x: una IP de internet o un nombre se rechaza (`MAL_FORMADO`)
y ni siquiera se anota. El celular usa su red Wi-Fi aunque los datos móviles estén encendidos.

| t | op | Grupo | Qué hace |
|---|---|---|---|
| net | discover | general | `args: {"ms":4000}` (1.500–10.000). Escucha mDNS (servicios `_x._tcp`, nombre, puerto, TXT) y SSDP (tipo, servidor, LOCATION). Lo encontrado queda Bloqueado |
| net | local | general | IP del celular, prefijo, interfaz y puerta de enlace |
| net | info | escuchar | Ficha: anuncios de la última búsqueda + descripción UPnP (nombre, fabricante, modelo, servicios) |
| net | ports | escuchar | `args: {"ports":[80,8080]}` (máx 32; sin lista: 32 puertos comunes). Uno a la vez, 400 ms cada uno |
| net | get | escuchar | `args: {"port":80,"path":"/","https":false}`. GET sin seguir redirecciones; hasta 64 KB |
| net | open | escuchar | `args: {"port":10002}`. Conexión TCP; guarda lo que mande |
| net | read | escuchar | `args: {"ms":1000}`. Igual que en `rfcomm` |
| net | close | escuchar | Cierra la conexión TCP |
| net | write | interactuar | `args: {"hex":"0A0B","wait":500,"port":10002}`. Envía por TCP (la abre si das el puerto) |
| net | udp | interactuar | `args: {"port":1234,"hex":"0A0B","wait":1000}`. Envía un datagrama y junta lo que conteste esa IP |
| net | http | interactuar | `args: {"port":80,"path":"/x","method":"POST","headers":{..},"body":"..."}` |
| net | put | general | `args: {"name":"neo.jpg","part":0,"parts":3,"b64":"...","sha256":"<64 hex del archivo completo>"}`. Sube un archivo al teléfono en partes; al llegar la última se arma y se compara el sha256. Solo jpg, png, mp3, m4a, mp4, html; máx 8 MB y 10 archivos |
| net | files | general | Archivos subidos, con quién se comparten, cuánto les queda y cuántas veces se descargaron |
| net | drop | general | `args: {"name":"neo.jpg"}` o `{"all":true}`. Borra y deja de compartir |
| net | adb | escuchar | Depuración por red (0.11.0): `{"que":"estado|conectar|cortar|info|apps|ls"}`. Necesita el interruptor del aparato. Ver `DEPURACION_RED.md` |
| net | ftp | escuchar | Explorador FTP (0.12.0): `{"que":"estado"}` o `{"que":"ls","ruta":"/"}`. Solo lista; conectar y la clave van en la pantalla. Ver `FTP.md` |
| net | apk | general | Último informe de «Revisar APK» que el usuario dejó para el buzón (solo texto). Ver `REVISAR_APK.md` |
| net | adbtecla | interactuar | `{"tecla":"HOME"}`: manda una tecla por depuración por red |
| net | share | interactuar | `dev` = el aparato que descarga. `args: {"name":"neo.jpg","minutes":10,"corta":true}` (1–120). Con `corta` la clave es de 4 letras, para escribirla con el control. Con `"name":"*"` la clave abre cualquier archivo de la carpeta (sesión de pruebas: solo cambia el final de la dirección). Devuelve `url` y `para_escribir` (`http://<ip del celular>:<puerto>/<clave>/neo.jpg`) para dársela al aparato, p. ej. con `http` a un reproductor DLNA |
| net | reports | general | `args: {"max":100,"clear":false}`. Lo que reportaron las páginas compartidas con `GET /<clave>/_r?t=<texto>` (solo desde la IP autorizada) |
| net | unshare | general | Deja de compartir todo y apaga el servidor |
| net | listen | general | `args: {"s":60}` (10–120) o `{"detener":true}`. Escucha las búsquedas SSDP (M-SEARCH) de otros aparatos en el Wi-Fi, por ejemplo un Echo al descubrir dispositivos. **Solo escucha**: no responde ni anuncia nada y se apaga sola |
| net | heard | general | Lo escuchado en la última escucha: por aparato y tipo buscado (`st`, `que_busca`, `veces`, `mx`, `user_agent`) y si sigue escuchando |
| net | alexa | general | Estado de los aparatos para Alexa (solo lectura): si están activos, IP, puertos, nombres, entradas, tele de destino y últimas órdenes. Se encienden y configuran solo en Ajustes |

Resguardos de red (`NetGuard` en `NetTools.kt`): rutas, cuerpos y mensajes con palabras de actualizar o resetear
(firmware, upgrade, factory, reset, update, ota, wipe, flash, format, recovery, reboot, restore) responden `BLOQUEADO`;
envíos de máx 1.024 bytes y cuerpos de máx 8 KB. HTTPS acepta certificados propios (solo en la red local).

Servidor de archivos (`FileShare.kt`, v0.8.1): sirve solo lo subido con `put`, nunca carpetas del teléfono.
Escucha solo en la IP del Wi-Fi, en el puerto 8080 (o uno al azar si está ocupado), y solo mientras haya algo compartido (se apaga solo al vencer).
Cada `share` crea una dirección con clave al azar que solo puede descargar la IP de `dev`, que debe estar en
Interactuar; cualquier otra IP recibe 403. Solo GET/HEAD (con rangos, para audio y video). Cada descarga o rechazo
queda en el Registro. «Cortar todo» y apagar el puente también lo apagan.

Explorar, perfil red (nivel 0, no envía nada propio): ficha, puertos abiertos, página principal de cada puerto web,
y lo que manda cada puerto que no es web al conectarse.
