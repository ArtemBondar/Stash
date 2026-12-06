package org.example.stash

import kotlinx.serialization.json.*

private const val MAX_MESSAGES = 2_000

/** Imports the single-chat Telegram Desktop JSON export, never interpreting media as text. */
internal fun parseTelegramExport(input: String): ImportPreview {
    val root = try { Json.parseToJsonElement(input) as? JsonObject } catch (_: Exception) { null }
        ?: throw IllegalArgumentException("Choose a Telegram Desktop JSON export.")
    val type = root["type"]?.jsonPrimitive?.contentOrNull
    require(type == "saved_messages" || (type == "personal_chat" &&
        root["name"]?.jsonPrimitive?.contentOrNull == "Saved Messages")) { "Choose the Saved Messages chat export." }
    val messages = root["messages"] as? JsonArray ?: throw IllegalArgumentException("The export has no message list.")
    require(messages.size <= MAX_MESSAGES) { "This export exceeds the 2,000-message limit." }
    val accepted = mutableListOf<ImportMessage>()
    val skipped = mutableListOf<ImportSkipped>()
    for ((index, entry) in messages.withIndex()) {
        val message = entry as? JsonObject
        val value = try { message?.let(::readImportMessage) } catch (_: Exception) { null }
        if (value == null) skipped += ImportSkipped(index + 1, "Unsupported or invalid message") else accepted += value
    }
    return ImportPreview(accepted, skipped)
}

private fun readImportMessage(message: JsonObject): ImportMessage? {
    if (message["type"]?.jsonPrimitive?.contentOrNull != "message") return null
    // Captions without their attachment, and hidden link destinations, would lose data.
    if (listOf("photo", "file", "media_type", "mime_type", "sticker_emoji", "poll", "location_information", "contact_information", "game_title").any { it in message }) return null
    if ((message["text_entities"] as? JsonArray)?.any {
        (it as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull == "text_link"
    } == true) return null
    val seconds = message["date_unixtime"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return null
    if (seconds < 0 || seconds > Long.MAX_VALUE / 1000) return null
    val text = when (val value = message["text"]) {
        is JsonPrimitive -> if (value.isString) value.content else return null
        is JsonArray -> buildString {
            for (part in value) when (part) {
                is JsonPrimitive -> if (part.isString) append(part.content) else return null
                is JsonObject -> {
                    if (part["type"]?.jsonPrimitive?.contentOrNull == "text_link") return null
                    append(part["text"]?.jsonPrimitive?.contentOrNull ?: return null)
                }
                else -> return null
            }
        }
        else -> return null
    }
    return if (text.isBlank()) null else ImportMessage(text, seconds * 1000)
}
