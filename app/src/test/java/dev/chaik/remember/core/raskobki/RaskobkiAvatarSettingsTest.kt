package dev.chaik.remember.core.raskobki

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RaskobkiAvatarSettingsTest {
    @Test
    fun readsFirestoreOptionsAndRestoresThemFromCache() {
        val fields = Json.parseToJsonElement(
            """
            {
                "displayName": {"stringValue": "Игрок"},
                "avatarSeed": {"stringValue": "player-seed"},
                "avatar": {"mapValue": {"fields": {
                    "engine": {"stringValue": "userpic_engine4_with_hats_v8"},
                    "options": {"mapValue": {"fields": {
                        "head": {"integerValue": "0"},
                        "outfit": {"integerValue": "2"}
                    }}}
                }}}
            }
            """.trimIndent(),
        ).jsonObject

        val settings = checkNotNull(RaskobkiAvatarSettings.fromProfile(firestoreFields(fields)))
        assertEquals(
            RaskobkiAvatarSettings("player-seed", "userpic_engine4_with_hats_v8", mapOf("head" to 0, "outfit" to 2)),
            settings,
        )
        val stored = Json.encodeToString(RaskobkiAvatarSettings.serializer(), settings)
        assertEquals(settings, Json.decodeFromString<RaskobkiAvatarSettings>(stored))
    }

    @Test
    fun handlesOldAndMalformedProfiles() {
        fun read(profile: String) = RaskobkiAvatarSettings.fromProfile(Json.parseToJsonElement(profile).jsonObject)

        assertNull(read("""{"displayName":"Игрок","avatar":null}"""))
        assertEquals(RaskobkiAvatarSettings("old-seed", null, emptyMap()), read("""{"avatarSeed":"old-seed"}"""))
        assertEquals(
            RaskobkiAvatarSettings(null, "new-engine", mapOf("head" to 1)),
            read("""{"avatar":{"engine":"new-engine","options":{"head":1,"hair":"2","hat":-1,"eyes":true}}}"""),
        )
    }
}
