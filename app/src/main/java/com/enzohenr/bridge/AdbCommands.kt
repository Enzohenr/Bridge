package com.enzohenr.bridge

/**
 * Lo que Bridge le pide a un aparato Android por depuración por red. Solo órdenes fijas, armadas aquí:
 * nada de lo que llega del buzón o de una pantalla se pasa tal cual a la consola del aparato.
 */
object AdbCommands {
    /** Teclas que se pueden mandar (código de tecla de Android). */
    enum class Key(val label: String, val code: Int) {
        HOME("Inicio", 3), BACK("Atrás", 4), UP("Arriba", 19), DOWN("Abajo", 20), LEFT("Izquierda", 21),
        RIGHT("Derecha", 22), OK("OK", 23), VOL_UP("Subir volumen", 24), VOL_DOWN("Bajar volumen", 25),
        POWER("Apagar", 26), MENU("Menú", 82), MUTE("Silencio", 164), SETTINGS("Ajustes", 176),
        PLAY_PAUSE("Pausa / seguir", 85);
        companion object { fun parse(s: String?) = entries.firstOrNull { it.name.equals(s, true) } }
    }

    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val SAFE_PATH = Regex("^/[A-Za-z0-9._@+ ()\\-/]*$")

    fun validPackage(p: String) = p.length <= 200 && PACKAGE.matches(p)
    fun validPath(p: String) = p.length <= 300 && SAFE_PATH.matches(p) && "/../" !in "$p/" && !p.endsWith("/..")

    const val INFO = "shell:echo \"\$(getprop ro.product.manufacturer)|\$(getprop ro.product.model)|" +
        "\$(getprop ro.build.version.release)|\$(getprop ro.board.platform)|\$(getprop ro.build.display.id)\""
    const val APPS_INSTALLED = "shell:pm list packages"
    const val APPS_ALL = "shell:pm list packages -u"
    const val APPS_SYSTEM = "shell:pm list packages -u -s"
    const val APPS_DISABLED = "shell:pm list packages -d"
    const val OPEN_SETTINGS = "shell:am start -a android.settings.SETTINGS"
    const val OPEN_DEVELOPER = "shell:am start -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS"
    /** Apaga la depuración del aparato (también la de red). Corta esta misma conexión. */
    const val CLOSE_DEBUGGING = "shell:settings put global adb_wifi_enabled 0; settings put global adb_enabled 0"

    fun key(k: Key) = "shell:input keyevent ${k.code}"
    fun list(path: String): String { require(validPath(path)); return "shell:ls -la '$path'" }
    fun disable(p: String): String { require(validPackage(p)); return "shell:pm disable-user --user 0 $p" }
    fun enable(p: String): String { require(validPackage(p)); return "shell:pm enable $p" }
    /** Quita la app solo para el usuario; se puede devolver con [restore]. */
    fun uninstall(p: String): String { require(validPackage(p)); return "shell:pm uninstall -k --user 0 $p" }
    fun restore(p: String): String { require(validPackage(p)); return "shell:cmd package install-existing $p" }
    fun install(size: Long): String { require(size in 1..(500L shl 20)); return "exec:cmd package install -S $size" }

    data class App(val pkg: String, val system: Boolean, val disabled: Boolean, val removed: Boolean)

    fun packages(out: String): Set<String> = out.lineSequence().map { it.trim() }
        .filter { it.startsWith("package:") }.map { it.removePrefix("package:").trim() }.filter { validPackage(it) }.toSet()

    fun apps(all: String, installed: String, system: String, disabled: String): List<App> {
        val inst = packages(installed); val sys = packages(system); val dis = packages(disabled)
        return packages(all).map { App(it, it in sys, it in dis, it !in inst) }.sortedWith(compareBy({ !it.system }, { it.pkg }))
    }

    data class Entry(val name: String, val dir: Boolean, val size: String, val raw: String)

    /** Lee la salida de «ls -la» (formato de toybox de Android). */
    fun entries(out: String): List<Entry> = out.lineSequence().mapNotNull { line ->
        val parts = line.trim().split(Regex("\\s+"), limit = 8)
        if (parts.size < 8 || parts[0].length < 10 || parts[0].startsWith("total")) return@mapNotNull null
        val name = parts[7].substringBefore(" -> ")
        if (name == "." || name == "..") return@mapNotNull null
        Entry(name, parts[0][0] == 'd' || (parts[0][0] == 'l' && !name.contains('.')), parts[4], line.trim())
    }.toList()

    data class Info(val maker: String, val model: String, val android: String, val chip: String, val build: String)

    fun info(out: String): Info {
        val p = out.trim().split('|') + List(5) { "" }
        return Info(p[0], p[1], p[2], p[3], p[4])
    }

    /** Palabras de apps que se reportaron como sospechosas en proyectores HY300 con chip H713 (2026). */
    val SUSPICIOUS = listOf("hotack", "silentsdk", "storeos", "expandsdk", "eventuploadservice", "htcotaupdate", "writesn")
    fun suspicious(pkg: String) = SUSPICIOUS.any { pkg.contains(it, ignoreCase = true) }
}
