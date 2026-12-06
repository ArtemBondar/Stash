package org.example.stash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal data class TelegramMessage(val text: String, val createdAt: Long)
internal data class TelegramSkipped(val position: Int, val reason: String)
internal data class TelegramExport(val messages: List<TelegramMessage>, val skipped: List<TelegramSkipped>)
private const val MAX_MESSAGES = 2_000

/** Imports the single-chat Telegram Desktop JSON export, never interpreting media as text. */
internal fun parseTelegramExport(input: String): TelegramExport {
    val root = try { Json.parseToJsonElement(input) as? JsonObject } catch (_: Exception) { null }
        ?: throw IllegalArgumentException("Choose a Telegram Desktop JSON export.")
    val type = root["type"]?.jsonPrimitive?.contentOrNull
    require(type == "saved_messages" || (type == "personal_chat" &&
        root["name"]?.jsonPrimitive?.contentOrNull == "Saved Messages")) { "Choose the Saved Messages chat export." }
    val messages = root["messages"] as? JsonArray ?: throw IllegalArgumentException("The export has no message list.")
    require(messages.size <= MAX_MESSAGES) { "This export exceeds the 2,000-message limit." }
    val accepted = mutableListOf<TelegramMessage>()
    val skipped = mutableListOf<TelegramSkipped>()
    for ((index, entry) in messages.withIndex()) {
        val message = entry as? JsonObject
        val value = try { message?.let(::readTelegramMessage) } catch (_: Exception) { null }
        if (value == null) skipped += TelegramSkipped(index + 1, "Unsupported or invalid message") else accepted += value
    }
    return TelegramExport(accepted, skipped)
}

private fun readTelegramMessage(message: JsonObject): TelegramMessage? {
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
    return if (text.isBlank()) null else TelegramMessage(text, seconds * 1000)
}

internal class TelegramImportSession(
    export: TelegramExport,
    existing: List<Capture>,
    private val store: CaptureStore,
    makeCapture: (TelegramMessage) -> Capture,
    private val onSaved: () -> Unit,
) {
    val skipped = export.skipped
    private val seen = existing.mapTo(mutableSetOf()) { it.text }
    val entries = export.messages.map { message -> TelegramImportEntry(makeCapture(message), !seen.add(message.text)) }
    var includeDuplicates by mutableStateOf(false)
    var busy by mutableStateOf(false); private set
    var started by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var saved by mutableStateOf(0); private set
    val duplicateCount get() = entries.count { it.duplicate }

    suspend fun run() {
        if (busy) return
        busy = true
        started = true
        error = null
        try {
            for (entry in entries) {
                if (entry.done || (entry.duplicate && !includeDuplicates)) continue
                store.capture(entry.capture)
                entry.done = true
                saved++
            }
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            error = "Import paused. Retry to continue; already saved items will not be repeated."
        } finally {
            onSaved()
            busy = false
        }
    }
}

internal class TelegramImportEntry(val capture: Capture, val duplicate: Boolean) {
    var done = false
}
