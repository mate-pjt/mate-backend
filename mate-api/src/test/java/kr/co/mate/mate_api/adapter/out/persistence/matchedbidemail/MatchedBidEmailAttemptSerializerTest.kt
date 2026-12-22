package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate

class MatchedBidEmailAttemptSerializerTest {
    private val mapper = JsonMapper.builder().build()
    private val serializer = MatchedBidEmailAttemptSerializer(mapper, MatchedBidEmailSnapshotSerializer(mapper))

    @Test
    fun `발송 시도 기록은 double로 표현할 수 없는 소수 기초금액도 카드 값 그대로 남긴다`() {
        val amount = BigDecimal("9007199254740992.5")
        val payload =
            MatchedBidEmailPayload(
                Email.of("receiver@example.com"),
                Email.of("sender@example.com"),
                MatchedBidEmailOrigin("https://example.com"),
                listOf(
                    MatchedBidEmailCard(
                        1,
                        "공고",
                        BidType.GOODS,
                        null,
                        null,
                        100,
                        listOf(MatchedBidEmailClassification("1", amount), MatchedBidEmailClassification("2", BigDecimal("1578.86"))),
                    ),
                ),
                LocalDate.of(2026, 12, 20),
            )

        val json = serializer.write(payload)

        val classifications =
            mapper
                .reader()
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readTree(json)
                .path("cards")
                .path(0)
                .path("classifications")
        assertThat(
            (0 until classifications.size()).map {
                classifications
                    .get(it)
                    .path("baseAmount")
                    .decimalValue()
                    .toPlainString()
            },
        ).containsExactly("9007199254740992.5", "1578.86")
    }
}
