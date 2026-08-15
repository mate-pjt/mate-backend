package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.ParticipationRegionSummaryResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLowerBoundRateStatus
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

private val RESPONSE_ZONE: ZoneId = ZoneId.of("Asia/Seoul")

/**
 * 목록 조회 use case 결과를 HTTP response DTO로 바꾼다.
 *
 * `BidNoticeQueryController.getBidNotices`가 `CommonResponse.success(...)`에 담기 직전에 사용한다.
 */
fun BidNoticeListResult.toResponse(): BidNoticeListResponse =
    BidNoticeListResponse(
        items = items.map { it.toResponse() },
        page = page,
        size = size,
        totalElements = totalElements,
        totalPages = totalPages,
        hasNext = hasNext,
    )

/**
 * 상세 조회 use case 결과를 HTTP response DTO로 바꾼다.
 *
 * 1차에서 아직 수집하지 않는 업종, 지역, 첨부파일은 application result의 빈 컬렉션 정책을 그대로 따른다.
 */
fun BidNoticeDetailResult.toResponse(): BidNoticeDetailResponse =
    BidNoticeDetailResponse(
        id = id,
        sourceKey =
            BidNoticeDetailResponse.SourceKeyResponse(
                bidNtceNo = sourceKey.bidNtceNo,
                bidNtceOrd = sourceKey.bidNtceOrd,
            ),
        header =
            BidNoticeDetailResponse.HeaderResponse(
                noticeName = header.noticeName,
                bidType = header.bidType,
                status = header.status,
                noticeChangedAt = header.noticeChangedAt.toResponseOffsetDateTime(),
                changeReason = header.changeReason,
                noticeUrl = header.noticeUrl,
            ),
        amount =
            BidNoticeDetailResponse.AmountResponse(
                budgetAmount = amount.budgetAmount?.longValue(),
                estimatedPrice = amount.estimatedPrice?.longValue(),
                basePrice = amount.basePrice?.longValue(),
                baseAmountPublicationStatus = amount.baseAmountPublicationStatus,
                aValueAcquisitionStatus = amount.aValueAcquisitionStatus,
                lowerBoundRate = amount.lowerBoundRate,
                lowerBoundRateStatus = amount.lowerBoundRate.toAvailabilityStatus(),
                pureConstructionCost = amount.pureConstructionCost?.longValue(),
            ),
        agencies =
            BidNoticeDetailResponse.AgenciesResponse(
                noticeAgency =
                    BidNoticeDetailResponse.NoticeAgencyResponse(
                        name = agencies.noticeAgency.name,
                        officerName = agencies.noticeAgency.officerName,
                        officerPhone = agencies.noticeAgency.officerPhone,
                        officerEmail = agencies.noticeAgency.officerEmail,
                    ),
                demandAgency =
                    BidNoticeDetailResponse.DemandAgencyResponse(
                        name = agencies.demandAgency.name,
                        officerEmail = agencies.demandAgency.officerEmail,
                    ),
                orderingRegionName = agencies.orderingRegionName,
            ),
        eligibility =
            BidNoticeDetailResponse.EligibilityResponse(
                isLocalRestricted = eligibility.isLocalRestricted,
                isIndustryRestricted = eligibility.isIndustryRestricted,
                isSiteExplanationRequired = eligibility.isSiteExplanationRequired,
                isJointVentureMandatory = eligibility.isJointVentureMandatory,
                isPqRequired = eligibility.isPqRequired,
                isPerformanceRecordRequired = eligibility.isPerformanceRecordRequired,
                isCrossMarketAllowed = eligibility.isCrossMarketAllowed,
                isDetailedBid = eligibility.isDetailedBid,
                bidMethod = eligibility.bidMethod,
                contractMethod = eligibility.contractMethod,
                successfulBidMethod = eligibility.successfulBidMethod,
                jointVentureMethod = eligibility.jointVentureMethod,
                industries = eligibility.industries.map { it.toResponse() },
                licenseLimitStatus = eligibility.licenseLimitStatus,
                participationRegionStatus = eligibility.participationRegionStatus,
                participationRegionDisplayName = eligibility.participationRegionDisplayName,
                participationRegions = eligibility.participationRegions.map { it.toResponse() },
            ),
        schedule =
            BidNoticeDetailResponse.ScheduleResponse(
                noticePublishedAt = schedule.noticePublishedAt.toResponseOffsetDateTime(),
                bidQualificationRegistrationDeadlineAt =
                    schedule.bidQualificationRegistrationDeadlineAt.toResponseOffsetDateTime(),
                bidBeginAt = schedule.bidBeginAt.toResponseOffsetDateTime(),
                bidCloseAt = schedule.bidCloseAt.toResponseOffsetDateTime(),
                openAt = schedule.openAt.toResponseOffsetDateTime(),
            ),
        originalNotice =
            BidNoticeDetailResponse.OriginalNoticeResponse(
                available = originalNotice.available,
                noticeUrl = originalNotice.noticeUrl,
            ),
    )

/**
 * application summary result를 목록 item response로 바꾼다.
 *
 * application layer의 `LocalDateTime`은 API 응답에서 KST offset이 붙은 `OffsetDateTime`으로 노출한다.
 */
internal fun BidNoticeSummaryResult.toResponse(): BidNoticeSummaryResponse =
    BidNoticeSummaryResponse(
        id = id,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        noticeName = noticeName,
        bidType = bidType,
        status = status,
        progressState = progressState,
        noticePublishedAt = noticePublishedAt.toResponseOffsetDateTime(),
        bidQualificationRegistrationDeadlineAt = bidQualificationRegistrationDeadlineAt.toResponseOffsetDateTime(),
        contractMethod = contractMethod,
        noticeAgencyName = noticeAgencyName,
        demandAgencyName = demandAgencyName,
        bidBeginAt = bidBeginAt.toResponseOffsetDateTime(),
        bidCloseAt = bidCloseAt.toResponseOffsetDateTime(),
        openAt = openAt.toResponseOffsetDateTime(),
        budgetAmount = budgetAmount?.longValue(),
        estimatedPrice = estimatedPrice?.longValue(),
        basePrice = basePrice?.longValue(),
        baseAmountPublicationStatus = baseAmountPublicationStatus,
        aValueAcquisitionStatus = aValueAcquisitionStatus,
        lowerBoundRate = lowerBoundRate,
        lowerBoundRateStatus = lowerBoundRate.toAvailabilityStatus(),
        participationRegionStatus = participationRegionStatus,
        participationRegionDisplayName = participationRegionDisplayName,
        participationRegions = participationRegions.map { it.toResponse() },
        representativeIndustry =
            representativeIndustry?.let {
                IndustrySummaryResponse(it.code, it.name, it.mappedToMaster, it.referenceStatus, it.sources.toResponseOrder())
            },
        industryCount = industryCount,
        resultSummary =
            resultSummary?.let {
                BidNoticeResultSummaryResponse(
                    bidResultId = it.bidResultId,
                    status = it.status,
                    winnerName = it.winnerName,
                    successfulBidAmount = it.successfulBidAmount,
                    successfulBidRate = it.successfulBidRate,
                    participantCount = it.participantCount,
                )
            },
    )

private fun BidNoticeDetailResult.Industry.toResponse(): BidNoticeDetailResponse.IndustryResponse =
    BidNoticeDetailResponse.IndustryResponse(
        code = code,
        name = name,
        mappedToMaster = mappedToMaster,
        referenceStatus = referenceStatus,
        sources = sources.toResponseOrder(),
    )

private fun BidNoticeDetailResult.ParticipationRegion.toResponse(): BidNoticeDetailResponse.ParticipationRegionResponse =
    BidNoticeDetailResponse.ParticipationRegionResponse(
        name = name,
        rawRegionName = rawRegionName,
        mappingStatus = mappingStatus,
    )

private fun ParticipationRegionSummaryResult.toResponse(): ParticipationRegionSummaryResponse =
    ParticipationRegionSummaryResponse(
        name = name,
        rawRegionName = rawRegionName,
        mappingStatus = mappingStatus,
    )

private fun LocalDateTime?.toResponseOffsetDateTime(): OffsetDateTime? = this?.atZone(RESPONSE_ZONE)?.toOffsetDateTime()

private fun Set<BidNoticeIndustrySource>.toResponseOrder(): List<BidNoticeIndustrySource> =
    listOf(BidNoticeIndustrySource.NOTICE_API, BidNoticeIndustrySource.INDUSTRY_MASTER).filter(::contains)

private fun BigDecimal?.toAvailabilityStatus(): BidNoticeLowerBoundRateStatus =
    if (this == null) BidNoticeLowerBoundRateStatus.NOT_PROVIDED else BidNoticeLowerBoundRateStatus.PROVIDED
