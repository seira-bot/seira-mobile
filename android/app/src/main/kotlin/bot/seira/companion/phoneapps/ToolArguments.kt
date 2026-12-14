package bot.seira.companion.phoneapps

import bot.seira.companion.core.PhoneJobException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Reads the arguments of a job. The computer checked them against the tool's schema, and the phone checks again. */
internal class ToolArguments(private val values: JsonObject) {
    fun has(name: String): Boolean = values[name].let { it != null && it !is kotlinx.serialization.json.JsonNull }

    fun text(name: String): String? = (values[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    fun required(name: String): String =
        text(name)?.takeIf { it.isNotBlank() } ?: throw PhoneJobException("\"$name\" is missing.")

    fun flag(name: String): Boolean? = (values[name] as? JsonPrimitive)?.booleanOrNull

    fun number(name: String): Int? = (values[name] as? JsonPrimitive)?.intOrNull

    fun list(name: String): List<String>? =
        (values[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
}
