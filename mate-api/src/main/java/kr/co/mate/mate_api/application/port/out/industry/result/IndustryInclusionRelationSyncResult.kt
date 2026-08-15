package kr.co.mate.mate_api.application.port.out.industry.result

/**
 * 기준 업종별 허용 관계 whole-set 동기화 결과다.
 */
data class IndustryInclusionRelationSyncResult(
    val synchronizedSourceCount: Int,
    val activeRelationCount: Int,
    val deactivatedRelationCount: Int,
)
