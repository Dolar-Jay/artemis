package dev.artemis.voice

import org.json.JSONObject

/** Validate RFC 8259 grammar before org.json (whose Android parser also accepts non-JSON syntax).
 * Reject duplicate keys and excessive nesting so ambiguous model output cannot become an action.
 */
internal object StrictJson {
    fun objectOnly(raw: String): JSONObject {
        Scanner(raw).validateObject()
        return JSONObject(raw)
    }

    private class Scanner(private val text: String) {
        private var position = 0
        private fun peek(): Char? = text.getOrNull(position)
        private fun whitespace() { while (peek() in listOf(' ', '\t', '\n', '\r')) position++ }
        private fun take(char: Char) { require(peek() == char); position++ }
        fun validateObject() {
            whitespace(); require(peek() == '{'); value(0); whitespace(); require(position == text.length)
        }
        private fun value(depth: Int) {
            require(depth <= 64)
            whitespace()
            when (peek()) {
                '{' -> {
                    position++; whitespace()
                    val keys = HashSet<String>()
                    if (peek() != '}') while (true) {
                        whitespace(); val key = string(); require(keys.add(key)); whitespace(); take(':'); value(depth + 1); whitespace()
                        if (peek() != ',') break
                        position++
                    }
                    take('}')
                }
                '[' -> {
                    position++; whitespace()
                    if (peek() != ']') while (true) {
                        value(depth + 1); whitespace(); if (peek() != ',') break; position++
                    }
                    take(']')
                }
                '"' -> string()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> number()
            }
        }
        private fun literal(value: String) { require(text.startsWith(value, position)); position += value.length }
        private fun number() {
            if (peek() == '-') position++
            if (peek() == '0') position++ else {
                require(peek() in '1'..'9'); position++
                while (peek() in '0'..'9') position++
            }
            if (peek() == '.') { position++; require(peek() in '0'..'9'); while (peek() in '0'..'9') position++ }
            if (peek() == 'e' || peek() == 'E') {
                position++; if (peek() == '+' || peek() == '-') position++
                require(peek() in '0'..'9'); while (peek() in '0'..'9') position++
            }
        }
        private fun string(): String {
            take('"')
            val result = StringBuilder()
            while (true) {
                val char = peek() ?: error("Incomplete string")
                position++
                when {
                    char == '"' -> return result.toString()
                    char == '\\' -> {
                        val escaped = peek() ?: error("Incomplete escape")
                        position++
                        result.append(when (escaped) {
                            '"', '\\', '/' -> escaped
                            'b' -> '\b'
                            'f' -> '\u000c'
                            'n' -> '\n'
                            'r' -> '\r'
                            't' -> '\t'
                            'u' -> {
                                require(position + 4 <= text.length)
                                val hex = text.substring(position, position + 4)
                                require(hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
                                position += 4
                                hex.toInt(16).toChar()
                            }
                            else -> error("Invalid escape")
                        })
                    }
                    else -> { require(char.code >= 0x20); result.append(char) }
                }
            }
        }
    }
}
