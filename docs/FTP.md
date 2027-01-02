# Explorador FTP (0.12.0)

Pedido por Enzo el 2 de enero de 2027 («Un explorador FTP»), para el servidor FTP que activa desde el gestor de
archivos del proyector HY300 Pro (192.168.1.105, puerto 3922).

- Cliente propio en `FtpClient.kt`, modo pasivo. Los datos van siempre a la IP del aparato: se ignora la dirección
  que el servidor anuncie en PASV.
- **La clave no se guarda.** En el proyector cambia cada vez que se activa el servicio, así que se escribe al
  conectar. Se guardan el usuario y el puerto. Ni la clave ni el usuario van al Registro ni al buzón.
  Si la clave es vieja, Bridge dice «Usuario o clave incorrectos. Si reactivaste el servicio en el aparato, la clave cambió».
- Interruptor propio por aparato (ficha → Explorador FTP), apagado por defecto. Al apagarlo se corta la conexión.

| Nivel | Puede |
|---|---|
| Escuchar | Ver carpetas y descargar archivos al celular (el celular pregunta dónde guardarlos). |
| Interactuar | Además subir archivos, crear carpetas y renombrar. Borrar pide confirmación en pantalla. |

- Aviso rojo mientras hay conexión y recordatorio al cerrar. «Cortar todo» corta todas las conexiones FTP.
- Lo que muestra el FTP es el almacenamiento del usuario, no las apps del sistema (para eso está la depuración por red).
- Detener el servicio en el aparato cuando no se use: mientras está activo, cualquiera en el Wi-Fi con la clave entra.

Buzón: `net ftp` (escuchar) con `{"que":"estado"}` o `{"que":"ls","ruta":"/"}`. Solo lista; conectar,
descargar y todo lo demás se hace en la pantalla del celular.
