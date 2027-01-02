# Depuración por red de aparatos Android (0.11.0)

Pedido por Enzo el 2 de enero de 2027 para gestionar el proyector HY300 Pro y otros Android de la casa
desde Bridge («para tener acceso y darte acceso a ti a todos mis dispositivos seria la mejor manera de gestionar»),
con el mismo esquema de Escuchar / Interactuar y un interruptor por aparato («para evitar dejar abierto canales»).

## Cómo funciona

- Cliente ADB propio (sin librerías): `AdbProtocol.kt`. Bridge tiene su propia clave RSA, guardada solo en el celular.
  La primera vez el aparato pregunta en su pantalla «¿Permitir la depuración?» y solo sigue si alguien acepta ahí.
- Solo **depuración por red clásica** (puerto 5555). La «depuración inalámbrica» de Android 11+ con código de
  emparejamiento usa TLS y otro protocolo de emparejamiento: todavía no está. Si el aparato la exige, Bridge lo dice.
- Órdenes fijas, armadas en `AdbCommands.kt`; nada de lo que llega del buzón o de una pantalla se pasa tal cual
  a la consola del aparato. Los nombres de apps y carpetas se validan.

## Reglas

| | Puede |
|---|---|
| Interruptor apagado (por defecto) | Nada. Al apagarlo se corta la conexión. |
| Escuchar | Conectar, datos del aparato, lista de apps (con las del sistema), ver carpetas. |
| Interactuar | Además: teclas, abrir Ajustes / Opciones de desarrollador, instalar un APK, y desde la pantalla, con confirmación, desactivar, activar, quitar para el usuario o devolver una app. |

- Cuando hay conexión, la pantalla muestra en rojo «Depuración activa» y al cerrarla recuerda cortarla.
- Al apagar el interruptor con conexión e Interactuar, Bridge ofrece **cerrar la depuración en el aparato**
  (`settings put global adb_wifi_enabled 0; settings put global adb_enabled 0`).
- «Cortar todo» corta todas las conexiones.
- Todo queda en el Registro y en el catálogo del aparato.
- Las apps con nombres reportados como sospechosos en proyectores HY300 con chip H713 se marcan con ⚠.

## Volver a abrirla

Una vez cerrada en el aparato, Bridge no puede reabrirla por red: el aparato ya no escucha. Se abre a mano en el
aparato, con el mouse o con el teclado Bluetooth de Bridge (que no depende de la depuración):
Ajustes → Acerca de → 7 toques en «Número de compilación» → Opciones de desarrollador → Depuración USB y
«Depuración por red» (si el fabricante la trae). Una secuencia automática de teclas por Bluetooth es posible,
pero depende de cómo está armado el menú del aparato; primero hay que recorrerlo a mano una vez.

## Buzón

| t | op | Nivel | Qué hace |
|---|---|---|---|
| net | adb | escuchar | `args: {"que":"estado"\|"conectar"\|"cortar"\|"info"\|"apps"\|"ls","ruta":"/sdcard","puerto":5555}` |
| net | adbtecla | interactuar | `args: {"tecla":"HOME"}` (HOME, BACK, UP, DOWN, LEFT, RIGHT, OK, MENU, VOL_UP, VOL_DOWN, MUTE, PLAY_PAUSE, SETTINGS, POWER) |

Instalar, desactivar o quitar apps no se puede desde el buzón: solo en la pantalla del celular.
