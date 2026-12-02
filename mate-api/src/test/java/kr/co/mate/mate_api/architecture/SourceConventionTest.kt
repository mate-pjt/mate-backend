package kr.co.mate.mate_api.architecture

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

        /** 주석·문자열·백틱 이름을 공백으로 바꾼다(줄바꿈은 유지). */
        fun blankCommentsAndStrings(source: String): String {
            val out = StringBuilder(source.length)
            var i = 0

            fun blank(c: Char) = out.append(if (c == '\n') '\n' else ' ')
            while (i < source.length) {
                val c = source[i]
                when {
                    source.startsWith("//", i) -> {
                        while (i < source.length && source[i] != '\n') {
                            out.append(' ')
                            i++
                        }
                    }
                    source.startsWith("/*", i) -> {
                        var depth = 1
                        out.append("  ")
                        i += 2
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
                                    blank(source[i])
                                    i++
                                }
                            }
                        }
                    }
                    source.startsWith("\"\"\"", i) -> {
                        out.append("   ")
                        i += 3
                        while (i < source.length && !source.startsWith("\"\"\"", i)) {
                            blank(source[i])
                            i++
                        }
                        out.append("   ")
                        i += 3
                    }
                    c == '"' || c == '\'' || c == '`' -> {
                        out.append(' ')
                        i++
                        while (i < source.length && source[i] != c) {
                            if (source[i] == '\\' && c != '`') {
                                out.append(' ')
                                i++
                            }
                            if (i < source.length) {
                                blank(source[i])
                                i++
                            }
                        }
                        out.append(' ')
                        i++
                    }
                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
            return out.toString()
        }
    }
}
