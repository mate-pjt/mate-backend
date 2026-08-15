package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.global.config.properties.ProcurementCompanyReportProperties
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets

class ProcurementCompanyReportParserTest {
    @Test
    fun `synthetic fixture를 UTF-16LE와 UTF-16BE에서 exact header로 읽고 국내실적은 결과에서 제외한다`() {
        val parser = parser()

        val littleEndian = parser.parse(SyntheticProcurementCompanyReportFixture.source())
        val bigEndian =
            parser.parse(
                SyntheticProcurementCompanyReportFixture.source(charset = StandardCharsets.UTF_16BE),
            )

        assertThat(littleEndian.rows()).hasSize(2)
        assertThat(bigEndian.rows()).hasSize(2)
        assertThat(littleEndian.rows().first().rawCapabilityAmount).isEqualTo("1,234")
        assertThat(littleEndian.toString()).doesNotContain("999999", "합성건설", "124-81-00998")
    }

    @Test
    fun `quoted field의 embedded tab CRLF와 escaped quote를 LE BE에서 보존하고 logical row 번호를 유지한다`() {
        val quotedCompanyName = "\"합성\t건설\r\n\"\"회사\"\"\""
        val text = "$HEADER\r\n$quotedCompanyName\t124-81-00998\t일반\t토공사업\tY\tN\tN\t\t1,000\r\n"

        val littleEndian = parser().parse(SyntheticProcurementCompanyReportFixture.source(text))
        val bigEndian =
            parser().parse(SyntheticProcurementCompanyReportFixture.source(text, StandardCharsets.UTF_16BE))

        assertThat(littleEndian.rows().single().rawCompanyName).isEqualTo("합성\t건설\r\n\"회사\"")
        assertThat(bigEndian.rows().single().rawCompanyName).isEqualTo("합성\t건설\r\n\"회사\"")
        assertThat(littleEndian.rows().single().sourceRowNumber).isEqualTo(2)
    }

    @Test
    fun `BOM 누락은 복구 불가능한 batch failure다`() {
        assertThatThrownBy {
            parser().parse(SyntheticProcurementCompanyReportFixture.source(includeBom = false))
        }.isInstanceOfSatisfying(ProcurementCompanyReportParsingException::class.java) { exception ->
            assertThat(exception.errorCode)
                .isEqualTo(ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT)
        }
    }

    @Test
    fun `malformed UTF-16 code unit은 batch failure다`() {
        val malformedUtf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x41)

        assertThatThrownBy {
            parser().parse(SyntheticProcurementCompanyReportFixture.rawSource(malformedUtf16))
        }.isInstanceOfSatisfying(ProcurementCompanyReportParsingException::class.java) { exception ->
            assertThat(exception.failureCode).isEqualTo("INVALID_UTF16")
        }
    }

    @Test
    fun `invalid quote position trailer와 unclosed quote는 batch format failure다`() {
        val invalidRows =
            listOf(
                "합\"성\t124-81-00998\t일반\t토공사업\tY\tN\tN\t\t100",
                "\"합성\"X\t124-81-00998\t일반\t토공사업\tY\tN\tN\t\t100",
                "\"합성\t124-81-00998\t일반\t토공사업\tY\tN\tN\t\t100",
            )

        val failureCodes =
            invalidRows.map { row ->
                val exception =
                    org.junit.jupiter.api.assertThrows<ProcurementCompanyReportParsingException> {
                        parser().parse(SyntheticProcurementCompanyReportFixture.source("$HEADER\n$row\n"))
                    }
                exception.failureCode
            }

        assertThat(failureCodes)
            .containsExactly("INVALID_QUOTE_POSITION", "INVALID_QUOTE_TRAILER", "UNCLOSED_QUOTE")
    }

    @Test
    fun `확인되지 않은 header alias를 허용하지 않는다`() {
        val aliasHeader = HEADER.replace("시공능력평가금액", "시공능력금액")

        assertThatThrownBy {
            parser().parse(SyntheticProcurementCompanyReportFixture.source("$aliasHeader\n"))
        }.isInstanceOfSatisfying(ProcurementCompanyReportParsingException::class.java) { exception ->
            assertThat(exception.failureCode)
                .isEqualTo("REQUIRED_HEADER_NOT_FOUND")
        }
    }

    @Test
    fun `header는 preamble 마지막 허용 record에서만 발견할 수 있다`() {
        val row = "합성건설\t124-81-00998\t일반\t토공사업\tY\tN\tN\tN\t100"
        val boundaryParser = parser(ProcurementCompanyReportProperties(maxPreambleRecords = 2))

        val events = boundaryParser.parse(SyntheticProcurementCompanyReportFixture.source("머리말\n$HEADER\n$row\n"))

        assertThat(events.rows()).hasSize(1)
        assertThatThrownBy {
            parser(ProcurementCompanyReportProperties(maxPreambleRecords = 1))
                .parse(SyntheticProcurementCompanyReportFixture.source("머리말\n$HEADER\n$row\n"))
        }.isInstanceOfSatisfying(ProcurementCompanyReportParsingException::class.java) { exception ->
            assertThat(exception.failureCode).isEqualTo("REQUIRED_HEADER_NOT_FOUND")
        }
    }

    @Test
    fun `필수 header 중복은 batch failure다`() {
        val duplicateHeader = "$HEADER\t업체명"

        assertThatThrownBy {
            parser().parse(SyntheticProcurementCompanyReportFixture.source("$duplicateHeader\n"))
        }.isInstanceOfSatisfying(ProcurementCompanyReportParsingException::class.java) { exception ->
            assertThat(exception.failureCode).isEqualTo("DUPLICATE_REQUIRED_HEADER")
        }
    }

    @Test
    fun `구조를 신뢰할 수 있는 short row는 failure event이고 다음 row는 계속 전달한다`() {
        val shortRow = "민감회사\t124-81-00998"
        val validRow = "다음회사\t124-81-00999\t일반\t토공사업\tN\tN\tN\tN\t0"

        val events = parser().parse(SyntheticProcurementCompanyReportFixture.source("$HEADER\n$shortRow\n\n$validRow\n"))

        val failure = events.filterIsInstance<ProcurementCompanyReportParseEvent.RowFailure>().single()
        assertThat(failure.sourceRowNumber).isEqualTo(2)
        assertThat(failure.failure.errorCode).isEqualTo("COLUMN_COUNT_MISMATCH")
        assertThat(events.rows().single().sourceRowNumber).isEqualTo(4)
        assertThat(events.toString()).doesNotContain("민감회사", "124-81-00998", "다음회사")
    }

    @Test
    fun `data event와 raw row 문자열은 모든 report 원문을 숨긴다`() {
        val event =
            parser()
                .parse(SyntheticProcurementCompanyReportFixture.source())
                .filterIsInstance<ProcurementCompanyReportParseEvent.DataRow>()
                .first()

        assertThat(event.toString())
            .doesNotContain(event.row.rawCompanyName, event.row.rawBusinessNumber, event.row.rawCapabilityAmount)
        assertThat(event.row.toString())
            .doesNotContain(
                event.row.rawCompanyName,
                event.row.rawBusinessNumber,
                event.row.rawCapabilityAmount,
            )
    }

    @Test
    fun `row와 logical record 상한은 413 error contract로 중단한다`() {
        val row = "회사\t124-81-00998\t일반\t토공사업\tY\tN\tN\tN\t100"
        val rowLimited = parser(ProcurementCompanyReportProperties(maxRows = 1))
        assertThatThrownBy {
            rowLimited.parse(SyntheticProcurementCompanyReportFixture.source("$HEADER\n$row\n$row\n"))
        }.isInstanceOfSatisfying(ProcurementCompanyReportParsingException::class.java) { exception ->
            assertThat(exception.errorCode)
                .isEqualTo(ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED)
        }

        val recordLimited =
            parser(
                ProcurementCompanyReportProperties(
                    maxFieldCharacters = 20,
                    maxRecordCharacters = 20,
                ),
            )
        assertThatThrownBy {
            recordLimited.parse(SyntheticProcurementCompanyReportFixture.source("$HEADER\n"))
        }.isInstanceOf(ProcurementCompanyReportParsingException::class.java)
    }

    @Test
    fun `column과 field 상한은 actual decoded content 기준 413으로 중단한다`() {
        val columnLimited = parser(ProcurementCompanyReportProperties(maxColumns = 9))
        val fieldLimited =
            parser(
                ProcurementCompanyReportProperties(
                    maxFieldCharacters = 15,
                    maxRecordCharacters = 32_768,
                ),
            )
        val longCompany = "x".repeat(16)
        val text = "$HEADER\n$longCompany\t124-81-00998\t일반\t토공사업\tY\tN\tN\t\t100\n"

        assertThatThrownBy {
            columnLimited.parse(SyntheticProcurementCompanyReportFixture.source())
        }.isInstanceOfSatisfying(ProcurementCompanyReportParsingException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED)
        }
        assertThatThrownBy {
            fieldLimited.parse(SyntheticProcurementCompanyReportFixture.source(text))
        }.isInstanceOfSatisfying(ProcurementCompanyReportParsingException::class.java) { exception ->
            assertThat(exception.errorCode).isEqualTo(ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED)
        }
    }

    @Test
    fun `CRLF는 strict TSV record delimiter로 처리한다`() {
        val text = "$HEADER\r\n합성건설\t124-81-00998\t일반\t토공사업\tY\tN\tN\t\t1,000\r\n"

        val result = parser().parse(SyntheticProcurementCompanyReportFixture.source(text))

        assertThat(result.rows().single().rawCompanyName).isEqualTo("합성건설")
    }

    private fun ProcurementCompanyReportParser.parse(
        source: kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource,
    ): List<ProcurementCompanyReportParseEvent> = buildList { parse(source, ::add) }

    private fun List<ProcurementCompanyReportParseEvent>.rows(): List<ProcurementCompanyReportRawRow> =
        filterIsInstance<ProcurementCompanyReportParseEvent.DataRow>().map { it.row }

    private fun parser(properties: ProcurementCompanyReportProperties = ProcurementCompanyReportProperties()) =
        ProcurementCompanyReportParser(BoundedUtf16TsvReader(properties), properties)

    private companion object {
        const val HEADER =
            "업체명\t사업자등록번호\t기업구분\t면허업종\t대표면허여부\t여성기업인증여부\t장애인기업인증여부\t사회적기업인증여부\t시공능력평가금액"
    }
}
