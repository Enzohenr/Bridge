# Bridge: rediseño móvil en tema oscuro

Referencia aprobada: mockup **Aparatos → TV Sharp** del 19 de diciembre de 2026.
La composición se mantiene; el tema oscuro es el predeterminado, incluso si Android usa
tema claro. Tarjetas grafito, texto claro, menta para selección y ámbar para permisos.
Rojo para detener el puente. Botones compactos, con objetivos táctiles de al menos 48 dp.

## Pasos

- [x] Navegación inferior: Inicio, Aparatos, Registro y Ajustes. Mantener «Cortar todo»
  accesible en todas las pantallas con el puente activo.
- [x] Aparatos: una entrada «Buscar», filtros Todos / Wi-Fi / Bluetooth, disponibilidad
  separada del permiso. No interpretar un registro histórico como conexión activa.
- [x] Ficha: validar el recorrido con una Sharp de ejemplo, en una ficha reutilizable.
  Mostrar permiso, evidencia disponible («Consultado», «Orden aceptada» o
  «Verificado» solo cuando corresponda), «Explorar registro» contextual y «Avanzado» plegado.
- [x] Reutilizar catálogo, registro y permisos guardados. Sin autodetección al abrir
  una ficha, sin cambios de permisos por navegar y sin modificar transportes, protocolos,
  el buzón ni el servicio. No añadir nuevas acciones sobre dispositivos.
- [ ] Probar con datos de ejemplo (sin token, sin permisos de Android y sin tráfico
  hacia aparatos). Verificar navegación, contraste, botón de parada y que los ajustes
  se conservan. Preparar APK de prueba solo al completar el recorrido y validar el
  paquete; revisar en el S24 antes de fusionar. No publicar release ni tocar main
  durante el trabajo en la rama.

## Criterios de aceptación

1. Con tema claro del sistema, la app y los diálogos siguen en oscuro.
2. En una pantalla estrecha y con texto grande, los cuatro destinos son distinguibles,
   el contenido desplaza sin ocultar la navegación y Atrás devuelve a la lista desde la ficha.
3. Un dispositivo detectado puede seguir Bloqueado. El icono o el color no son el único
   indicador de disponibilidad o nivel de permiso.
4. La parada invoca la misma lógica actual y no depende de la pantalla seleccionada.
5. No se exponen identificadores de red ni datos personales en el APK de muestra,
   las capturas o este plan.

## Estado y validación

El recorrido implementado permite buscar con las opciones ya existentes, filtrar y
abrir una ficha. «Explorar registro» abre la evidencia guardada del aparato,
sin iniciar pruebas ni enviarle comandos. Las herramientas preexistentes no fueron
modificadas. La ficha no trata un OK del puente como aceptación del dispositivo ni
confunde «visto anteriormente» con disponibilidad en vivo.

Para probar sin dispositivos: abrir **Aparatos → Probar con ejemplos** y elegir la
Sharp de ejemplo. Los datos de prueba se crean en memoria, no cambian permisos y no
requieren iniciar el puente. Se pueden negar los permisos de Android en un perfil
de prueba; la ficha de ejemplo y su registro son locales. Los controles globales
del puente se mantienen separados: si el puente real estaba encendido, Cortar
todo conserva su acción real.

Validación pendiente antes de publicar: abrir la app en Android, comprobar el flujo
de ejemplo y en texto grande, y validar la actualización sobre la versión instalada.
La versión candidata es 0.6.0 (código 11). Solo entregar como actualización un APK
con el mismo paquete y el mismo certificado que la versión anterior. No desinstalar
la versión anterior para saltarse una incompatibilidad de firma.

Controles locales: fuentes Kotlin compiladas contra Android 35, recursos enlazados
con AAPT2 y 39 pruebas JUnit aprobadas (incluye dos de evidencia). Esto no
certifica la firma ni sustituye la prueba visual en Android.

## Alias locales de aparatos

Desde **Aparatos → ficha → Renombrar**, guardar un alias (por ejemplo, «Tele del
living»). Se conserva al cerrar y volver a buscar. **Restaurar nombre** borra el
alias y vuelve a mostrar el último nombre detectado. No cambia el ID, el nombre
anunciado, el modelo, el permiso ni el buzón. Los alias de la vista de ejemplo
son solo de memoria. Verificar edición, reinicio, redetección y restauración.

## Iteración visual posterior al primer APK

La lista incorpora iconos por tipo, tarjetas con borde y distintivos de permiso.
La ficha tiene cabecera visual propia, permiso separado, resultados legibles y
acciones compactas. En la navegación inferior, iconos con rótulos y selección
menta tenue. Conservar tema oscuro y el acceso a «Renombrar». Comparar las
pantallas del APK real con la composición aprobada antes de publicar.

## Paletas en la app

**Ajustes → Apariencia → Cambiar paleta** permite alternar entre Grafito y menta
(predeterminada), Petróleo y hielo, Pizarra y lavanda, Carbón y oliva, Carbón y
rojo y NavBie (negro/naranja). La preferencia se guarda localmente y aplicar
un tema conserva la pestaña abierta. No mueve archivos, modifica permisos,
ni inicia/detiene el servicio. No permite cambiar el tema mientras hay una
exploración local activa, para no interrumpirla al redibujar la pantalla.

QA local: recursos Android enlazados, fuentes Kotlin compiladas contra Android 35
y 43 pruebas JUnit aprobadas (incluye claves estables y contraste de las seis
paletas). Falta revisión visual en teléfono. No ejecutar Actions para este cambio.
