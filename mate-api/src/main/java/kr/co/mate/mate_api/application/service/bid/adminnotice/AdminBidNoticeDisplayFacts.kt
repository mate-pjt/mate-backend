package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus

internal fun AdminBidNoticeFactsReadModel.licenseLimitDisplayFacts(): BidNoticeSectionCollectionFacts =
    licenseLimitCollectionFacts.withLegacyContentStatus(licenseLimitStatus)

internal fun AdminBidNoticeFactsReadModel.participationRegionDisplayFacts(): BidNoticeSectionCollectionFacts =
    participationRegionCollectionFacts.withLegacyContentStatus(participationRegionStatus)

private fun BidNoticeSectionCollectionFacts.withLegacyContentStatus(
    legacyStatus: BidNoticeEnrichmentStatus?,
): BidNoticeSectionCollectionFacts = if (contentStatus == null && operationStatus == null) copy(contentStatus = legacyStatus) else this
