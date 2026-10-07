package kr.co.mate.mate_api.application.port.input.industry.command

import java.time.OffsetDateTime

/**
 * 업종 원문 한 건에서 검증된 업종 마스터와 허용 관계를 함께 확정하는 요청이다.
 */
data class IndustryMasterSourcePayloadNormalizationCommand(
    val sourcePayloadId: Long,
    val sourceFetchedAt: OffsetDateTime,
    val items: List<IndustryMasterSourcePayloadNormalizationItem>,
)

/**
 * 바깥 item의 기본 업종과 원문에 명시된 제한→허용 관측 목록이다.
 * 실제 제한 코드는 바깥 업종과 다를 수 있다. 빈 목록은 관측 없음이며 기존 관계 삭제 지시가 아니다.
 */
data class IndustryMasterSourcePayloadNormalizationItem(
    val industry: IndustryMasterUpsertCommand,
    val inclusionRelations: List<IndustryInclusionRelationUpsertCommand>,
)

/**
 * 검증된 inclsnLcns 관계를 application transaction에 전달하는 값이다.
 */
data class IndustryInclusionRelationUpsertCommand(
    val sequenceNo: Int,
    val sourceIndustryCode: String,
    val sourceIndustryName: String,
    val includedIndustryCode: String,
    val includedIndustryName: String,
)
