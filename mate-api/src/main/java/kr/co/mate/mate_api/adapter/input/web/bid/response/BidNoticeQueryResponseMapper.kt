package kr.co.mate.mate_api.adapter.input.web.bid.response

import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BooleanMetadata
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
        dataInfo =
            BidNoticeDetailResponse.DataInfoResponse(
                noticeSourceVersionAt = dataInfo.noticeSourceVersionAt?.atZoneSameInstant(RESPONSE_ZONE)?.toOffsetDateTime(),
                noticeLastFetchedAt = dataInfo.noticeLastFetchedAt?.atZoneSameInstant(RESPONSE_ZONE)?.toOffsetDateTime(),
            ),
        classificationContext =
            BidNoticeDetailResponse.ClassificationContextResponse(
                scope = BidNoticeClassificationScopeResponse.valueOf(classificationContext.scope.name),
                selectedBidClsfcNo = classificationContext.selectedBidClsfcNo,
                knownClassificationCount = classificationContext.knownClassificationCount,
                classifications =
                    classificationContext.classifications.map {
                        BidNoticeDetailResponse.ClassificationResponse(it.bidClsfcNo)
                    },
            ),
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
                referenceNumber = header.referenceNumber,
            ),
        amount =
            BidNoticeDetailResponse.AmountResponse(
                budgetAmount = amount.budgetAmount?.longValue(),
                estimatedPrice = amount.estimatedPrice?.longValue(),
                vatAmount = amount.vatAmount?.longValue(),
                projectAmount = amount.projectAmount?.longValue(),
                projectAmountAvailability = amount.projectAmountAvailability,
                priceDecisionMethod = amount.priceDecisionMethod,
                basePrice = amount.basePrice?.longValue(),
                baseAmountPublicationStatus = amount.baseAmountPublicationStatus,
                baseAmountCollectionState = amount.baseAmountCollectionState,
                aValueAcquisitionStatus = amount.aValueAcquisitionStatus,
                aValueCollectionState = amount.aValueCollectionState,
                lowerBoundRate = amount.lowerBoundRate,
                lowerBoundRateStatus = amount.lowerBoundRate.toAvailabilityStatus(),
                pureConstructionCost = amount.pureConstructionCost?.longValue(),
                pureConstructionCostAvailability = amount.pureConstructionCostAvailability,
            ),
        procedure =
            BidNoticeDetailResponse.ProcedureResponse(
                bidMethod = procedure.bidMethod,
                contractMethod = procedure.contractMethod,
                successfulBidMethod = procedure.successfulBidMethod,
                successfulBidMethodStandard = procedure.successfulBidMethodStandard,
                internationalBid = procedure.internationalBid.toResponse(),
                rebidAllowed = procedure.rebidAllowed.toResponse(),
                bidSecurityCreditorName = procedure.bidSecurityCreditorName,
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
                siteExplanationRequirement = eligibility.siteExplanationRequirement.toResponse(),
                isPqRequired = eligibility.isPqRequired,
                performanceCompetition = eligibility.performanceCompetition.toResponse(),
                manufacturingRestriction = eligibility.manufacturingRestriction.toResponse(),
                mutualMarketEntry = eligibility.mutualMarketEntry.toResponse(),
                isDetailedBid = eligibility.isDetailedBid,
                industries = eligibility.industries.map { it.toResponse() },
                licenseLimitStatus = eligibility.licenseLimitStatus,
                licenseLimitCollectionState = eligibility.licenseLimitCollectionState,
                participationRegionStatus = eligibility.participationRegionStatus,
                participationRegionCollectionState = eligibility.participationRegionCollectionState,
                participationRegionDisplayName = eligibility.participationRegionDisplayName,
                participationRegions = eligibility.participationRegions.map { it.toResponse() },
            ),
        jointSupply =
            BidNoticeDetailResponse.JointSupplyResponse(
                methodCode = jointSupply.methodCode,
                methodName = jointSupply.methodName,
                agreementReceiptMethod = jointSupply.agreementReceiptMethod,
                agreementReceiptType = jointSupply.agreementReceiptType,
                agreementDeadlineAt = jointSupply.agreementDeadlineAt.toResponseOffsetDateTime(),
                agreementDeadlineAvailability = jointSupply.agreementDeadlineAvailability,
                regionalMandatoryStatus = jointSupply.regionalMandatoryStatus,
            ),
        schedule =
            BidNoticeDetailResponse.ScheduleResponse(
                noticePublishedAt = schedule.noticePublishedAt.toResponseOffsetDateTime(),
                bidQualificationRegistrationDeadlineAt =
                    schedule.bidQualificationRegistrationDeadlineAt.toResponseOffsetDateTime(),
                bidBeginAt = schedule.bidBeginAt.toResponseOffsetDateTime(),
                bidCloseAt = schedule.bidCloseAt.toResponseOffsetDateTime(),
                openAt = schedule.openAt.toResponseOffsetDateTime(),
                siteExplanationAt = schedule.siteExplanationAt?.atZoneSameInstant(RESPONSE_ZONE)?.toOffsetDateTime(),
                siteExplanationAvailability = schedule.siteExplanationAvailability,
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
        baseAmountCollectionState = baseAmountCollectionState,
        aValueAcquisitionStatus = aValueAcquisitionStatus,
        lowerBoundRate = lowerBoundRate,
        lowerBoundRateStatus = lowerBoundRate.toAvailabilityStatus(),
        participationRegionStatus = participationRegionStatus,
        participationRegionCount = participationRegionCount,
        participationRegionCollectionState = participationRegionCollectionState,
        participationRegionDisplayName = participationRegionDisplayName,
        participationRegions = participationRegions.map { it.toResponse() },
        representativeIndustry =
            representativeIndustry?.let {
                IndustrySummaryResponse(it.code, it.name, it.mappedToMaster, it.referenceStatus, it.sources.toResponseOrder())
            },
        industryCount = industryCount,
        licenseLimitStatus = licenseLimitStatus,
        licenseLimitCollectionState = licenseLimitCollectionState,
        resultSummary =
            resultSummary?.let {
                BidNoticeResultSummaryResponse(
                    bidResultId = it.bidResultId,
                    rebidNo = it.rebidNo,
                    status = it.status,
                    plannedOpenAt = it.plannedOpenAt.toResponseOffsetDateTime(),
                    actualOpenAt = it.actualOpenAt.toResponseOffsetDateTime(),
                    winnerName = it.winnerName,
                    successfulBidAmount = it.successfulBidAmount,
                    successfulBidRate = it.successfulBidRate,
                    participantCount = it.participantCount,
                    openingFirstPlace =
                        it.openingFirstPlace?.let { first ->
                            BidNoticeOpeningFirstPlaceResponse(first.companyName, first.bidRate)
                        },
                )
            },
        row =
            row?.let {
                BidNoticeListRowResponse(
                    kind = it.kind,
                    bidClsfcNo = it.bidClsfcNo,
                    knownClassificationCount = it.knownClassificationCount,
                    baseAmount = it.baseAmount?.longValue(),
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

internal fun LocalDateTime?.toResponseOffsetDateTime(): OffsetDateTime? = this?.atZone(RESPONSE_ZONE)?.toOffsetDateTime()

private fun Set<BidNoticeIndustrySource>.toResponseOrder(): List<BidNoticeIndustrySource> =
    listOf(BidNoticeIndustrySource.NOTICE_API, BidNoticeIndustrySource.INDUSTRY_MASTER).filter(::contains)

private fun BigDecimal?.toAvailabilityStatus(): BidNoticeLowerBoundRateStatus =
    if (this == null) BidNoticeLowerBoundRateStatus.NOT_PROVIDED else BidNoticeLowerBoundRateStatus.PROVIDED

private fun BooleanMetadata.toResponse() = BidNoticeDetailResponse.BooleanMetadataResponse(value, availability)
