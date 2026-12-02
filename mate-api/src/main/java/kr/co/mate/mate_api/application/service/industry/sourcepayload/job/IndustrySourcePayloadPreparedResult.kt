package kr.co.mate.mate_api.application.service.industry.sourcepayload.job

import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterParseResult
import kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPreparedResult
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import java.time.OffsetDateTime

/** TX 밖에서 해석한 원문 결과. finalizer가 current 원문·파서 버전·처리권을 다시 확인한다. */
data class IndustrySourcePayloadPreparedResult(
    val sourcePayloadId: Long,
    val sourceFetchedAt: OffsetDateTime,
    val itemCount: Int,
    val parserContractVersion: String,
    val parseResult: NaraIndustryMasterParseResult,
) : NaraSourcePayloadJobPreparedResult {
    override val payloadType = NaraSourcePayloadType.INDUSTRY_MASTER
}
