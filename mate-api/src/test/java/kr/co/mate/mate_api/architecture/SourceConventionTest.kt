package kr.co.mate.mate_api.architecture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.fail
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.readText

/**
 * 코드 안에 패키지 전체 경로를 쓰지 않고 import한다. 기존 위반은 `fqn-baseline.txt`(파일별 개수)로 얼려 두고 줄이기만 한다.
 * 탐지 정의는 `.agents/bin/fqn-to-imports`와 같다: import·package 줄, 주석, 문자열(템플릿 포함), 백틱 이름을 뺀 코드에서
 * `소문자.소문자(.소문자)*.대문자시작이름` 모양을 센다.
 */
class SourceConventionTest {
    @Test
    fun `main sources should not add fully qualified names`() {
        val actual = countByFile()
        val baseline = readBaseline()
        val grew = actual.filter { (file, count) -> count > (baseline[file] ?: 0) }
        val shrunk = baseline.filter { (file, count) -> (actual[file] ?: 0) < count }
        if (grew.isNotEmpty()) {
            fail(
                "코드 안에 패키지 전체 경로가 새로 생겼어요. import하고 짧은 이름을 써요. " +
                    "이름이 겹치면 `import ... as 별칭`을 써요. 기존 일괄 정리는 `.agents/bin/fqn-to-imports`.\n" +
                    grew.entries.joinToString("\n") { (file, count) -> "  $file: ${baseline[file] ?: 0} -> $count" },
            )
        }
        if (shrunk.isNotEmpty()) {
            fail(
                "전체 경로가 줄었어요. 목록(src/test/resources/$BASELINE_NAME)도 같이 줄여 주세요(줄이기만 해요).\n" +
                    shrunk.entries.joinToString("\n") { (file, count) -> "  $file: $count -> ${actual[file] ?: 0}" },
            )
        }
    }

    @Test
    fun `counts a fully qualified name in code`() {
        assertEquals(2, countFullyQualifiedNames("val a = java.util.UUID.randomUUID()\nval b: org.jooq.Condition? = null\n"))
    }

    @Test
    fun `ignores import and package lines, comments, strings and backticked names`() {
        val source =
            """
            package kr.co.mate.Foo
            import java.util.UUID
            // java.util.UUID
            /* /* org.jooq.Condition */ java.util.UUID */
            val s = "java.util.UUID"
            val c = '"'
            fun `java.util.UUID test`() {}
            """.trimIndent()
        assertEquals(0, countFullyQualifiedNames(source))
    }

    @Test
    fun `keeps scanning code after a raw string that ends with four quotes`() {
        val source = "val s = \"\"\"text\"\"\"\"\nval u = java.util.UUID.randomUUID()\n"
        assertEquals(1, countFullyQualifiedNames(source))
    }

    @Test
    fun `reads quotes inside a string template as code`() {
        val source = "val s = \"a \${map[\"k\"]} b\"\nval u = java.util.UUID.randomUUID()\n"
        assertEquals(1, countFullyQualifiedNames(source))
    }

    @Test
    fun `counts a fully qualified name inside a string template expression`() {
        val source = "val s = \"id=\${java.util.UUID.randomUUID()}\"\n"
        assertEquals(1, countFullyQualifiedNames(source))
    }

    @Test
    fun `handles nested braces and raw strings inside a template`() {
        val source = "val s = \"\"\"x \${listOf(1).map { it }.joinToString(\"\")} y\"\"\"\nval u = java.util.UUID.randomUUID()\n"
        assertEquals(1, countFullyQualifiedNames(source))
    }

    @Test
    fun `blanking keeps the text length and line breaks`() {
        val source = "val s = \"a\\\"b\"\n// c\nval t = \"\"\"x\ny\"\"\"\n"
        val blanked = blankCommentsAndStrings(source)
        assertEquals(source.length, blanked.length)
        assertEquals(source.count { it == '\n' }, blanked.count { it == '\n' })
    }

    private fun countByFile(): Map<String, Int> =
        Files.walk(MAIN_SOURCE_ROOT).use { paths ->
            paths
                .filter { it.extension == "kt" }
                .map { it.invariantSeparatorsPathString to countFullyQualifiedNames(it.readText()) }
                .filter { it.second > 0 }
                .toList()
                .toMap()
                .toSortedMap()
        }

    private fun readBaseline(): Map<String, Int> =
        Files
            .readAllLines(Path.of("src/test/resources/$BASELINE_NAME"))
            .filter { it.isNotBlank() }
            .associate { line -> line.substringBeforeLast(' ') to line.substringAfterLast(' ').toInt() }

    companion object {
        private const val BASELINE_NAME = "fqn-baseline.txt"
        private val MAIN_SOURCE_ROOT: Path = Path.of("src/main")
        private val FULLY_QUALIFIED_NAME = Regex("""(?<![\w.`])[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*)+\.[A-Z][A-Za-z0-9_]*""")

        fun countFullyQualifiedNames(source: String): Int =
            blankCommentsAndStrings(source)
                .lineSequence()
                .filterNot { it.trimStart().startsWith("import ") || it.trimStart().startsWith("package ") }
                .sumOf { FULLY_QUALIFIED_NAME.findAll(it).count() }

        /**
         * 주석·문자열·백틱 이름을 공백으로 바꾼다(줄바꿈과 글자 수는 유지).
         * 문자열 템플릿 `${...}` 안은 코드로 남긴다. 여러 줄 문자열은 따옴표가 3개 넘게 이어지면 마지막 3개가 끝이다.
         */
        fun blankCommentsAndStrings(source: String): String {
            val out = StringBuilder(source.length)
            val templates = ArrayDeque<IntArray>() // 열려 있는 ${ 마다 [중괄호 깊이, 바깥이 여러 줄 문자열이면 1]
            var mode = Mode.CODE
            var i = 0

            fun blank(c: Char) = out.append(if (c == '\n') '\n' else ' ')
            while (i < source.length) {
                val c = source[i]
                if (mode == Mode.CODE) {
                    when {
                        source.startsWith("//", i) -> {
                            while (i < source.length && source[i] != '\n') {
                                out.append(' ')
                                i++
                            }
                        }
                        source.startsWith("/*", i) -> i = blankBlockComment(source, i, out)
                        source.startsWith("\"\"\"", i) -> {
                            out.append("   ")
                            i += 3
                            mode = Mode.RAW
                        }
                        c == '"' -> {
                            out.append(' ')
                            i++
                            mode = Mode.STRING
                        }
                        c == '\'' || c == '`' -> i = blankQuoted(source, i, out)
                        c == '{' -> {
                            templates.lastOrNull()?.let { it[0]++ }
                            out.append(c)
                            i++
                        }
                        c == '}' -> {
                            val template = templates.lastOrNull()
                            if (template != null && template[0] == 0) {
                                templates.removeLast()
                                out.append(' ')
                                mode = if (template[1] == 1) Mode.RAW else Mode.STRING
                            } else {
                                template?.let { it[0]-- }
                                out.append(c)
                            }
                            i++
                        }
                        else -> {
                            out.append(c)
                            i++
                        }
                    }
                } else {
                    val raw = mode == Mode.RAW
                    when {
                        source.startsWith("\${", i) -> {
                            out.append("  ")
                            i += 2
                            templates.addLast(intArrayOf(0, if (raw) 1 else 0))
                            mode = Mode.CODE
                        }
                        !raw && c == '\\' -> {
                            out.append(' ')
                            i++
                            if (i < source.length) {
                                blank(source[i])
                                i++
                            }
                        }
                        !raw && c == '"' -> {
                            out.append(' ')
                            i++
                            mode = Mode.CODE
                        }
                        raw && source.startsWith("\"\"\"", i) -> {
                            var end = i
                            while (end < source.length && source[end] == '"') end++
                            repeat(end - i) { out.append(' ') }
                            i = end
                            mode = Mode.CODE
                        }
                        else -> {
                            blank(c)
                            i++
                        }
                    }
                }
            }
            return out.toString()
        }

        private enum class Mode { CODE, STRING, RAW }

        private fun blankBlockComment(
            source: String,
            start: Int,
            out: StringBuilder,
        ): Int {
            var i = start + 2
            var depth = 1
            out.append("  ")
            while (i < source.length && depth > 0) {
                when {
                    source.startsWith("/*", i) -> {
                        depth++
                        out.append("  ")
                        i += 2
                    }
                    source.startsWith("*/", i) -> {
                        depth--
                        out.append("  ")
                        i += 2
                    }
                    else -> {
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }
            }
            return i
        }

        /** 글자 하나 따옴표(')나 백틱(`) 이름을 닫는 문자까지 공백으로 바꾸고 다음 위치를 돌려준다. */
        private fun blankQuoted(
            source: String,
            start: Int,
            out: StringBuilder,
        ): Int {
            val quote = source[start]
            var i = start + 1
            out.append(' ')
            while (i < source.length && source[i] != quote) {
                if (source[i] == '\\' && quote == '\'') {
                    out.append(' ')
                    i++
                }
                if (i < source.length) {
                    out.append(if (source[i] == '\n') '\n' else ' ')
                    i++
                }
            }
            out.append(' ')
            return i + 1
        }
    }
}
