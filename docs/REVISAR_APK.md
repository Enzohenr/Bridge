# Revisar APK sin instalar (0.13.0)

Pedido el 2 de enero de 2027 para revisar un APK de 3,9 MB que apareció en la carpeta Download del proyector.

Ajustes → «Revisar APK (sin instalar)» → «Elegir APK» (desde la 0.13.1; también sigue en Aparatos → «Herramientas existentes», al final de la lista). La pestaña Explorar no está en la barra de abajo. Bridge lo copia a su caché, lo lee y borra la copia:

- Paquete, versión, Android mínimo.
- Si es un pedazo (split) de otra app y de cuál (`split`, `configForSplit`), y si trae código propio (`classes.dex`).
- Permisos que pide.
- Huella SHA-256 del certificado de firma (bloque de firma v3 o v2; v1 si no hay otro) y quién lo firma.
- SHA-256 del archivo completo.

No instala ni ejecuta nada. El manifiesto se lee con un lector propio del XML binario (`ApkInspect.kt`), así que
también sirve para pedazos que el instalador de Android no abre solos.

«Dejar para Claude en el buzón» guarda solo el texto del informe en memoria (hasta que se cierre Bridge);
se lee con `net apk` (operación general). El archivo nunca sale del celular.
