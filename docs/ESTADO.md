# Estado del proyecto (para retomar en un chat nuevo)

- Usuario: Enzo (Enzohenr). No es programador de Android: explicar simple, en español de Chile.
- Celular: Samsung S24, Android 16. Cada push a main publica un release `v<versión>` con el APK.
  **En cada entrega, darle a Enzo el link directo**: `https://github.com/Enzohenr/Bridge/releases/download/v<versión>/Bridge-<versión>.apk`
  (siempre la última: `https://github.com/Enzohenr/Bridge/releases/latest/download/Bridge.apk`).
- Código en `Enzohenr/bridge`; buzón (issues) en el repo **privado** `Enzohenr/bridge-buzon`, para poder publicar el código
  sin exponer lo que la app reporta de los aparatos. Proyecto hermano: `hola-ktm` (NavBie), del que salió el puente.
- Entorno de Claude: solo llega a GitHub y repositorios de paquetes (no ntfy, no Cloudflare, no Firebase).
- Claude no puede crear repos ni tocar los secretos de Actions; Enzo hace esos pasos.

## Versión actual: v0.5.0 (red local / Wi-Fi, etapa 6)
Pedido de Enzo (19-12-2026): sumar el Wi-Fi para conectarse a su TV Sharp (sin actualizaciones disponibles) y ver qué se puede mejorar.
- Transporte nuevo `net` (ver PROTOCOLO.md). El aparato es su IPv4 de la casa: `net:192.168.1.20`.
- Buscar (`discover`): escucha mDNS y SSDP 4 s; lo encontrado queda Bloqueado. También desde la app: Aparatos → Buscar en el Wi-Fi.
- Escuchar: ficha (anuncios + descripción UPnP), puertos comunes (lista de 32), páginas GET, conectarse a un puerto y oír.
- Interactuar: enviar por TCP/UDP, peticiones HTTP con método y cuerpo. Consola manual con campo de puerto.
- Explorar, perfil red (nivel 0): ficha, puertos, páginas, lo que manda al conectarse.
- Resguardos: solo IPs privadas (nunca internet ni nombres), sin seguir redirecciones, nada con palabras de
  actualizar/resetear/borrar (firmware, upgrade, factory, reset, update, ota, wipe…), tamaños máximos, pausas.
- HTTPS acepta certificados propios solo dentro de la red local (las TV usan certificados autofirmados).
- Pendiente: probar con la TV Sharp en el S24.

### Antes: v0.4.1 (exploración genérica)
v0.4.0: pestañas (Inicio · Aparatos · Explorar · Registro · Ajustes), lista compacta con Olvidar, buscar/emparejar,
tipo de aparato (clase Bluetooth), fabricante/modelo/firmware editables; ajustes limpios (solo token + Avanzado).
v0.4.1: Explorar + conocimiento por categoría (ver PROTOCOLO.md). Decisiones de Enzo: todo genérico y modular, nada
específico de un aparato en el código; pruebas de usuario con pregunta Sí/No para evitar respuestas ambiguas.
Próximo: probar JBL Go 3 (perfil audio, pruebas de usuario) y V6 Pro+ (serie, niveles 0–2). Luego BLE, red, nivel 3.

### Antes: v0.3.0 (etapa 3: Bluetooth clásico)
Enzo prefirió no interactuar con la moto: primer aparato de exploración = **parlante JBL** (modelo por confirmar con `rfcomm bonded`). También tiene Alexa (para Wi-Fi/BLE) y otro teléfono.

### Antes: v0.2.1 (etapa 2)
Pantalla en tarjetas estilo NavBie (Estado · Aparatos · ▸ Registro · ▸ Configuración). El puente parte apagado al abrir la app tras actualizar o reiniciar (decisión de Enzo).
Permisos por aparato decididos por Enzo (22-11-2026), simples y sin caducidad:
Bloqueado / Escuchar / Interactuar. Escuchar e Interactuar alimentan un catálogo por aparato
para armar después su hoja técnica. Cortar todo baja Interactuar → Escuchar.

### Prueba 21-11-2026 (v0.1.0, S24)
- `RESP inicio` OK; `ping`, `help` y errores (`MAL_FORMADO`) OK.
- Ida y vuelta: ~1,4 s con el puente activo (revisa cada 1 s); ~5,5 s el primer comando desde reposo (5 s).
- Tres comandos juntos: respuestas a 1,4 / 2,7 / 4,1 s (cada respuesta publicada tarda ~1,3 s).
- Pantalla apagada ~30 min: sigue vivo. Primer `ping` 7,0 s; en reposo revisó en promedio cada ~8 s
  (Android lo frena un poco). Las 250 consultas sin cambios no gastaron cupo (quedaban 4.980/5.000).

### Prueba 22-11-2026 (v0.2.1, S24) — etapa 2 cerrada
- `loop:prueba`: descubierto → Bloqueado (`BLOQUEADO` al leer) → Escuchar (info/read OK, write bloqueado)
  → Interactuar (write "HOLA" OK, eco `484F4C41` leído). Catálogo con 4 entradas y notas, visible en la app.
- Cortar todo: apagó el puente y bajó el aparato de Interactuar a Escuchar.

### Pendientes de experiencia de usuario (pedidos por Enzo, para la próxima entrega)
- Lista de aparatos compacta: las opciones (niveles, catálogo) solo en el aparato seleccionado.
- Ordenar: conectados y con permiso arriba; botón Olvidar.
- Elegir/conectar aparatos desde la misma app (buscar cercanos, emparejar, conectar), sin pasar por Ajustes de Android.

### Prueba 22-11-2026 (v0.3.0) — JBL Go 3
- `bonded`: 11 aparatos emparejados, todos anotados como Bloqueado.
- JBL Go 3: clase 0x414 (audio, parlante). Servicios SDP: solo A2DP (receptor) y AVRCP. Batería: no informada.
- Sin canal de datos: SPP (1101) rechazado y canales RFCOMM 1–5 rechazados (el método interno funciona).
- Eventos: apagar/prender el JBL dejó solas en su catálogo "desconectado" y "conectado" (13 s después).
- Falta probar con datos reales: open/read/write/seq sobre un aparato con SPP (candidato: EJEAS V6 Pro+).
