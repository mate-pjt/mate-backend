package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.result.IndustrySummaryResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeParticipationRegionReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionMappingStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class BidNoticeQueryResultMapperTest {
    @Test
    @DisplayName("대표 업종 결과의 기본 referenceStatus와 source는 master 매핑 여부에서 결정된다")
    fun industrySummaryResult_defaultMetadata_reflectsMasterMapping() {
        val active = IndustrySummaryResult(code = "5246", name = "식품판매업", mappedToMaster = true)
        val unmapped = IndustrySummaryResult(code = null, name = "원문 업종", mappedToMaster = false)

        assertThat(active.code).isEqualTo("5246")
        assertThat(active.name).isEqualTo("식품판매업")
        assertThat(active.mappedToMaster).isTrue()
        assertThat(active.referenceStatus).isEqualTo(BidNoticeIndustryReferenceStatus.ACTIVE)
        assertThat(active.sources).containsExactly(BidNoticeIndustrySource.NOTICE_API)
        assertThat(unmapped.referenceStatus).isEqualTo(BidNoticeIndustryReferenceStatus.UNMAPPED)
        assertThat(unmapped.sources).containsExactly(BidNoticeIndustrySource.NOTICE_API)
    }

    @Test
    @DisplayName("목록 변환은 참가가능지역 상태와 표시명, 원문명, 매핑 상태를 보존한다")
    fun toListResult_withParticipationRegions_mapsRegionResultFields() {
        val result =
            BidNoticePageResult(
                items =
                    listOf(
                        BidNoticeSummaryReadModel(
                            id = 101L,
                            bidNtceNo = "R26BK00000001",
                            bidNtceOrd = "000",
                            noticeName = "지역 제한 공고",
                            bidType = BidType.CONSTRUCTION,
                            status = BidNoticeStatus.NORMAL,
                            noticeAgencyName = "대전시청",
                            demandAgencyName = "대전시청",
                            bidBeginAt = LocalDateTime.of(2026, 7, 11, 9, 0),
                            bidCloseAt = LocalDateTime.of(2026, 7, 12, 18, 0),
                            openAt = null,
                            budgetAmount = null,
                            estimatedPrice = null,
                            basePrice = null,
                            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.UNCHECKED,
                            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT,
                            lowerBoundRate = null,
                            participationRegionStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
                            participationRegionDisplayName = "대전광역시 외 1개",
                            participationRegions =
                                listOf(
                                    BidNoticeParticipationRegionReadModel(
                                        name = "대전광역시",
                                        rawRegionName = "대전시",
                                        mappingStatus = BidNoticeParticipationRegionMappingStatus.MATCHED_BY_ALIAS,
                                    ),
                                ),
                        ),
                    ),
                page = 0,
                size = 20,
                totalElements = 1,
            ).toListResult()

        val item = result.items.single()
        val region = item.participationRegions.single()
        assertThat(item.participationRegionStatus).isEqualTo(BidNoticeEnrichmentStatus.HAS_ROWS)
        assertThat(item.participationRegionDisplayName).isEqualTo("대전광역시 외 1개")
        assertThat(region.name).isEqualTo("대전광역시")
        assertThat(region.rawRegionName).isEqualTo("대전시")
        assertThat(region.mappingStatus).isEqualTo(BidNoticeParticipationRegionMappingStatus.MATCHED_BY_ALIAS)
    }
}
