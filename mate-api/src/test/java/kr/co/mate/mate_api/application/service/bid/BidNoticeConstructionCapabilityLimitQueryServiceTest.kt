package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability.BidNoticeConstructionCapabilityLimitReadModel
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationReadPort
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.math.BigDecimal

class BidNoticeConstructionCapabilityLimitQueryServiceTest {
    private val queryPort = mock(BidNoticeConstructionCapabilityLimitQueryPort::class.java)
    private val service = BidNoticeConstructionCapabilityLimitQueryService(queryPort, publicationGuard())

    @Test
    @DisplayName("persistence read model을 내부 provenance 없는 query result로 변환한다")
    fun get_existing_mapsResult() {
        val readModel =
            BidNoticeConstructionCapabilityLimitReadModel(
                42L,
                listOf(
                    BidNoticeConstructionCapabilityLimitReadModel.Item(
                        1,
                        1,
                        "토공사업",
                        "0045",
                        BigDecimal("100"),
                        BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR,
                        10L,
                        "4989",
                        "지반조성ㆍ포장공사업",
                        "토공사",
                    ),
                ),
            )
        `when`(queryPort.findByBidNoticeId(42L)).thenReturn(readModel)

        val result = service.get(BidNoticeConstructionCapabilityLimitQuery(42L))
        val limit = result.limits.single()

        assertThat(result.bidNoticeId).isEqualTo(42L)
        assertThat(limit.groupNo).isEqualTo(1)
        assertThat(limit.sequenceNo).isEqualTo(1)
        assertThat(limit.rawIndustryName).isEqualTo("토공사업")
        assertThat(limit.rawIndustryCode).isEqualTo("0045")
        assertThat(limit.requiredAmountKrw).isEqualByComparingTo("100")
        assertThat(limit.mappingStatus).isEqualTo(BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR)
        assertThat(limit.matchedIndustry?.id).isEqualTo(10L)
        assertThat(limit.matchedIndustry?.code).isEqualTo("4989")
        assertThat(limit.matchedIndustry?.name).isEqualTo("지반조성ㆍ포장공사업")
        assertThat(limit.displaySubcategoryName).isEqualTo("토공사")
        assertThat(result.toString()).doesNotContain("토공사업", "100")
        assertThat(limit.toString()).doesNotContain("토공사업", "0045", "100")
        assertThat(readModel.toString()).doesNotContain("토공사업", "100")
        assertThat(readModel.limits.single().toString()).doesNotContain("토공사업", "0045", "100")
    }

    @Test
    @DisplayName("활성 공고가 없으면 404로 변환한다")
    fun get_missing_throwsNotFound() {
        `when`(queryPort.findByBidNoticeId(42L)).thenReturn(null)

        assertThatThrownBy { service.get(BidNoticeConstructionCapabilityLimitQuery(42L)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
            }
    }

    @Test
    @DisplayName("미공개 공고는 시공능력 제한을 읽기 전에 404로 거부한다")
    fun get_unpublished_rejectsBeforeRead() {
        val unpublishedService = BidNoticeConstructionCapabilityLimitQueryService(queryPort, publicationGuard(false))

        assertThatThrownBy { unpublishedService.get(BidNoticeConstructionCapabilityLimitQuery(42L)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND)
            }
        verifyNoInteractions(queryPort)
    }

    @Test
    @DisplayName("양수가 아닌 ID는 persistence를 호출하지 않고 400으로 거부한다")
    fun get_nonPositive_rejectsBeforeRead() {
        assertThatThrownBy { service.get(BidNoticeConstructionCapabilityLimitQuery(0L)) }
            .isInstanceOfSatisfying(MateException::class.java) { exception ->
                assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
            }
        verifyNoInteractions(queryPort)
    }

    private fun publicationGuard(published: Boolean = true) = BidNoticeUserPublicationGuard(BidNoticeUserPublicationReadPort { published })
}
