package com.noop.ai

import android.content.Context
import android.net.Uri
import com.noop.analytics.WeightStats
import com.noop.data.WeightValidation
import org.json.JSONObject

/**
 * Reads a bathroom scale's display from a photo (Boop), the same way [BpPhotoReader] reads a blood
 * pressure monitor: the wearer's own Coach provider and key, opt-in, and the result only PRE-FILLS the
 * weigh-in for the wearer to check and save.
 */
object WeightPhotoReader {

    /** What was read, already converted to kilograms, plus the unit the scale showed. */
    data class Result(val kg: Double, val shownUnit: String)

    private const val PROMPT =
        "This photo shows the display of a bathroom scale. Read the weight exactly as shown. Seven-segment " +
            "digits: read carefully (a 7 has no bottom bar, a 1 is a single right-hand bar) and keep the decimal " +
            "point if there is one. Give the unit the display shows: \"kg\", \"lb\", or \"st\" (stone; then give " +
            "the total in pounds as lb). If no unit is visible, use null. Reply with ONLY this JSON, no other " +
            "text: {\"weight\": number, \"unit\": \"kg\" or \"lb\" or null}. If you cannot read the weight " +
            "with confidence, reply {\"error\": \"unreadable\"}."

    /** [preferImperial] decides the unit when the scale shows none. */
    suspend fun read(ctx: Context, image: Uri, preferImperial: Boolean): Result =
        parseReply(BpPhotoReader.ask(ctx, image, PROMPT), preferImperial)

    /** Parse and validate the model's reply. Internal for unit tests. */
    internal fun parseReply(reply: String, preferImperial: Boolean): Result {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        val json = (if (start >= 0 && end > start) runCatching { JSONObject(reply.substring(start, end + 1)) }.getOrNull() else null)
            ?: throw Exception("Couldn't read the weight from that photo. Try a sharper, straight-on shot.")
        if (json.has("error")) throw Exception("The display wasn't readable. Try again with less glare, filling the frame.")
        val value = when (val v = json.opt("weight")) {
            is Number -> v.toDouble()
            is String -> v.trim().replace(',', '.').toDoubleOrNull()
            else -> null
        } ?: throw Exception("Couldn't read the weight from that photo. Try a sharper, straight-on shot.")
        val unit = json.optString("unit", "").trim().lowercase().let {
            when (it) { "kg", "kgs" -> "kg"; "lb", "lbs", "st" -> "lb"; else -> if (preferImperial) "lb" else "kg" }
        }
        val kg = if (unit == "lb") WeightStats.lbToKg(value) else value
        val problem = WeightValidation.problemKg(kg)
        if (problem != null) throw Exception("The weight read from the photo doesn't look right ($problem). Please enter it by hand.")
        return Result((kg * 100).toLong() / 100.0, unit)
    }
}
