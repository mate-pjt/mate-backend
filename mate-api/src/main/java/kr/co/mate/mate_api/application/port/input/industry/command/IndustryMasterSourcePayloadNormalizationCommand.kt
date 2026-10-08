package kr.co.mate.mate_api.application.port.input.industry.command

import java.time.OffsetDateTime

/**
 * 업종 원문 한 건의 검증된 기본 정보를 원래 수집 시각과 연결해 저장하는 요청이다.
 * 포함된 관계 관측은 이 기본 정보 처리에서 게시하지 않으며, 관계 반영은 FULL 회차 완료 검산이 담당한다.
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
    val includedLicenseTextValid: Boolean = true,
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
