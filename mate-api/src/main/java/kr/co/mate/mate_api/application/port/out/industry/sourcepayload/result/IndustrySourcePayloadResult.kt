package kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadSavedCounts
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import tools.jackson.databind.JsonNode
import java.time.OffsetDateTime

/**
 * DB에 저장된 업종 원문 snapshot을 application service로 돌려줄 때 사용하는 result다.
 */
data class IndustrySourcePayloadResult(
    val id: Long,
    val requestKey: String,
    val requestParams: JsonNode,
    val payloadJson: JsonNode,
    val fetchedAt: OffsetDateTime,
    val status: IndustrySourcePayloadStatus,
    val itemCount: Int,
    val processedItemCount: Int,
    val failedItemCount: Int,
    val errorMessage: String?,
    val duplicate: Boolean,
    val processingJobId: Long,
    val source: String,
    val operation: String,
    val jobStatus: NaraSourcePayloadJobStatus,
    val syncRunId: Long? = null,
    val pageNo: Int? = null,
    val contentHash: String? = null,
    val publishedProcessingJobId: Long? = null,
    val savedCounts: IndustrySourcePayloadSavedCounts? = null,
)
