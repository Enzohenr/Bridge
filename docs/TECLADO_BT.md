# Teclado y mouse Bluetooth (0.10.0)

Pedido por Enzo el 2 de enero de 2027, después de perder el control del proyector HY300 Pro
(192.168.1.105, «HY300PRO-6475»), que por Wi-Fi solo abre AirPlay y DLNA.

El celular se ofrece como teclado y mouse Bluetooth (perfil HID de Android 9+, `BluetoothHidDevice`).
El proyector lo ve como cualquier teclado inalámbrico, así que no hace falta instalarle nada.

## Dónde está

Aparatos → ficha del proyector (o de una TV) → **Control por Bluetooth** → «Abrir teclado y mouse».
Las teclas solo funcionan con el aparato en **Interactuar**. Al cerrar la pantalla, Bridge deja de
ofrecerse como teclado. Cada tecla y cada conexión quedan en el Registro; el mouse se anota una vez por uso.

## Emparejar (una vez)

1. En Bridge, «Hacer visible (2 min)» y aceptar el aviso de Android.
2. En el proyector: Ajustes → Bluetooth → buscar, y elegir el nombre del celular. Aceptar el código si lo pide.
3. Bridge dice «Conectado con …». Las próximas veces se conecta solo al abrir la pantalla; si no, «Conectar…».

## Teclas

| Botón | Reporte | Código | En Android |
|---|---|---|---|
| Flechas | teclado | 0x52, 0x51, 0x50, 0x4F | DPAD |
| OK | teclado | 0x28 (Enter) | ENTER / DPAD_CENTER |
| Menú | teclado | 0x65 (Aplicación) | MENU |
| Atrás | multimedia | 0x224 (AC Back) | BACK |
| Inicio | multimedia | 0x223 (AC Home) | HOME |
| Volumen −/+, Silencio | multimedia | 0xEA, 0xE9, 0xE2 | VOLUME_* |
| Pausa / seguir | multimedia | 0xCD | MEDIA_PLAY_PAUSE |
| Apagar (con confirmación) | multimedia | 0x30 (Power) | POWER |
| Ajustes (0.11.0, a probar) | multimedia | 0x19F (AL Control Panel) | puede abrir Ajustes según el aparato |

Touchpad: arrastrar mueve el puntero, un toque es clic, dos dedos mueven la rueda.

Desde la 0.10.1 la pantalla tiene dos pestañas fijas, **Botones** y **Touchpad**, y no se desplaza: en la 0.10.0
el touchpad quedaba bajo los botones y al arrastrar se corría la pantalla (Enzo, 2 ene). El touchpad ocupa casi
toda la pestaña y trae debajo Atrás, Inicio y OK.

## Límites

- Algunos fabricantes desactivan este perfil. Si el celular no lo permite, la pantalla lo dice
  («Este celular no deja usarlo como teclado Bluetooth») y queda anotado en el Registro.
- No enciende el proyector si está apagado del todo: eso queda para el infrarrojo de la placa ESP32.
- Mientras la pantalla está abierta, otro aparato emparejado con el celular también podría conectarse al teclado.

## Para Alexa (más adelante, no activo)

`App.hidRemote.press(HidKey.X, origin = "Alexa")` ya manda una tecla. Para usarlo desde los enchufes de
Alexa faltaría mantener el teclado registrado con el puente encendido y elegir qué enchufe manda qué tecla.
