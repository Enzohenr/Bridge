# Control remoto de TV
Aparatos → ficha de la TV → Control remoto. Conecta el teléfono a la misma red y habilita «Interactuar» en esa ficha. Si aparece como TV pero Bridge no reconoce el modelo, toca **Elegir perfil** y confirma el modelo en el selector. Se guarda en la ficha de ese aparato, sin editar permisos, enviar órdenes ni alterar otros equipos. Si eliges el perfil equivocado puedes corregir el modelo en Avanzado → Identificación. El alias solo cambia el nombre mostrado. La vista de ejemplo permite revisar el mando sin conectarse.

## Perfiles disponibles
- **Sharp AQUOS LC-80LE661U**: encender, apagar (reposo), volumen +/−, silenciar/restaurar, menú, arriba, abajo, izquierda, derecha, OK y atrás. El botón **Fuente** usa la tecla INPUT documentada; abre el selector nativo para navegar con flechas/OK sin adivinar los nombres de HDMI ni enviar una selección automática. Las demás órdenes se comprobaron en el equipo de Enzo, sin Roku. Fuente queda pendiente de prueba presencial. El encendido por Wi-Fi depende de que la TV lo tenga habilitado; Bridge no cambia esa configuración. [Manual del modelo (encendido/reposo)](https://business.sharpusa.com/Portals/0/downloads/Manuals/LC_80LE661U_Manual.pdf#page=80) · [Tabla del mando](https://business.sharpusa.com/Portals/0/downloads/Manuals/LC_80LE661U_70LE661U_60LE661U_Operation_Manual.pdf#page=84).
- Otros modelos: sin órdenes hasta que haya evidencia de compatibilidad. Las fichas clasificadas como TV muestran la sección aunque todavía no haya perfil compatible. El perfil se reconoce por modelo/transporte o se elige explícitamente; no se prueban comandos por marca, nombre genérico ni alias. Solo se envía al tocar una tecla compatible y con permiso «Interactuar».

Para agregar otro: declarar marca, modelo(s) comprobados y botones semánticos en un `TvProfile`; añadir un `TvBinding` en App con su transporte propio y pruebas del mapeo y permisos. No es necesario cambiar la pantalla ni permitir órdenes arbitrarias. El mando local no usa GitHub y no agrega operaciones al buzón.

QA: `gradle testDebugUnitTest`. En el celular, abrir la demo y revisar el layout con distintas paletas; elegir una TV sin perfil y verificar que no existe ninguna acción de red; probar el permiso «Escuchar» antes de «Interactuar». Cualquier prueba nueva con una TV real se hace por separado, con autorización.

Prueba presencial 2026-12-20: la Sharp confirmó por transporte y Enzo vio las cuatro flechas y OK funcionando (sin modificar ajustes). La prueba de las teclas precede a esta actualización de la interfaz; no equivale a probar la APK actualizada en un teléfono.

El mando usa una cruceta compacta con OK al centro, encendido/Fuente/reposo arriba y volumen/silencio abajo. La revisión 2 de la APK de prueba instala encima de «Bridge · Prueba mando» con el mismo ID y certificado; no toca Bridge oficial ni recupera la configuración de otras APK.

Prueba visual v3: panel oscuro con la paleta activa de Bridge, cruceta en un aro, Fuente arriba y balancín de volumen abajo. Se conservan los controles de energía explícitos de v2: todavía no hay evidencia de que una tecla única despierte esta Sharp de forma fiable cuando su Wi-Fi deja de responder en reposo. No hay sondeo de energía ni órdenes nuevas, y el mando no ejecuta nada al abrir. Verificar la apariencia y los controles usando primero la demo (sin red), antes de repetir una prueba con la TV.

## Bridge 0.7.0
La versión oficial mantiene el ID de instalación y las seis paletas. El mando de TV entra por **Aparatos → ficha de la TV → Control remoto**. Requiere selección de perfil cuando no se reconoce el modelo y «Interactuar» para pulsar teclas. Apagar y Encender siguen separados; el encendido por red no está garantizado tras reposo prolongado. No incluye consultas de firmware ni extracción. La edición de prueba conserva una instalación distinta.

## Identificación de TV
La ficha muestra modelo y software registrados. Se pueden editar a mano incluso si el
televisor no tiene adaptador. Si se reconoce una familia documentada por su modelo
anunciado o guardado (no por el alias), se ofrece consultarla. Si no coincide, el
usuario puede confirmar una familia disponible sin que Bridge pruebe protocolos en
segundo plano.

El primer adaptador es Sharp AQUOS LE661U: usa únicamente las dos consultas de lectura
de modelo y versión de software descritas en el
[manual de Sharp](https://business.sharpusa.com/Portals/0/downloads/Manuals/LC_80LE661U_Manual.pdf#page=83).
Requiere la TV encendida, control por red habilitado, misma red local y permiso
Interactuar para enviar la consulta. Se guardan datos solo al confirmarlos; un dato
no informado no reemplaza el valor existente. Un perfil de mando se sugiere solo si el
modelo coincide con un perfil verificado. No se extrae firmware ni se cambian permisos.

Los filtros de Aparatos forman una barra segmentada. Cambiar permiso abre tres filas;
el cambio no se aplica hasta pulsar Guardar. Cancelar conserva el permiso actual.

### Candidatos para ampliar (aún no implementados)
- **Roku TV / reproductor Roku:** [ECP](https://developer.roku.com/dev/docs/external-control-api) documenta una consulta local de modelo y versión. Distinguir televisor integrado de reproductor externo; nunca atribuir los datos de un Roku HDMI a la TV. [AOC 43S5135](https://www.aoc.com/pe/tvs/43s5135) es un ejemplo de TV con Roku integrado, no una regla para toda la marca.
- **LG webOS:** [LG documenta una API para apps webOS](https://webostv.developer.lge.com/develop/references/tv-device-information), no una API local equivalente para un cliente Android. Por ahora, [información de la TV desde Ajustes](https://www.lg.com/uk/support/product-support/troubleshoot/help-library/cs-CT00008333-20155142874293/).
- **Samsung:** [Acerca de esta TV](https://www.samsung.com/in/support/tv-audio-video/how-to-find-your-samsung-smart-tvs-model-number/) permite registrar ambos valores a mano. Evaluar SmartThings aparte: requeriría consentimiento de cuenta, y hay que confirmar qué datos devuelve para cada familia. No se presupone una consulta LAN de firmware.
- Un paquete oficial o su manifiesto puede documentar compatibilidad y versión del archivo, no la versión instalada. No se leen archivos internos de la TV.

## Carpeta para la TV (0.8.3)
Inicio → **Carpeta para la TV**. Se llena con «Compartir con Bridge» desde la galería, el gestor de archivos u otra
app, o con **Agregar**. Acepta jpg, png, mp4, mp3, m4a y html. Es una carpeta privada de Bridge: nunca muestra ni
sirve carpetas del teléfono, y borrar ahí no toca los originales.

**Lanzar** comparte el archivo con la TV que está en Interactuar (si hay varias, pregunta cuál) por 30 minutos y
muestra en grande una dirección corta, como `192.168.1.90:8080/k7m2/p.html`, para escribirla en el navegador de
la TV. Solo esa TV la puede abrir. Cada lanzamiento y cada descarga quedan en el Registro y en el catálogo de la TV.
**Dejar de compartir** apaga el servidor al tiro. El envío directo a pantalla por DLNA sigue en prueba: la Sharp
rechaza hoy la orden SetAVTransportURI (ver buzón #6), así que por ahora se abre desde el navegador de la TV.

## Aparatos para Alexa (0.9.0)

Bridge imita enchufes WeMo en el Wi-Fi para que el Echo de la casa los encuentre solo, sin cuentas ni nube.
Se activan en **Ajustes → Aparatos para Alexa** (parte apagado) y solo funcionan con el puente encendido
y la tele en **Interactuar**. Después de activarlos: «Alexa, descubre dispositivos».

| Aparato (nombre editable) | «Alexa, enciende…» | «Alexa, apaga…» | Puerto fijo |
|---|---|---|---|
| Tele | `POWR1` | `POWR0` | 49401 |
| Silencio | `MUTE1` | `MUTE2` | 49402 |
| Volumen arriba | lee `VOLM????` y fija `VOLM` actual + N (N en Ajustes, 1–10, por defecto 5; tope 60) | nada | 49403 |
| Volumen abajo | lee `VOLM????` y fija `VOLM` actual − N (tope 0) | nada | 49404 |
| Roku | `IAVD<n>` (HDMI elegido, por defecto 1) | nada | 49405 |
| Play | `IAVD<n>` (HDMI elegido, por defecto 2) | nada | 49406 |
| Música | Roku: `Home`, 3 s, `POST /launch/837?contentId=<video>`; tele: `POWR1` y `IAVD` del Roku, con reintentos | Roku: `POST /keypress/Home` (o nada, según Ajustes) | 49407 |
| Siguiente | Roku: `Select`, `Right`, `Select` (1 s entre teclas) | nada | 49408 |
| Pausa | Roku: `Play` si está sonando | Roku: `Play` si está en pausa | 49409 |
| Anterior | Roku: `Select`, `Left`, `Select`, `Select` | nada | 49410 |
| Reiniciar | Roku: `Select`, `Left`, `Select` | nada | 49411 |

- El Echo busca con `ssdp:all` y `upnp:rootdevice` (escuchado con la 0.8.5) y Bridge le contesta directo, solo a IPs locales.
- Cada aparato tiene puerto y serie fijos: Alexa lo reconoce aunque cambie el nombre.
- Los de un paso (volumen, Roku, Play, Siguiente, Anterior, Reiniciar) vuelven a «apagado» para que la próxima orden los dispare otra vez.
- Cada orden queda en el Registro y en el catálogo de la tele con «origen: Alexa». «Cortar todo» los apaga.
- Límites: el encendido por red falla si la tele lleva mucho rato en reposo; cualquiera en la casa puede usarlos.

### Volumen exacto (0.9.1)

El 28 dic 2026, tres `RCKY33` seguidos (~300 ms entre sí) subieron un solo paso: la tele junta las teclas de volumen
que llegan muy juntas. La consulta `VOLM????` sí responde (contestó `27`), así que Volumen arriba/abajo lee el volumen y
fija el nuevo con una sola orden `VOLMnn`. Si la tele no contesta la consulta, Bridge usa teclas con 0,7 s de pausa.

### Música (0.9.2)

Abre YouTube en el Roku (control por red en el puerto 8060; la app 837 se leyó de `/query/apps` el 28 dic 2026)
y lleva la tele a la entrada del Roku. No manda Play: la app abre en su inicio. Necesita el Roku en **Interactuar**.
Al apagar vuelve al inicio del Roku, o no hace nada si así se elige en Ajustes. Solo dos órdenes fijas al Roku.

### Música, saltos y pausa (0.9.3)

Probado con Enzo frente a la tele el 28 dic 2026:

- El enlace directo a un video solo funciona con YouTube cerrado: Bridge manda `Home`, espera 3 s y abre el video.
  Una lista de reproducción no sirve («video no disponible»). El video se elige en Ajustes pegando su enlace;
  por defecto es la mezcla larga `M5izTDJOw50`.
- `Play` alterna pausa y seguir. Pausa mira antes `/query/media-player` para no alternar al revés.
- `Fwd` y `Right` solos no saltan de canción (adelantan dentro de la misma). Con la barra de controles sí:
  OK la muestra con Pausa marcado, a la derecha está Siguiente y a la izquierda Atrás.
- Atrás una vez reinicia la canción; dos veces seguidas vuelve a la anterior.
- Si la canción quedó en pausa al terminar un salto, Bridge manda `Play`. Si no hay nada sonando, no manda teclas.
- Órdenes permitidas al Roku: `Home`, `Select`, `Right`, `Left`, `Play`, abrir un video en YouTube y leer el estado
  del reproductor. Nada más.
