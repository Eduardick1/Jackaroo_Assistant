package com.jackaroo.screencatch.vision

import com.jackaroo.screencatch.model.Rank
import com.jackaroo.screencatch.model.RankReading

internal fun tokenRank(raw: String): Rank? {
    val compact = raw.trim()
        .uppercase()
        .replace('−', '-')
        .replace('–', '-')
        .replace('—', '-')
        .replace(" ", "")
    val token = buildString(compact.length) {
        for (ch in compact) {
            if (ch.isLetterOrDigit() || ch == '-' || ch == '/') append(ch)
        }
    }
    // ML Kit may repeat a glyph inside one isolated cell. Preserve the ace's 11.
    val cleaned = if (token.length == 2 && token[0] == token[1] && token != "11")
        token.take(1) else token
    if (cleaned == "-4") return Rank.FOUR
    if (cleaned == "1/11" || cleaned == "11/1" || cleaned == "11") return Rank.ACE
    if (cleaned == "Q") return Rank.QUEEN
    if (cleaned == "J" || cleaned == "I") return Rank.JACK
    return Rank.entries.firstOrNull { it.shortLabel == cleaned }
}

/** A corner wins over a stray OCR token in the picture. A verified stroke can disambiguate 6/9. */
internal fun faceRank(corner: String, body: String, picture: Rank?, digit: Rank?): Rank? {
    val mark = tokenRank(corner)
    // The divided player-and-cards picture corroborates a split 10 even if the
    // corner was reduced to I (normally J) or misread as the ace's 11.
    if (picture == Rank.TEN && (looksLikeTen(corner) || looksLikeTen(body))) return Rank.TEN
    if (digit == Rank.SIX || digit == Rank.NINE) return digit
    return mark ?: picture ?: tokenRank(body) ?: digit
}

private fun looksLikeTen(raw: String): Boolean {
    val text = raw.uppercase().filter { it.isLetterOrDigit() }
    return text.length == 2 && text[0] in "1IL" && text[1] in "0O"
}

/** Agreement comes from separate regions, while conflicts remain unavailable to the tracker. */
internal fun faceReading(
    corner: String, body: String, picture: Rank?, digit: Rank?, cornerDigit: Rank? = null,
): RankReading {
    val mark = tokenRank(corner)
    val text = tokenRank(body)
    if (picture == Rank.TEN && (looksLikeTen(corner) || looksLikeTen(body))) {
        return RankReading(Rank.TEN, true)
    }
    // A verified special face resolves stray OCR inside its illustration.
    if (picture != null && mark == picture) return RankReading(picture, true)

    val sixNine = setOf(Rank.SIX, Rank.NINE)
    if (picture == null && digit in sixNine) {
        // This direction check repairs only the known 6/9 inversion.
        if (mark != null && mark !in sixNine || text != null && text !in sixNine) {
            return RankReading(null)
        }
        return RankReading(digit, mark == digit || text == digit || cornerDigit == digit)
    }

    val shape = picture ?: digit
    if (mark != null && shape != null && mark != shape) return RankReading(null)
    if (mark != null && text != null && mark != text && shape != mark) return RankReading(null)
    if (mark == null && shape != null && text != null && shape != text && picture == null) {
        return RankReading(null)
    }
    val rank = mark ?: shape ?: text
    val agreement = rank != null && (mark == rank && (text == rank || shape == rank) ||
        picture == rank && text == rank)
    return RankReading(rank, agreement)
}
