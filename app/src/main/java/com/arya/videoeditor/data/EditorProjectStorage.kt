package com.arya.videoeditor.data

import android.util.AtomicFile
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Crash-safe local storage for the active editor project. */
class EditorProjectStorage(filesDir: File) {
    private val atomicFile = AtomicFile(File(filesDir, "arya_editor_autosave.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): EditorProject? {
        if (!atomicFile.baseFile.exists()) return null
        return runCatching {
            atomicFile.openRead().bufferedReader(Charsets.UTF_8).use { reader ->
                json.decodeFromString<EditorProject>(reader.readText())
            }
        }.getOrNull()
    }

    fun save(project: EditorProject): String? {
        var output: java.io.FileOutputStream? = null
        return try {
            output = atomicFile.startWrite()
            output.write(json.encodeToString(project).toByteArray(Charsets.UTF_8))
            atomicFile.finishWrite(output)
            null
        } catch (error: Exception) {
            output?.let { atomicFile.failWrite(it) }
            error.message ?: "Could not save project"
        }
    }
}