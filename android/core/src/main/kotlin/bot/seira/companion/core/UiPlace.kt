package bot.seira.companion.core

import kotlinx.serialization.Serializable

/**
 * The `uiPlace` field on a bot line (seira `phone-protocol/src/ui-place.ts`). [id] is a place id of the computer's
 * own map. A newer computer can send an id that this build does not know.
 */
@Serializable
data class UiPlace(val id: String)

internal object UiPlaceSerializer : LenientCardSerializer<UiPlace>(UiPlace.serializer())
