package com.simpsons.arcade

import java.io.File

/**
 * The The Simpsons Arcade options of the PC launcher (launcher/src/project.cpp: ExtraSection, ExtraToggle and
 * ExtraChoice), with the same setting names. They are written to simpsons.toml in the app folder,
 * the file the game reads (simpsons/android_v010/main_android_v010.cpp).
 *
 * [Toggle.applied] is false where the game code for the option is not in the Android build yet: the
 * PC hooks in simpsons/src (cheats.cpp, hotkeys.cpp, ...) are compiled for ReXGlue v0.12 only.
 */
object SimpsonsOptions {
    const val FILE_NAME = "simpsons.toml"
    private const val HEADER = "# The Simpsons Arcade settings (written by the launcher)"

    class Toggle(val key: String, val title: String, val help: String, val applied: Boolean)

    val frameCounter = Toggle(
        "simpsons_show_fps", "Contador de FPS",
        "Muestra la tasa de imagen en una esquina.", applied = false,
    )

    /** Vibration of the phone on hits and hops, from the touch overlay. Off by default. */
    val vibration = Toggle(
        "simpsons_vibration", "Vibración",
        "Vibra el teléfono al golpear y al saltar. Solo con los controles táctiles.", applied = false,
    )

    fun settingsFile(appRoot: File): File = File(appRoot, FILE_NAME)

    /** Reads `key = value` lines. Comments and other lines are ignored. */
    fun read(file: File): Map<String, String> {
        if (!file.isFile) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (line in file.readLines()) {
            val t = line.trim()
            val eq = t.indexOf('=')
            if (t.isEmpty() || t.startsWith("#") || eq <= 0) continue
            out[t.substring(0, eq).trim()] = t.substring(eq + 1).trim()
        }
        return out
    }

    /**
     * Sets [values] in the file. Every other line stays as it is, because the game writes its own
     * settings to the same file. A key that is not in the file yet is added at the end.
     */
    fun update(file: File, values: Map<String, String>) {
        val lines = if (file.isFile) file.readLines().toMutableList() else mutableListOf(HEADER)
        val written = HashSet<String>()
        for (i in lines.indices) {
            val t = lines[i].trim()
            val eq = t.indexOf('=')
            if (t.isEmpty() || t.startsWith("#") || eq <= 0) continue
            val key = t.substring(0, eq).trim()
            val value = values[key] ?: continue
            lines[i] = "$key = $value"
            written.add(key)
        }
        for ((key, value) in values) if (key !in written) lines.add("$key = $value")
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) throw java.io.IOException("No se pudo guardar ${file.name}")
    }
}
