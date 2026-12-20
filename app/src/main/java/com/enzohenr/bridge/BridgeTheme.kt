package com.enzohenr.bridge

/** Paletas oscuras de interfaz. Los colores de permiso, riesgo y acción son tokens distintos. */
enum class BridgeTheme(
    val key: String, val label: String,
    val bg: String, val card: String, val field: String, val edge: String,
    val text: String, val muted: String,
    val accent: String, val selection: String, val action: String, val onAction: String,
    val amber: String, val amberSurface: String, val stop: String,
) {
    MINT("mint", "Grafito y menta", "#101518", "#192226", "#24333C", "#34454F",
        "#EEF6FA", "#ACBBC3", "#97D3BB", "#294942", "#97D3BB", "#14251F", "#F5C77D", "#352B1C", "#F59D9C"),
    ICE("ice", "Petróleo y hielo", "#0B1620", "#142534", "#1C3346", "#344E65",
        "#EDF7FF", "#A9C0D2", "#A6D7FF", "#25485F", "#A6D7FF", "#152C42", "#FFC67B", "#403025", "#FFA7A9"),
    LAVENDER("lavender", "Pizarra y lavanda", "#13141E", "#1E2131", "#292D42", "#3E455E",
        "#F4F3FF", "#BCC0D7", "#C5B7F6", "#40345D", "#C5B7F6", "#251C3A", "#F6CC84", "#382E24", "#FFACB3"),
    OLIVE("olive", "Carbón y oliva", "#131614", "#1C231F", "#28352C", "#3C4A3E",
        "#F0F5EB", "#B4C1B3", "#C4D99E", "#3B4A30", "#C4D99E", "#242C18", "#F4C981", "#3B3020", "#F5A2A4"),
    RED("red", "Carbón y rojo", "#111113", "#1B1B1E", "#252529", "#44444A",
        "#F5F2F3", "#BCB9BE", "#FF858D", "#421C24", "#C9152E", "#FFF5F6", "#F5C881", "#392B20", "#FFAAA1"),
    NAVBIE("navbie", "NavBie · negro y naranja", "#000000", "#181818", "#252525", "#404040",
        "#F5F5F5", "#B3B3B3", "#FF791F", "#3A2115", "#FF6900", "#0C0C0C", "#FFD286", "#392C1A", "#FFA9A7");

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: MINT
    }
}
