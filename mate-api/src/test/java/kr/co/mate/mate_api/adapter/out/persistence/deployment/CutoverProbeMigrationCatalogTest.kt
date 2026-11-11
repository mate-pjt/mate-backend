package kr.co.mate.mate_api.adapter.out.persistence.deployment

import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.mockStatic

class CutoverProbeMigrationCatalogTest {
    private val base = listOf("V128__base.sql", "V129__boundary.sql")

    @ParameterizedTest
    @ValueSource(
        strings = [
            "V130__future.sql", "V130.1__future.sql", "V130_1__future.sql",
            "V130.2.3__future.sql", "V130_2_3__future.sql", "V999999999999999999999999__future.sql",
        ],
    )
    fun validFutureVersions_areCheckedThenExcludedForBothProbeBoundaries(filename: String) {
        for (names in listOf(base + filename, (base + filename).reversed())) {
            assertThat(expected(names, "128")).isEqualTo(mapOf("128" to base[0]))
            assertThat(expected(names, "129")).isEqualTo(mapOf("128" to base[0], "129" to base[1]))
        }
    }

    @Test
    fun catalogSeparatesRequiredBoundaryFromAllKnownOriginalScripts() {
        val catalog = CutoverProbeMigrationCatalog.create(base + "V130_1__future.sql", MigrationVersion.fromVersion("129"))
        assertThat(catalog.required).containsExactlyEntriesOf(mapOf("128" to base[0], "129" to base[1]))
        assertThat(catalog.known).containsExactlyEntriesOf(
            mapOf("128" to base[0], "129" to base[1], "130.1" to "V130_1__future.sql"),
        )
    }

    @Test
    fun numericSegments_determineBoundariesAndOrderIndependentlyOfInputOrder() {
        val names = base + listOf("V128.1__within.sql", "V129.1__future.sql")
        assertThat(expected(names, "128")).isEqualTo(mapOf("128" to base[0]))
        val through129 = mapOf("128" to base[0], "128.1" to "V128.1__within.sql", "129" to base[1])
        assertThat(expected(names, "129")).isEqualTo(through129)
        assertThat(expected(names.reversed(), "129")).isEqualTo(through129)
        val numericOrder = listOf("V130.10__later.sql", "V130.2__earlier.sql")
        assertThat(expected(numericOrder, "130.2")).isEqualTo(mapOf("130.2" to numericOrder[1]))
        assertThat(expected(numericOrder, "130.10").keys).containsExactly("130.2", "130.10")
    }

    @Test
    fun expectedVersion_usesFlywayDisplayAndKeepsOriginalScriptName() {
        assertThat(expected(base + "V128_01__original.sql", "129"))
            .containsEntry("128.01", "V128_01__original.sql")
        assertThat(expected(listOf("V128_1_02__original.sql"), "128.1.2"))
            .isEqualTo(mapOf("128.1.02" to "V128_1_02__original.sql"))
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
        strings = [
            "V+130__future.sql", "V-130__future.sql", "V 130__future.sql", " V130__future.sql",
            "V130a__future.sql", "V130..1__future.sql", "V130._1__future.sql", "V130_1.__future.sql",
            "V130_1a__future.sql", "V130__future.SQL", "V130__future.sql.bak", "V130__.sql",
            "V0__zero.sql", "V0130__future.sql", "V130. 1__future.sql", "V130__future.sql\n",
        ],
    )
    fun malformedOrMissingFutureNames_failClosedEvenOutsideBoundary(filename: String?) {
        for (names in listOf(base + filename, (base + filename).reversed())) {
            assertUnsupported { expected(names, "129") }
        }
    }

    @ParameterizedTest
    @CsvSource(
        value = [
            "V130__same.sql|V130__same.sql",
            "V130_1__first.sql|V130.1__second.sql",
            "V130__first.sql|V130.0__second.sql",
            "V130.01__first.sql|V130.1__second.sql",
            "V130.1.0__first.sql|V130_1__second.sql",
            "V128.0__alias.sql|V130__future.sql",
        ],
        delimiter = '|',
    )
    fun normalizedDuplicates_failBeforeFutureFilteringInEitherOrder(
        first: String,
        second: String,
    ) {
        val names = base + listOf(first, second)
        assertUnsupported { expected(names, "128") }
        assertUnsupported { expected(names.reversed(), "129") }
    }

    @Test
    fun emptyCatalogOrMissingBoundary_cannotClaimSupportedSchema() {
        assertUnsupported { expected(emptyList(), "129") }
        assertUnsupported { expected(listOf("V128__base.sql", "V130_1__future.sql"), "129") }
    }

    @Test
    fun flywayParsingFailure_isReportedAsUnsupportedWithoutLeakingCause() {
        val boundary = MigrationVersion.fromVersion("129")
        // 정상 문법 뒤의 라이브러리 파싱 실패만 주입한다. 제품 catalog 검증과 오류 변환은 실제 실행한다.
        mockStatic(MigrationVersion::class.java, CALLS_REAL_METHODS).use { parser ->
            parser
                .`when`<MigrationVersion> { MigrationVersion.fromVersion("130_1") }
                .thenThrow(IllegalArgumentException("synthetic-parser-canary"))
            assertUnsupported { CutoverProbeMigrationCatalog.create(base + "V130_1__future.sql", boundary) }
        }
    }

    private fun expected(
        names: List<String?>,
        boundary: String,
    ) = CutoverProbeMigrationCatalog.create(names, MigrationVersion.fromVersion(boundary)).required

    private fun assertUnsupported(action: () -> Unit) {
        assertThatThrownBy { action() }.isInstanceOfSatisfying(CutoverProbeFailure::class.java) {
            assertThat(it.code).isEqualTo(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
            assertThat(it.cause).isNull()
            assertThat(it.message).doesNotContain("synthetic-parser-canary")
        }
    }
}
