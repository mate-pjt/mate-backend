package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeResultSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.IndustrySummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.ParticipationRegionSummaryResult
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeParticipationRegionReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeResultSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import java.time.OffsetDateTime
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeDetailQuery as BidNoticeDetailInputQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery as BidNoticeDetailPortQuery

/**
 * 목록 조회 use case query를 persistence port query로 바꾼다.
 *
 * `BidNoticeQueryService.getBidNotices`가 output port를 호출하기 직전에 사용한다.
 */
internal fun BidNoticeListQuery.toPageQuery(requestedAt: OffsetDateTime): BidNoticePageQuery =
    BidNoticePageQuery(
        keyword = keyword,
        bidTypes = bidTypes,
        statuses = statuses,
        progressStates = progressStates,
        regionCodes = regionCodes,
        industryCodes = industryCodes,
        contractMethods = contractMethods,
        noticePublishedFrom = noticePublishedFrom,
        noticePublishedTo = noticePublishedTo,
        bidCloseFrom = bidCloseFrom,
        bidCloseTo = bidCloseTo,
        estimatedPriceMin = estimatedPriceMin,
        estimatedPriceMax = estimatedPriceMax,
        page = page,
        size = size,
        sort = sort,
        requestedAt = requestedAt,
    )

/**
 * 상세 조회 use case query를 persistence port query로 바꾼다.
 *
 * input port와 output port가 같은 `BidNoticeDetailQuery` 이름을 쓰기 때문에,
 * service에서는 이 함수로 경계 변환을 명시한다.
 */
internal fun BidNoticeDetailInputQuery.toDetailPortQuery(): BidNoticeDetailPortQuery = BidNoticeDetailPortQuery(id = id)

/**
 * persistence 목록 조회 결과를 use case 목록 결과로 바꾼다.
 *
 * service가 page metadata는 그대로 유지하고, row read model만 화면 응답 전 단계의 summary result로 변환할 때 사용한다.
 */
internal fun BidNoticePageResult.toListResult(): BidNoticeListResult =
    BidNoticeListResult(
        items = items.map { it.toSummaryResult() },
        page = page,
        size = size,
        totalElements = totalElements,
    )

/**
 * 목록 row read model을 use case summary result로 바꾼다.
 *
 * DB 조회용 read model을 application input port 결과 타입으로 접어 넣는 내부 helper다.
 */
private fun BidNoticeSummaryReadModel.toSummaryResult(): BidNoticeSummaryResult =
    BidNoticeSummaryResult(
        id = id,
        bidNtceNo = bidNtceNo,
        bidNtceOrd = bidNtceOrd,
        noticeName = noticeName,
        bidType = bidType,
        status = status,
        progressState = progressState,
        noticePublishedAt = noticePublishedAt,
        bidQualificationRegistrationDeadlineAt = bidQualificationRegistrationDeadlineAt,
        contractMethod = contractMethod,
        noticeAgencyName = noticeAgencyName,
        demandAgencyName = demandAgencyName,
        bidBeginAt = bidBeginAt,
        bidCloseAt = bidCloseAt,
        openAt = openAt,
        budgetAmount = budgetAmount,
        estimatedPrice = estimatedPrice,
        basePrice = basePrice,
        baseAmountPublicationStatus = baseAmountPublicationStatus,
        aValueAcquisitionStatus = aValueAcquisitionStatus,
        lowerBoundRate = lowerBoundRate,
        participationRegionStatus = participationRegionStatus,
        participationRegionDisplayName = participationRegionDisplayName,
        participationRegions = participationRegions.map { it.toSummaryResult() },
        representativeIndustry = industries.firstOrNull()?.toSummaryResult(),
        industryCount = industries.size,
        resultSummary = resultSummary?.toSummaryResult(),
    )

/**
 * 상세 row read model을 화면 섹션 구조의 use case result로 바꾼다.
 *
 * Q3 상세 API에서 controller response mapper가 이 result를 받아 web DTO로 한 번 더 변환한다.
 */
internal fun BidNoticeDetailReadModel.toDetailResult(): BidNoticeDetailResult =
    BidNoticeDetailResult(
        id = id,
        sourceKey =
            BidNoticeDetailResult.SourceKey(
                bidNtceNo = bidNtceNo,
                bidNtceOrd = bidNtceOrd,
            ),
        header =
            BidNoticeDetailResult.Header(
                noticeName = noticeName,
                bidType = bidType,
                status = status,
                noticeChangedAt = noticeChangedAt,
                changeReason = changeReason,
                noticeUrl = noticeUrl,
            ),
        amount =
            BidNoticeDetailResult.Amount(
                budgetAmount = budgetAmount,
                estimatedPrice = estimatedPrice,
                basePrice = basePrice,
                baseAmountPublicationStatus = baseAmountPublicationStatus,
                aValueAcquisitionStatus = aValueAcquisitionStatus,
                lowerBoundRate = lowerBoundRate,
                pureConstructionCost = pureConstructionCost,
            ),
        agencies =
            BidNoticeDetailResult.Agencies(
                noticeAgency =
                    BidNoticeDetailResult.NoticeAgency(
                        name = noticeAgencyName,
                        officerName = noticeAgencyOfficerName,
                        officerPhone = noticeAgencyOfficerPhone,
                        officerEmail = noticeAgencyOfficerEmail,
                    ),
                demandAgency =
                    BidNoticeDetailResult.DemandAgency(
                        name = demandAgencyName,
                        officerEmail = demandAgencyOfficerEmail,
                    ),
                orderingRegionName = orderingRegionName,
            ),
        eligibility =
            BidNoticeDetailResult.Eligibility(
                isLocalRestricted = isLocalRestricted,
                isIndustryRestricted = isIndustryRestricted,
                isSiteExplanationRequired = isSiteExplanationRequired,
                isJointVentureMandatory = isJointVentureMandatory,
                isPqRequired = isPqRequired,
                isPerformanceRecordRequired = isPerformanceRecordRequired,
                isCrossMarketAllowed = isCrossMarketAllowed,
                isDetailedBid = isDetailedBid,
                bidMethod = bidMethod,
                contractMethod = contractMethod,
                successfulBidMethod = successfulBidMethod,
                jointVentureMethod = jointVentureMethod,
                industries = industries.map { it.toDetailResult() },
                licenseLimitStatus = licenseLimitStatus,
                participationRegionStatus = participationRegionStatus,
                participationRegionDisplayName = participationRegionDisplayName,
                participationRegions = participationRegions.map { it.toDetailResult() },
            ),
        schedule =
            BidNoticeDetailResult.Schedule(
                noticePublishedAt = noticePublishedAt,
                bidQualificationRegistrationDeadlineAt = bidQualificationRegistrationDeadlineAt,
                bidBeginAt = bidBeginAt,
                bidCloseAt = bidCloseAt,
                openAt = openAt,
            ),
        originalNotice =
            BidNoticeDetailResult.OriginalNotice(
                available = false,
                noticeUrl = noticeUrl,
            ),
    )

private fun BidNoticeParticipationRegionReadModel.toSummaryResult(): ParticipationRegionSummaryResult =
    ParticipationRegionSummaryResult(
        name = name,
        rawRegionName = rawRegionName,
        mappingStatus = mappingStatus,
    )

private fun BidNoticeParticipationRegionReadModel.toDetailResult(): BidNoticeDetailResult.ParticipationRegion =
    BidNoticeDetailResult.ParticipationRegion(
        name = name,
        rawRegionName = rawRegionName,
        mappingStatus = mappingStatus,
    )

private fun BidNoticeIndustryReadModel.toSummaryResult(): IndustrySummaryResult =
    IndustrySummaryResult(
        code = code,
        name = name,
        mappedToMaster = mappedToMaster,
        referenceStatus = referenceStatus,
        sources = sources,
    )

private fun BidNoticeResultSummaryReadModel.toSummaryResult(): BidNoticeResultSummaryResult =
    BidNoticeResultSummaryResult(
        bidResultId = bidResultId,
        status = status,
        winnerName = winnerName,
        successfulBidAmount = successfulBidAmount,
        successfulBidRate = successfulBidRate,
        participantCount = participantCount,
    )

private fun BidNoticeIndustryReadModel.toDetailResult(): BidNoticeDetailResult.Industry =
    BidNoticeDetailResult.Industry(
        code = code,
        name = name,
        mappedToMaster = mappedToMaster,
        referenceStatus = referenceStatus,
        sources = sources,
    )
