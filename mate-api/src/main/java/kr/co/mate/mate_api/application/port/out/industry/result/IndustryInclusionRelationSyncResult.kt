package kr.co.mate.mate_api.application.port.out.industry.result

/**
 * 관측을 검증한 고유 제한 업종 수와 반영 후 실제 활성 쌍 수, 기존 활성 행을 비활성화한 수다.
 * 처음부터 비활성으로 저장한 과거 관측은 deactivatedRelationCount에 포함하지 않는다.
 */
data class IndustryInclusionRelationSyncResult(
    val synchronizedSourceCount: Int,
    val activeRelationCount: Int,
    val deactivatedRelationCount: Int,
)
