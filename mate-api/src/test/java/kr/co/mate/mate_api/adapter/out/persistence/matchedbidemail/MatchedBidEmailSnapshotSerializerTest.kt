package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterResult
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal

class MatchedBidEmailSnapshotSerializerTest {
    private val serializer = MatchedBidEmailSnapshotSerializer(JsonMapper.builder().build())

    @Test
    fun `필터 출처와 명시 빈 조건 및 nullable 표시 값을 손실 없이 보존한다`() {
        PersonalBidNoticeFilterSource.entries.forEach { source ->
            val filter =
                PersonalBidNoticeFilterResult(
                    source,
                    if (source ==
                        PersonalBidNoticeFilterSource.SAVED
                    ) {
                        2
                    } else {
                        null
                    },
                    false,
                    PersonalBidNoticeFilter.empty(),
                )
            assertThat(serializer.readFilter(serializer.writeFilter(filter))).isEqualTo(filter)
        }
        val card = MatchedBidEmailCard(1, "<공고>", BidType.CONSTRUCTION, null, null, null, listOf(MatchedBidEmailClassification(null, null)))
        assertThat(serializer.readCard(serializer.writeCard(card))).isEqualTo(card)
        assertThat(card.toString()).doesNotContain("<공고>")
    }

    @Test
    fun `저장 버전과 필수 타입을 coercion하지 않고 잘못된 원문을 오류에 노출하지 않는다`() {
        val valid =
            serializer.writeFilter(
                PersonalBidNoticeFilterResult(PersonalBidNoticeFilterSource.EMPTY_DEFAULT, null, false, PersonalBidNoticeFilter.empty()),
            )
        listOf("null", "\"1\"", "1.0", "2", "true").forEach { version ->
            val invalid = valid.replace("\"schemaVersion\":1", "\"schemaVersion\":$version")
            assertThrows<MateException> { serializer.readFilter(invalid) }
        }
        listOf("null", "\"false\"", "0").forEach { bool ->
            assertThrows<MateException> { serializer.readFilter(valid.replace("\"regionOnly\":false", "\"regionOnly\":$bool")) }
        }
        assertThrows<MateException> { serializer.readFilter(valid.replace("\"version\":null,", "")) }
        assertThrows<MateException> {
            serializer.readFilter(
                valid.replace("\"schemaVersion\":1", "\"schemaVersion\":2,\"schemaVersion\":1"),
            )
        }
        assertThrows<MateException> { serializer.readFilter("$valid {}") }
        assertThrows<MateException> { serializer.readFilter(valid.dropLast(1) + ",\"companySecret\":\"sensitive-fixture\"}") }
        val failure = assertThrows<MateException> { serializer.readFilter("{sensitive-fixture") }
        assertThat(failure.message).doesNotContain("sensitive-fixture")
        assertThat(failure.cause).isNull()
    }

    @Test
    fun `단가계약 소수 기초금액은 저장한 숫자 그대로 다시 읽고 숫자 문자열은 거부한다`() {
        val card =
            MatchedBidEmailCard(
                1,
                "공고",
                BidType.GOODS,
                null,
                null,
                100,
                listOf(MatchedBidEmailClassification("1", BigDecimal("1578.86")), MatchedBidEmailClassification("2", 2_000.toBigDecimal())),
            )
        val json = serializer.writeCard(card)

        assertThat(serializer.readCard(json).classifications.map { it.baseAmount?.toPlainString() }).containsExactly("1578.86", "2000")
        assertThrows<MateException> { serializer.readCard(json.replace("\"baseAmount\":1578.86", "\"baseAmount\":\"1578.86\"")) }
    }

    @Test
    fun `카드의 분류 중복과 잘못된 정수 및 배열 타입은 거부한다`() {
        val card =
            MatchedBidEmailCard(1, "공고", BidType.GOODS, null, null, 100, listOf(MatchedBidEmailClassification("1", 100.toBigDecimal())))
        val json = serializer.writeCard(card)
        assertThrows<MateException> { serializer.readCard(json.replace("\"bidNoticeId\":1", "\"bidNoticeId\":\"1\"")) }
        assertThrows<MateException> {
            serializer.readCard(
                json.replace("\"estimatedPrice\":100", "\"estimatedPrice\":9223372036854775808"),
            )
        }
        assertThrows<MateException> { serializer.readCard(json.replace("[{\"bidClsfcNo\":\"1\",\"baseAmount\":100}]", "null")) }
        assertThrows<MateException> {
            serializer.readCard(
                json.replace(
                    "[{\"bidClsfcNo\":\"1\",\"baseAmount\":100}]",
                    "[{\"bidClsfcNo\":\"1\",\"baseAmount\":100},{\"bidClsfcNo\":\"1\",\"baseAmount\":100}]",
                ),
            )
        }
    }
}
