# Bridge

Puente entre Claude (en la nube) y aparatos cercanos a tu celular: Bluetooth clásico,
Bluetooth LE y red local. Nació del puente de NavBie (`hola-ktm`) y es independiente.

```
Claude ──CMD──▶ issue de GitHub (buzón: repo PRIVADO aparte) ◀──lee── App Bridge ──▶ aparato
       ◀─RESP──                                       ──escribe─▶
```

- **App Android** (`app/`): lee comandos del buzón, revisa permisos, los ejecuta y responde.
- **Cliente de Claude** (`tools/bridge.py`): publica comandos y espera respuestas.
- **Protocolo**: `docs/PROTOCOLO.md`. **Plan por etapas**: `docs/PLAN.md`. **Estado**: `docs/ESTADO.md`.

## Seguridad

- El código (este repo) puede ser público. El **buzón** va en otro repo, **privado**
  (por defecto `Enzohenr/bridge-buzon`, se cambia en Ajustes → Avanzado): ahí quedan los comandos y lo que la app
  reporta de los aparatos (nombres, direcciones). Si el repo del buzón es público, la app no arranca el puente.
- Solo se aceptan comandos escritos por el usuario autorizado (por defecto `Enzohenr`).
- No se ejecutan comandos escritos antes de encender el puente.
- Nada que escriba en un aparato pasa sin permiso dado **en el celular** (etapa 2 en adelante;
  hasta entonces toda escritura responde `BLOQUEADO`). Ningún comando puede cambiar permisos.
- En la red, solo direcciones de la casa (nunca internet) y nada que hable de actualizar firmware o resetear.
- Todo queda en el registro del celular (`files/registro/AAAA-MM-DD.jsonl`).
- Sin tokens ni llaves en el código: el token se escribe en la app y se guarda cifrado;
  la llave de firma del APK vive en los secretos del repo (`BRIDGE_KEYSTORE_B64`, `BRIDGE_KEYSTORE_PASS`).
- Botón **Cortar todo** en la notificación: apaga el puente y cierra todas las conexiones.

## Token de GitHub (lo crea Enzo)

Token *fine-grained*, solo para el repo del buzón (`Enzohenr/bridge-buzon`), con permiso **Issues: Read and write**
(Metadata: read se agrega solo). Se pega en la app → Guardar.

### Control remoto de TV (0.7.0)

Disponible en **Aparatos → ficha de la TV → Control remoto**. Primer perfil probado: Sharp AQUOS LC-80LE661U. La demo no se conecta a la red. Consulta [los controles y límites](docs/CONTROL_TV.md).
