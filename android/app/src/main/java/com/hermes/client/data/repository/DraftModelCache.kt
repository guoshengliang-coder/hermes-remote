package com.hermes.client.data.repository

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class ModelOwner(val base: String?, val account: String, val device: String, val login: String?)

@Serializable
internal data class ModelKey(val owner: ModelOwner, val profile: String)

@Serializable
internal data class ModelChoice(val model: String, val provider: String? = null)

@Serializable
internal data class SavedModel(val key: ModelKey, val choice: ModelChoice, val savedAt: Long)

/** Single writer on the application IO scope. Only confirmed, login-scoped values reach disk. */
internal class DraftModelCache(private val file: File) {
    fun load(): List<SavedModel> = runCatching {
        if (!file.isFile || file.length() > 256 * 1024) return emptyList()
        Json.decodeFromString<List<SavedModel>>(file.readText()).filter {
            it.choice.model.isNotBlank() && it.key.profile.isNotBlank()
        }.takeLast(32)
    }.getOrDefault(emptyList())

    fun save(values: List<SavedModel>) {
        runCatching {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(Json.encodeToString(values))
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
