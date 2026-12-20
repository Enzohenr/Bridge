# Control remoto de TV
Aparatos → ficha de la TV → Control remoto. Conecta el teléfono a la misma red y habilita «Interactuar» en esa ficha. Si el modelo aparece como genérico, guárdalo en Avanzado → Identificación (por ejemplo, LC-80LE661U). El alias solo cambia el nombre mostrado. La vista de ejemplo permite revisar el mando sin conectarse.

## Perfiles disponibles
- **Sharp AQUOS LC-80LE661U**: encender, apagar (reposo), volumen +/−, silenciar/restaurar, menú, abajo y atrás. Son las órdenes comprobadas para el equipo de Enzo, sin Roku. El encendido por Wi-Fi depende de que la TV lo tenga habilitado; Bridge no cambia esa configuración. [Manual del modelo (encendido/reposo)](https://business.sharpusa.com/Portals/0/downloads/Manuals/LC_80LE661U_Manual.pdf#page=80) · [Tabla del mando](https://business.sharpusa.com/Portals/0/downloads/Manuals/LC_80LE661U_70LE661U_60LE661U_Operation_Manual.pdf#page=84).
- Otros modelos: sin órdenes hasta que haya evidencia de compatibilidad. Los perfiles se seleccionan por modelo y transporte, nunca solo por el alias o fabricante.

Para agregar otro: declarar marca, modelo(s) comprobados y botones semánticos en un `TvProfile`; añadir un `TvBinding` en App con su transporte propio y pruebas del mapeo y permisos. No es necesario cambiar la pantalla ni permitir órdenes arbitrarias. El mando local no usa GitHub y no agrega operaciones al buzón.

QA: `gradle testDebugUnitTest`. En el celular, abrir la demo y revisar el layout con distintas paletas; elegir una TV sin perfil y verificar que no existe ninguna acción de red; probar el permiso «Escuchar» antes de «Interactuar». Cualquier prueba nueva con una TV real se hace por separado, con autorización.
