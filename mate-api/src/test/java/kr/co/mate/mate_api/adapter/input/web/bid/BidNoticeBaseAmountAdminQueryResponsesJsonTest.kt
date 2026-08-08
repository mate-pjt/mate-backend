package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.adapter.input.web.bid.response.BidNoticeBaseAmountManualCollectionAdminItemResponse
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountManualCollectionStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.json.JsonTest
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

@JsonTest
class BidNoticeBaseAmountAdminQueryResponsesJsonTest {
    @Autowired
    private lateinit var jsonMapper: JsonMapper

    @DisplayName("관리자 수동 요청 응답은 PlatformOperator 식별자만 공개한다")
    @Test
    fun serialize_manualCollectionAdminItem_exposesRequestedByOperatorIdOnly() {
        val response =
            BidNoticeBaseAmountManualCollectionAdminItemResponse(
                requestId = 1L,
                manualExecutionId = UUID.fromString("80cb2cad-d732-4dc9-9f40-8195ea43e247"),
                bidNoticeId = 2L,
                bidNtceNo = "R26BK001",
                bidNtceOrd = "000",
                bidNtceNm = "직렬화 테스트",
                targetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
                status = BidNoticeBaseAmountManualCollectionStatus.PENDING,
                collectionRunId = 3L,
                processingJobId = null,
                processingStartedAt = null,
                completedAt = null,
                lastErrorCode = null,
                lastErrorMessage = null,
                requestedByPrincipal = "operator",
                requestedByOperatorId = 11L,
                createdAt = OffsetDateTime.parse("2026-08-07T10:00:00+09:00"),
            )

        val json = jsonMapper.readTree(jsonMapper.writeValueAsString(response))

        assertThat(json.has("requestedByOperatorId")).isTrue()
        assertThat(json["requestedByOperatorId"].asLong()).isEqualTo(11L)
        assertThat(json.has("requestedByMemberId")).isFalse()
        assertThat(json.has("requestedByAccountId")).isFalse()
    }
}
