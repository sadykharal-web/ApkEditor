package com.example.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.example.ui.theme.SyntaxColors

object SyntaxHighlighter {

    fun highlightXmlLine(line: String, colors: SyntaxColors): AnnotatedString {
        return buildAnnotatedString {
            append(line)
            val trimmed = line.trimStart()
            if (trimmed.startsWith("<!--")) {
                addStyle(SpanStyle(color = colors.comment), 0, line.length)
                return@buildAnnotatedString
            }

            // Highlight tags: <tag, </tag, >, />
            Regex("</?[A-Za-z0-9_.:-]+|/?>").findAll(line).forEach { match ->
                addStyle(
                    SpanStyle(color = colors.xmlTag, fontWeight = FontWeight.SemiBold),
                    match.range.first,
                    match.range.last + 1
                )
            }

            // Highlight attributes: android:name=
            Regex("""([A-Za-z0-9_.:-]+)=""").findAll(line).forEach { match ->
                val group = match.groups[1] ?: return@forEach
                addStyle(
                    SpanStyle(color = colors.xmlAttribute),
                    group.range.first,
                    group.range.last + 1
                )
            }

            // Highlight quoted values: "..."
            Regex(""""[^"]*"""").findAll(line).forEach { match ->
                addStyle(
                    SpanStyle(color = colors.xmlValue),
                    match.range.first,
                    match.range.last + 1
                )
            }
        }
    }

    fun highlightSmaliLine(line: String, colors: SyntaxColors): AnnotatedString {
        return buildAnnotatedString {
            append(line)

            val commentIdx = line.indexOf('#')
            val codeEnd = if (commentIdx >= 0) commentIdx else line.length
            if (commentIdx >= 0) {
                addStyle(SpanStyle(color = colors.comment), commentIdx, line.length)
            }

            val codePart = line.substring(0, codeEnd)

            // Directives (.class, .method, .registers, .locals, .end)
            Regex("""\.[a-zA-Z0-9_-]+""").findAll(codePart).forEach { match ->
                addStyle(
                    SpanStyle(color = colors.smaliDirective, fontWeight = FontWeight.SemiBold),
                    match.range.first,
                    match.range.last + 1
                )
            }

            // Registers (v0, p1)
            Regex("""\b[vp]\d+\b""").findAll(codePart).forEach { match ->
                addStyle(
                    SpanStyle(color = colors.smaliRegister, fontWeight = FontWeight.Medium),
                    match.range.first,
                    match.range.last + 1
                )
            }

            // Dalvik types (Ljava/lang/String;)
            Regex("""L[A-Za-z0-9_/$]+;""").findAll(codePart).forEach { match ->
                addStyle(
                    SpanStyle(color = colors.smaliType),
                    match.range.first,
                    match.range.last + 1
                )
            }

            // Strings "..."
            Regex(""""[^"]*"""").findAll(codePart).forEach { match ->
                addStyle(
                    SpanStyle(color = colors.xmlValue),
                    match.range.first,
                    match.range.last + 1
                )
            }

            // Leading instruction opcode
            val trimmed = codePart.trimStart()
            if (trimmed.isNotEmpty() && !trimmed.startsWith(".") && !trimmed.startsWith(":")) {
                val startOffset = codePart.length - trimmed.length
                val endOffset = codePart.indexOf(' ', startOffset).let { if (it < 0) codeEnd else it }
                if (endOffset > startOffset) {
                    addStyle(
                        SpanStyle(color = colors.smaliOpcode, fontWeight = FontWeight.SemiBold),
                        startOffset,
                        endOffset
                    )
                }
            }
        }
    }
}
