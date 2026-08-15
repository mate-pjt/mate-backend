package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal

class NaraBidNoticeConstructionCapabilityLimitParserTest {
    private val parser = NaraBidNoticeConstructionCapabilityLimitParser()
    private val jsonMapper = JsonMapper.builder().build()

    @ParameterizedTest
    @ValueSource(strings = ["{}", "{\"cnstrtnAbltyEvlAmtList\":null}", "{\"cnstrtnAbltyEvlAmtList\":\"  \"}"])
    @DisplayName("목록 필드 없음과 null과 blank는 old current를 지울 수 있는 유효한 empty다")
    fun parse_absentValue_returnsEmptySuccess(json: String) {
        val result = parser.parse(jsonMapper.readTree(json))

        assertThat(result).isEqualTo(NaraBidNoticeConstructionCapabilityLimitParseResult.Success(emptyList()))
    }

    @Test
    @DisplayName("bracket entry는 group별 원문 순서와 0원 및 20자리 금액을 보존한다")
    fun parse_validEntries_preservesGroupSequenceAndAmounts() {
        val result =
            parser.parse(
                item(
                    "[1^토공사업^0045^0], [1^포장공사업^0046^9007199254740993]" +
                        "[2^철강구조물공사업^4998^99999999999999999999]",
                ),
            ) as NaraBidNoticeConstructionCapabilityLimitParseResult.Success

        assertThat(result.entries).hasSize(3)
        assertThat(result.entries.map { it.groupNo to it.sequenceNo })
            .containsExactly(1 to 1, 1 to 2, 2 to 1)
        assertThat(result.entries.map { it.requiredAmountKrw })
            .containsExactly(BigDecimal.ZERO, BigDecimal("9007199254740993"), BigDecimal("99999999999999999999"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "[1^토공사업^0045]",
            "[1^토공사업^0045^-1]",
            "[1^토공사업^0045^1.5]",
            "[1^토공사업^0045^1,000]",
            "[0^토공사업^0045^1]",
            "[1^^0045^1]",
            "[1^토공사업^^1]",
            "[1^토공사업^0045^100000000000000000000]",
            "[1^토공사업^0045^1]garbage",
            "[1^토공사업^0045^1",
        ],
    )
    @DisplayName("entry 형식이나 필수값 하나가 잘못되면 부분 성공 없이 item 전체가 실패한다")
    fun parse_invalidEntry_returnsAtomicFailure(rawList: String) {
        val result = parser.parse(item("[1^정상업종^0001^100]$rawList"))

        assertThat(result).isInstanceOf(NaraBidNoticeConstructionCapabilityLimitParseResult.Failure::class.java)
    }

    @Test
    @DisplayName("업종명 200자는 허용하고 201자는 item 전체를 실패시킨다")
    fun parse_industryNameBound_isExactlyTwoHundred() {
        val accepted = parser.parse(item("[1^${"가".repeat(200)}^0001^1]"))
        val rejected = parser.parse(item("[1^${"가".repeat(201)}^0001^1]"))

        assertThat(accepted).isInstanceOf(NaraBidNoticeConstructionCapabilityLimitParseResult.Success::class.java)
        assertThat(rejected).isInstanceOf(NaraBidNoticeConstructionCapabilityLimitParseResult.Failure::class.java)
    }

    @Test
    @DisplayName("separator뿐인 업종명은 normalized blank라서 typed item failure다")
    fun parse_punctuationOnlyIndustryName_returnsFailure() {
        val result = parser.parse(item("[1^ㆍ · .^0045^100]"))

        assertThat(result).isInstanceOf(NaraBidNoticeConstructionCapabilityLimitParseResult.Failure::class.java)
    }

    @Test
    @DisplayName("101번째 entry는 bounded item failure다")
    fun parse_moreThanOneHundredEntries_returnsFailure() {
        val rawList = (1..101).joinToString(separator = "") { "[1^업종$it^$it^1]" }

        assertThat(parser.parse(item(rawList)))
            .isInstanceOf(NaraBidNoticeConstructionCapabilityLimitParseResult.Failure::class.java)
    }

    @Test
    @DisplayName("parsed entry 문자열 표현은 업종명 코드 금액을 노출하지 않는다")
    fun parsedEntry_toString_redactsRawValues() {
        val result = parser.parse(item("[1^민감업종명^SECRET^123456]")) as NaraBidNoticeConstructionCapabilityLimitParseResult.Success

        assertThat(result.entries.single().toString())
            .doesNotContain("민감업종명", "SECRET", "123456")
    }

    private fun item(value: String) =
        jsonMapper.readTree(
            """{"cnstrtnAbltyEvlAmtList":${jsonMapper.writeValueAsString(value)}}""",
        )
}
