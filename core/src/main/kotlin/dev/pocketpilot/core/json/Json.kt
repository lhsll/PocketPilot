package dev.pocketpilot.core.json

/**
 * 一个零依赖的极简 JSON 实现。
 *
 * core 模块刻意不引入 kotlinx.serialization / gson / org.json：
 * 这样同一份代码既能编译进 Android APK，也能用 kotlinc 直接在 JVM 上跑
 * （见 scripts/run-core-tests.sh），调试链路更短。
 */
sealed class JsonValue {
    data class Obj(val fields: Map<String, JsonValue>) : JsonValue()
    data class Arr(val items: List<JsonValue>) : JsonValue()
    data class Str(val value: String) : JsonValue()
    data class Num(val value: Double) : JsonValue()
    data class Bool(val value: Boolean) : JsonValue()
    data object Null : JsonValue()

    fun opt(key: String): JsonValue? = (this as? Obj)?.fields?.get(key)

    fun str(key: String): String? = when (val v = opt(key)) {
        is Str -> v.value
        is Num -> v.asStringLenient()
        is Bool -> v.value.toString()
        else -> null
    }

    fun int(key: String): Int? = opt(key)?.asIntLenient()

    fun double(key: String): Double? = opt(key)?.asDoubleLenient()

    fun bool(key: String): Boolean? = opt(key)?.asBoolLenient()

    fun asStringLenient(): String? = when (this) {
        is Str -> value
        is Num -> if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e15) value.toLong().toString() else value.toString()
        is Bool -> value.toString()
        else -> null
    }

    fun asIntLenient(): Int? = when (this) {
        is Num -> value.toInt()
        is Str -> value.trim().toIntOrNull()
        else -> null
    }

    fun asDoubleLenient(): Double? = when (this) {
        is Num -> value
        is Str -> value.trim().toDoubleOrNull()
        else -> null
    }

    fun asBoolLenient(): Boolean? = when (this) {
        is Bool -> value
        is Str -> when (value.trim().lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
        else -> null
    }

    companion object {
        fun obj(vararg pairs: Pair<String, JsonValue>): Obj = Obj(linkedMapOf(*pairs))
        fun str(value: String): Str = Str(value)
        fun num(value: Number): Num = Num(value.toDouble())
        fun bool(value: Boolean): Bool = Bool(value)
        fun arr(vararg values: JsonValue): Arr = Arr(values.toList())
    }
}

class JsonParseException(message: String) : Exception(message)

object Json {

    fun parse(text: String): JsonValue {
        val parser = Parser(text)
        parser.skipWhitespace()
        val value = parser.readValue()
        parser.skipWhitespace()
        if (!parser.atEnd()) {
            throw JsonParseException("JSON 结束后仍有多余内容（位置 ${parser.position()}）")
        }
        return value
    }

    fun stringify(value: JsonValue): String {
        val sb = StringBuilder()
        write(value, sb)
        return sb.toString()
    }

    private fun write(value: JsonValue, sb: StringBuilder) {
        when (value) {
            is JsonValue.Obj -> {
                sb.append('{')
                var first = true
                for ((k, v) in value.fields) {
                    if (!first) sb.append(',')
                    first = false
                    appendString(k, sb)
                    sb.append(':')
                    write(v, sb)
                }
                sb.append('}')
            }
            is JsonValue.Arr -> {
                sb.append('[')
                value.items.forEachIndexed { index, item ->
                    if (index > 0) sb.append(',')
                    write(item, sb)
                }
                sb.append(']')
            }
            is JsonValue.Str -> appendString(value.value, sb)
            is JsonValue.Num -> {
                val d = value.value
                if (d % 1.0 == 0.0 && kotlin.math.abs(d) < 1e15) sb.append(d.toLong()) else sb.append(d)
            }
            is JsonValue.Bool -> sb.append(value.value)
            JsonValue.Null -> sb.append("null")
        }
    }

    private fun appendString(value: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') sb.append("\\u").append(ch.code.toString(16).padStart(4, '0')) else sb.append(ch)
            }
        }
        sb.append('"')
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun atEnd(): Boolean = index >= text.length

        fun position(): Int = index

        fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        fun readValue(): JsonValue {
            if (atEnd()) throw JsonParseException("意外的结尾：缺少 JSON 值")
            return when (val ch = text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> JsonValue.Str(readString())
                't' -> {
                    expect("true"); JsonValue.Bool(true)
                }
                'f' -> {
                    expect("false"); JsonValue.Bool(false)
                }
                'n' -> {
                    expect("null"); JsonValue.Null
                }
                else -> if (ch == '-' || ch.isDigit()) readNumber()
                else throw JsonParseException("无法识别的字符 '$ch'（位置 $index）")
            }
        }

        private fun readObject(): JsonValue {
            index++ // '{'
            val fields = LinkedHashMap<String, JsonValue>()
            skipWhitespace()
            if (!atEnd() && text[index] == '}') {
                index++
                return JsonValue.Obj(fields)
            }
            while (true) {
                skipWhitespace()
                if (atEnd() || text[index] != '"') throw JsonParseException("对象的键必须是字符串（位置 $index）")
                val key = readString()
                skipWhitespace()
                if (atEnd() || text[index] != ':') throw JsonParseException("键 '$key' 后缺少 ':'（位置 $index）")
                index++
                skipWhitespace()
                fields[key] = readValue()
                skipWhitespace()
                if (atEnd()) throw JsonParseException("对象未闭合（缺少 '}'）")
                when (text[index]) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return JsonValue.Obj(fields)
                    }
                    else -> throw JsonParseException("对象中缺少 ',' 或 '}'（位置 $index）")
                }
            }
        }

        private fun readArray(): JsonValue {
            index++ // '['
            val items = ArrayList<JsonValue>()
            skipWhitespace()
            if (!atEnd() && text[index] == ']') {
                index++
                return JsonValue.Arr(items)
            }
            while (true) {
                skipWhitespace()
                items.add(readValue())
                skipWhitespace()
                if (atEnd()) throw JsonParseException("数组未闭合（缺少 ']'）")
                when (text[index]) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return JsonValue.Arr(items)
                    }
                    else -> throw JsonParseException("数组中缺少 ',' 或 ']'（位置 $index）")
                }
            }
        }

        private fun readString(): String {
            index++ // '"'
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) throw JsonParseException("字符串未闭合")
                when (val ch = text[index]) {
                    '"' -> {
                        index++
                        return sb.toString()
                    }
                    '\\' -> {
                        index++
                        if (atEnd()) throw JsonParseException("转义序列未完成")
                        when (val esc = text[index]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = text.substring(index + 1, minOf(index + 5, text.length))
                                if (hex.length < 4) throw JsonParseException("\\u 转义不完整（位置 $index）")
                                val code = hex.toIntOrNull(16) ?: throw JsonParseException("非法的 \\u 转义：$hex")
                                sb.append(code.toChar())
                                index += 4
                            }
                            else -> throw JsonParseException("不支持的转义 \\$esc")
                        }
                        index++
                    }
                    else -> {
                        sb.append(ch)
                        index++
                    }
                }
            }
        }

        private fun readNumber(): JsonValue {
            val start = index
            if (!atEnd() && text[index] == '-') index++
            while (!atEnd() && (text[index].isDigit() || text[index] in ".eE+-")) index++
            val raw = text.substring(start, index)
            val value = raw.toDoubleOrNull() ?: throw JsonParseException("非法的数字：$raw")
            return JsonValue.Num(value)
        }

        private fun expect(literal: String) {
            if (!text.startsWith(literal, index)) {
                throw JsonParseException("期望 '$literal'（位置 $index）")
            }
            index += literal.length
        }
    }
}
