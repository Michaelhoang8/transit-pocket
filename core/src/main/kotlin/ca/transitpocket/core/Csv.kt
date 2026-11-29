package ca.transitpocket.core

import java.io.PushbackReader
import java.io.Reader

/**
 * Streaming bounded RFC-4180-style records, including quoted commas/newlines and escaped quotes.
 */
object Csv {
    fun rows(source: Reader, consume: (Map<String, String>) -> Unit) {
        val input = PushbackReader(source.buffered(), 1)
        var header: List<String>? = null
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var closedQuote = false
        var started = false
        var count = 0
        var firstCharacter = true
        fun value() {
            require(row.size < 64) { "Too many CSV columns" }
            row += field.toString()
            field.clear()
            closedQuote = false
            started = false
        }
        fun record() {
            value()
            if (header == null) {
                row[0] = row[0].removePrefix("\uFEFF")
                require(row.none { it.isEmpty() } && row.distinct().size == row.size) {
                    "Invalid CSV header"
                }
                header = row.toList()
            } else {
                require(row.size == header!!.size) { "CSV row width differs from header" }
                require(++count <= 1_500_000) { "CSV row limit" }
                consume(header!!.zip(row).toMap())
            }
            row = mutableListOf()
        }
        while (true) {
            val raw = input.read()
            if (raw == -1) break
            val c = raw.toChar()
            if (firstCharacter) {
                firstCharacter = false
                if (c == '\uFEFF') continue
            }
            require(c != '\u0000') { "NUL in CSV" }
            if (quoted) {
                if (c == '"') {
                    val next = input.read()
                    if (next == '"'.code) field.append('"')
                    else {
                        quoted = false
                        closedQuote = true
                        if (next != -1) input.unread(next)
                    }
                } else field.append(c)
            } else
                when (c) {
                    '"' -> {
                        require(!started && field.isEmpty() && !closedQuote) {
                            "Quote inside unquoted field"
                        }
                        quoted = true
                        started = true
                    }
                    ',' -> value()
                    '\n',
                    '\r' -> {
                        if (c == '\r') {
                            val next = input.read()
                            if (next != '\n'.code && next != -1) input.unread(next)
                        }
                        record()
                    }
                    else -> {
                        require(!closedQuote) { "Unexpected text after closing quote" }
                        field.append(c)
                        started = true
                    }
                }
            require(field.length <= 4096) { "CSV field size limit" }
        }
        require(!quoted) { "Unterminated quoted field" }
        if (started || closedQuote || field.isNotEmpty() || row.isNotEmpty()) record()
        require(header != null) { "Missing CSV header" }
    }
}
