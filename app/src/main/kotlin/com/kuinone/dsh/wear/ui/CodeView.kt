package com.kuinone.dsh.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text

/**
 * A line-numbered, lightly highlighted code block.
 *
 * A real tokenizer is overkill on a 400 px watch: keywords, strings, numbers and comments cover
 * almost every file people actually read there, and the line gutter is what makes a diff or a stack
 * trace legible when it wraps.
 */
private val KEYWORDS = setOf(
    "package", "import", "fun", "val", "var", "class", "object", "interface", "enum", "when", "if",
    "else", "for", "while", "return", "null", "true", "false", "suspend", "override", "private",
    "public", "internal", "protected", "const", "data", "sealed", "inline", "try", "catch", "throw",
    "function", "let", "const", "export", "async", "await", "new", "this", "type", "interface",
    "def", "elif", "None", "True", "False", "lambda", "fn", "pub", "use", "mod", "impl", "match",
    "struct", "void", "int", "char", "float", "double", "bool", "unsigned", "static", "switch",
    "case", "break", "continue", "do", "sizeof", "include", "define",
)

@Composable
fun CodeView(code: String, modifier: Modifier = Modifier) {
    val gutter = MaterialTheme.colorScheme.outline
    val body = MaterialTheme.colorScheme.onSurfaceVariant
    val lines = code.split('\n')
    val mono = FontFamily.Monospace
    androidx.compose.foundation.layout.Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        lines.forEachIndexed { index, line ->
            Row(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = (index + 1).toString(),
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    fontFamily = mono,
                    color = gutter,
                    modifier = Modifier.width(22.dp).padding(end = 4.dp),
                )
                Text(
                    text = highlight(line),
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    fontFamily = mono,
                    color = body,
                )
            }
        }
    }
}

private fun highlight(line: String): AnnotatedString = buildAnnotatedString {
    append(line)
    val trimmed = line.trimStart()
    if (trimmed.startsWith("//") || trimmed.startsWith("#") || trimmed.startsWith("--")) {
        addStyle(SpanStyle(color = Color(0xFF6E7B7F)), 0, line.length)
        return@buildAnnotatedString
    }
    // strings first: keywords inside a literal must not be recoloured
    val strings = Regex("\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)*'").findAll(line)
    strings.forEach { addStyle(SpanStyle(color = Color(0xFF9BD38A)), it.range.first, it.range.last + 1) }
    Regex("\\b\\d+(\\.\\d+)?\\b").findAll(line).forEach {
        addStyle(SpanStyle(color = Color(0xFFE0A96D)), it.range.first, it.range.last + 1)
    }
    Regex("\\b[A-Za-z_][A-Za-z0-9_]*\\b").findAll(line).forEach { match ->
        if (match.value in KEYWORDS) {
            addStyle(SpanStyle(color = Color(0xFF8AB4F8), fontWeight = FontWeight.Medium), match.range.first, match.range.last + 1)
        }
    }
}
