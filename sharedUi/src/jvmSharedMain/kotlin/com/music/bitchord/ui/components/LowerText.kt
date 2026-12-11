package com.music.bitchord.ui.components

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.toLowerCase
import androidx.compose.ui.unit.TextUnit
import com.music.bitchord.data.model.ContentNames

/**
 * The app writes everything in lower case. Every screen draws its text through
 * this instead of material3's own `Text`, so a label added later is lower case
 * too without anyone having to remember. One switch turns it off.
 */
object LowerCase {
    const val ENABLED = true

    private const val BECAUSE = "Because you have "

    private val joints = Regex("(\\s[•·]\\s|,\\s|;\\s|\\s&\\s|\\s-\\s|\\s/\\s|\\s[x×]\\s|\\sand\\s|\\s(?:feat|ft|with)\\.?\\s|\\n)")

    /**
     * Lower case, except the names of songs, artists and albums, which stay as
     * written. A line made of several ("Single • Karun") is looked at piece by piece.
     */
    fun of(text: String): String {
        if (ContentNames.has(text)) return text
        // "Because you have <name>": the sentence is written small, the name as it is.
        if (text.startsWith(BECAUSE)) return BECAUSE.lowercase() + of(text.removePrefix(BECAUSE))
        if (text.none { it.isUpperCase() }) return text
        val out = StringBuilder()
        var last = 0
        for (m in joints.findAll(text)) {
            out.append(piece(text.substring(last, m.range.first))).append(m.value.lowercase())
            last = m.range.last + 1
        }
        out.append(piece(text.substring(last)))
        return out.toString()
    }

    private fun piece(part: String): String = if (ContentNames.has(part)) part else part.lowercase()
}

@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
) {
    val shown = if (LowerCase.ENABLED) remember(text) { LowerCase.of(text) } else text
    androidx.compose.material3.Text(
        text = shown,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        onTextLayout = onTextLayout,
        style = style,
    )
}

@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    inlineContent: Map<String, InlineTextContent> = mapOf(),
    onTextLayout: (TextLayoutResult) -> Unit = {},
    style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
) {
    val shown = if (LowerCase.ENABLED) remember(text) { if (ContentNames.has(text.text)) text else text.toLowerCase(LocaleList.current) } else text
    androidx.compose.material3.Text(
        text = shown,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        inlineContent = inlineContent,
        onTextLayout = onTextLayout,
        style = style,
    )
}
