package kr.co.mate.mate_api.application.port.out.bid.notice.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime

/** Persistence가 읽은 실행 사실이며 표시 상태 해석은 application policy가 담당한다. */
data class BidNoticeSectionCollectionFacts(
    val requestExists: Boolean,
    val operationStatus: NaraCollectionRunOperationStatus? = null,
    val sourceJobStatus: NaraSourcePayloadJobStatus? = null,
    val contentStatus: BidNoticeEnrichmentStatus? = null,
    val currentAttemptHasExternalFailure: Boolean = false,
    val currentAttemptMatchesContent: Boolean = false,
    val lastAttemptedAt: OffsetDateTime? = null,
    val lastSuccessfulAt: OffsetDateTime? = null,
    val sourceVersionAt: OffsetDateTime? = null,
)
