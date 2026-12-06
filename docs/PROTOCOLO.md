# Protocolo v1

## Comando
Comentario en un issue del repo. Solo cuenta la **primera línea**:

```
CMD {"v":1,"t":"<transporte>","op":"<operación>","dev":"<aparato>","args":{...}}
```

- `v`: versión del protocolo (opcional, 1).
- `t`: transporte (opcional, `sys`). Hoy: `sys`. Luego: `loop`, `rfcomm`, `ble`, `tcp`, `udp`, `http`, `mdns`, `usb`.
- `op`: operación. Comunes: `discover`, `info`, `open`, `read`, `write`, `subscribe`, `close`, `seq`.
- `dev`: dirección del aparato (MAC, `ip:puerto`…), si aplica.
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
