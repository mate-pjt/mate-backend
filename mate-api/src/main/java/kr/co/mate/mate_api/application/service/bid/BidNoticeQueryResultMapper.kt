package kr.co.mate.mate_api.application.service.bid

import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeClassificationScope
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeDetailResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListRowKind
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeListRowResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeMetadataAvailability
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeResultSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BidNoticeSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.BooleanMetadata
import kr.co.mate.mate_api.application.port.input.bid.notice.result.IndustrySummaryResult
import kr.co.mate.mate_api.application.port.input.bid.notice.result.ParticipationRegionSummaryResult
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDisplayFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeIndustryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeParticipationRegionReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeResultSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSummaryReadModel
import kr.co.mate.mate_api.application.service.bid.classification.BidNoticeClassificationSelection
import kr.co.mate.mate_api.domain.common.vo.Money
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

/** 분류 행 목록 입력을 기존 공고 조건과 행별 조건으로 나눠 persistence port에 전달한다. */
internal fun BidNoticeListQuery.toPublicRowPageQuery(requestedAt: OffsetDateTime): PublicBidNoticeListRowPageQuery =
    PublicBidNoticeListRowPageQuery(
        noticeQuery = toPageQuery(requestedAt),
        view = requireNotNull(view) { "분류 행 목록에는 view가 필요합니다." },
        dateType = dateType,
        dateFrom = dateFrom,
        dateTo = dateTo,
        amountType = amountType,
        amountMin = amountMin,
        amountMax = amountMax,
        regionOnly = regionOnly,
        jointContract = jointContract,
        successfulBidAmountMin = successfulBidAmountMin,
        successfulBidAmountMax = successfulBidAmountMax,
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

/** 분류 행 page를 기존 공개 요약과 추가된 행 정보로 변환한다. */
internal fun PublicBidNoticeListRowPageReadModel.toListResult(): BidNoticeListResult =
    BidNoticeListResult(
        items =
            items.map { item ->
                item.notice.toSummaryResult().copy(
                    resultSummary = item.resultSummary?.toSummaryResult(),
                    row =
                        BidNoticeListRowResult(
                            kind = if (item.bidClsfcNo == null) BidNoticeListRowKind.NOTICE else BidNoticeListRowKind.CLASSIFICATION,
                            bidClsfcNo = item.bidClsfcNo,
                            knownClassificationCount = item.knownClassificationCount,
                            baseAmount = item.baseAmount?.let { Money.wons(it) },
                        ),
                )
            },
        page = page,
        size = size,
        totalElements = totalElements,
    )

/**
 * 목록 row read model을 use case summary result로 바꾼다.
 *
 * DB 조회용 read model을 application input port 결과 타입으로 접어 넣는 내부 helper다.
 */
internal fun BidNoticeSummaryReadModel.toSummaryResult(): BidNoticeSummaryResult =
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
        participationRegionCount = participationRegions.size,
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
internal fun BidNoticeDetailReadModel.toDetailResult(
    facts: BidNoticeDisplayFactsReadModel,
    selection: BidNoticeClassificationSelection,
): BidNoticeDetailResult {
    val baseAmountCollectionState = BidNoticeSectionCollectionPolicy.project(facts.baseAmountCollectionFacts)
    val aValueCollectionState = BidNoticeSectionCollectionPolicy.project(facts.aValueCollectionFacts)
    val licenseLimitCollectionState = BidNoticeSectionCollectionPolicy.projectEnrichment(facts.licenseLimitCollectionFacts)
    val participationRegionCollectionState = BidNoticeSectionCollectionPolicy.projectEnrichment(facts.participationRegionCollectionFacts)
    return BidNoticeDetailResult(
        id = id,
        classificationContext = selection.toDetailClassificationContext(),
        dataInfo = BidNoticeDetailResult.DataInfo(noticeSourceVersionAt, noticeLastFetchedAt),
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
                referenceNumber = procedureMetadata.referenceNumber,
            ),
        amount =
            BidNoticeDetailResult.Amount(
                budgetAmount = amountMetadata.budgetAmount,
                estimatedPrice = amountMetadata.estimatedPrice,
                vatAmount = amountMetadata.vatAmount,
                projectAmount =
                    BidNoticeDisplayMetadataPolicy.projectAmount(
                        amountMetadata.estimatedPrice,
                        amountMetadata.vatAmount,
                    ),
                projectAmountAvailability =
                    BidNoticeDisplayMetadataPolicy.projectAmountAvailability(
                        amountMetadata.estimatedPrice,
                        amountMetadata.vatAmount,
                    ),
                priceDecisionMethod = amountMetadata.priceDecisionMethodName,
                basePrice = basePrice,
                baseAmountPublicationStatus = baseAmountPublicationStatus,
                baseAmountCollectionState = baseAmountCollectionState,
                aValueAcquisitionStatus = aValueAcquisitionStatus,
                aValueCollectionState = aValueCollectionState,
                lowerBoundRate = lowerBoundRate,
                pureConstructionCost = pureConstructionCost,
                pureConstructionCostAvailability =
                    BidNoticeDisplayMetadataPolicy.pureConstructionCostAvailability(
                        bidType,
                        baseAmountCollectionState.status,
                        pureConstructionCost,
                    ),
            ),
        procedure =
            BidNoticeDetailResult.Procedure(
                bidMethod = bidMethod,
                contractMethod = contractMethod,
                successfulBidMethod = successfulBidMethod,
                successfulBidMethodStandard = procedureMetadata.successfulBidMethodStandard,
                internationalBid =
                    BidNoticeDisplayMetadataPolicy.booleanMetadata(
                        procedureMetadata.internationalBid,
                        applicable = true,
                    ),
                rebidAllowed =
                    BidNoticeDisplayMetadataPolicy.booleanMetadata(
                        procedureMetadata.rebidAllowed,
                        applicable = true,
                    ),
                bidSecurityCreditorName = procedureMetadata.bidSecurityCreditorName,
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
                siteExplanationRequirement =
                    BooleanMetadata(
                        siteExplanationSourceYn,
                        if (siteExplanationSourceYn ==
                            null
                        ) {
                            BidNoticeMetadataAvailability.UNKNOWN
                        } else {
                            BidNoticeMetadataAvailability.PROVIDED
                        },
                    ),
                isPqRequired = isPqRequired,
                performanceCompetition =
                    BidNoticeDisplayMetadataPolicy.booleanMetadata(
                        eligibilityMetadata.performanceCompetition,
                        applicable = bidType != kr.co.mate.mate_api.domain.bid.entity.enums.BidType.GOODS,
                    ),
                manufacturingRestriction =
                    BidNoticeDisplayMetadataPolicy.booleanMetadata(
                        eligibilityMetadata.manufacturingRestrictionRequired,
                        applicable = bidType != kr.co.mate.mate_api.domain.bid.entity.enums.BidType.CONSTRUCTION,
                    ),
                mutualMarketEntry =
                    BidNoticeDisplayMetadataPolicy.booleanMetadata(
                        eligibilityMetadata.mutualMarketEntryAllowed,
                        applicable = bidType == kr.co.mate.mate_api.domain.bid.entity.enums.BidType.CONSTRUCTION,
                    ),
                isDetailedBid = isDetailedBid,
                industries = industries.map { it.toDetailResult() },
                licenseLimitStatus = licenseLimitStatus,
                licenseLimitCollectionState = licenseLimitCollectionState,
                participationRegionStatus = participationRegionStatus,
                participationRegionCollectionState = participationRegionCollectionState,
                participationRegionDisplayName = participationRegionDisplayName,
                participationRegions = participationRegions.map { it.toDetailResult() },
            ),
        jointSupply =
            jointSupplyMetadata.let { metadata ->
                val receiptType = BidNoticeDisplayMetadataPolicy.agreementReceiptType(metadata.agreementReceiptMethod)
                BidNoticeDetailResult.JointSupply(
                    methodCode = metadata.methodCode,
                    methodName = metadata.methodName,
                    agreementReceiptMethod = metadata.agreementReceiptMethod,
                    agreementReceiptType = receiptType,
                    agreementDeadlineAt = metadata.agreementDeadlineAt,
                    agreementDeadlineAvailability =
                        BidNoticeDisplayMetadataPolicy.agreementDeadlineAvailability(
                            metadata.agreementDeadlineAt != null,
                            receiptType,
                        ),
                    regionalMandatoryStatus =
                        BidNoticeDisplayMetadataPolicy.regionalMandatoryStatus(bidType, metadata.regionalMandatoryRule),
                )
            },
        schedule =
            BidNoticeDetailResult.Schedule(
                noticePublishedAt = noticePublishedAt,
                bidQualificationRegistrationDeadlineAt = bidQualificationRegistrationDeadlineAt,
                bidBeginAt = bidBeginAt,
                bidCloseAt = bidCloseAt,
                openAt = openAt,
                siteExplanationAt = siteExplanationAt,
                siteExplanationAvailability =
                    when {
                        siteExplanationAt != null -> BidNoticeMetadataAvailability.PROVIDED
                        siteExplanationObserved -> BidNoticeMetadataAvailability.NOT_PROVIDED
                        else -> BidNoticeMetadataAvailability.UNKNOWN
                    },
            ),
        originalNotice =
            BidNoticeDetailResult.OriginalNotice(
                available = false,
                noticeUrl = noticeUrl,
            ),
    )
}

/** 검증된 분류 선택을 상세 화면에서 사용할 application 분류 문맥으로 바꾼다. */
private fun BidNoticeClassificationSelection.toDetailClassificationContext(): BidNoticeDetailResult.ClassificationContext =
    when (this) {
        is BidNoticeClassificationSelection.Notice ->
            BidNoticeDetailResult.ClassificationContext(
                scope = BidNoticeClassificationScope.NOTICE,
                selectedBidClsfcNo = null,
                classifications = emptyList(),
            )

        is BidNoticeClassificationSelection.AllClassifications ->
            BidNoticeDetailResult.ClassificationContext(
                scope = BidNoticeClassificationScope.CLASSIFICATION,
                selectedBidClsfcNo = null,
                classifications = classifications.map { BidNoticeDetailResult.Classification(it.bidClsfcNo) },
            )

        is BidNoticeClassificationSelection.SelectedClassification ->
            BidNoticeDetailResult.ClassificationContext(
                scope = BidNoticeClassificationScope.CLASSIFICATION,
                selectedBidClsfcNo = classification.bidClsfcNo,
                classifications = classifications.map { BidNoticeDetailResult.Classification(it.bidClsfcNo) },
            )
    }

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
        rebidNo = rebidNo,
        status = status,
        plannedOpenAt = plannedOpenAt,
        actualOpenAt = actualOpenAt,
        winnerName = winnerName,
        successfulBidAmount = successfulBidAmount,
        successfulBidRate = successfulBidRate,
        participantCount = participantCount,
        openingFirstPlace =
            openingFirstPlace?.let {
                kr.co.mate.mate_api.application.port.input.bid.notice.result
                    .BidNoticeOpeningFirstPlaceResult(it.companyName, it.bidRate)
            },
    )

private fun BidNoticeIndustryReadModel.toDetailResult(): BidNoticeDetailResult.Industry =
    BidNoticeDetailResult.Industry(
        code = code,
        name = name,
        mappedToMaster = mappedToMaster,
        referenceStatus = referenceStatus,
        sources = sources,
    )
