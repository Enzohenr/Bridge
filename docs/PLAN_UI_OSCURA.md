# Bridge: rediseño móvil en tema oscuro

Referencia aprobada: mockup **Aparatos → TV Sharp** del 19 de diciembre de 2026.
La composición se mantiene; el tema oscuro es el predeterminado, incluso si Android usa
tema claro. Tarjetas grafito, texto claro, menta para selección y ámbar para permisos.
Rojo para detener el puente. Botones compactos, con objetivos táctiles de al menos 48 dp.

## Pasos

- [ ] Navegación inferior: Inicio, Aparatos, Registro y Ajustes. Mantener «Cortar todo»
  accesible en todas las pantallas con el puente activo.
- [ ] Aparatos: una entrada «Buscar», filtros Todos / Wi-Fi / Bluetooth, disponibilidad
  separada del permiso. No interpretar un registro histórico como conexión activa.
- [ ] Ficha: validar el recorrido con una Sharp de ejemplo, en una ficha reutilizable.
  Mostrar permiso, evidencia disponible («Consultado», «Orden aceptada» o
  «Verificado» solo cuando corresponda), «Explorar» contextual y «Avanzado» plegado.
- [ ] Reutilizar catálogo, registro y permisos guardados. Sin autodetección al abrir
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

## Primer avance

Tema oscuro nativo, navegación inferior y parada global implementados en la rama.
«Explorar» queda como pantalla secundaria accesible desde Aparatos sin cambiar
su comportamiento. La selección por ficha, los filtros y el diseño de tarjetas
se cierran en el siguiente paso. Las pruebas visuales en Android siguen pendientes.
