package dev.chaik.remember.core.raskobki

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

@Serializable
data class RaskobkiAvatarSettings(
    val seed: String?,
    val engine: String?,
    val options: Map<String, Int>,
) {
    companion object {
        internal fun fromProfile(profile: JsonObject): RaskobkiAvatarSettings? {
            val seed = profile.nonBlankString("avatarSeed")
            val avatar = profile["avatar"] as? JsonObject
            val engine = avatar?.nonBlankString("engine")
            val options = (avatar?.get("options") as? JsonObject).orEmpty().mapNotNull { (key, value) ->
                val index = (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                index?.takeIf { it >= 0 }?.let { key to it }
            }.toMap()
            return if (seed == null && engine == null && options.isEmpty()) null
            else RaskobkiAvatarSettings(seed, engine, options)
        }

        private fun JsonObject.nonBlankString(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
    }
}
