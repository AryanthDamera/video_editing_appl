package com.arya.videoeditor.data

import android.util.AtomicFile
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Crash-safe storage for autosave and named editing projects. */
class EditorProjectStorage(filesDir: File) {
    private val autosaveFile = AtomicFile(File(filesDir, "arya_editor_autosave.json"))
    private val projectsDir = File(filesDir, "projects").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): EditorProject? = read(autosaveFile)

    fun loadProject(id: String): EditorProject? {
        if (!id.matches(Regex("[A-Za-z0-9-]+"))) return null
        return read(AtomicFile(File(projectsDir, "$id.json")))
    }

    fun loadProjects(): List<EditorProject> =
        projectsDir.listFiles { file -> file.isFile && file.extension == "json" }
            ?.mapNotNull { file -> runCatching { read(AtomicFile(file)) }.getOrNull() }
            ?.sortedByDescending { File(projectsDir, "${it.id}.json").lastModified() }
            ?: emptyList()

    fun save(project: EditorProject): String? = write(autosaveFile, project)

    fun saveProject(project: EditorProject): String? {
        if (!project.id.matches(Regex("[A-Za-z0-9-]+"))) return "Invalid project ID"
        return write(AtomicFile(File(projectsDir, "${project.id}.json")), project)
    }

    fun deleteProject(id: String): Boolean {
        if (!id.matches(Regex("[A-Za-z0-9-]+"))) return false
        val file = File(projectsDir, "$id.json")
        return !file.exists() || file.delete()
    }

    private fun read(file: AtomicFile): EditorProject? {
        if (!file.baseFile.exists()) return null
        return runCatching {
            file.openRead().bufferedReader(Charsets.UTF_8).use { reader ->
                json.decodeFromString<EditorProject>(reader.readText())
            }
        }.getOrNull()
    }

    private fun write(file: AtomicFile, project: EditorProject): String? {
        var output: java.io.FileOutputStream? = null
        return try {
            output = file.startWrite()
            output.write(json.encodeToString(project).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
            null
        } catch (error: Exception) {
            output?.let { file.failWrite(it) }
            error.message ?: "Could not save project"
        }
    }
}
