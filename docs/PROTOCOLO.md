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

## Operaciones disponibles (v0.1)
| t | op | Qué hace |
|---|---|---|
| sys | ping | Estado: versión, ritmo de consulta, consultas restantes en GitHub |
| sys | help | Transportes y operaciones disponibles |
