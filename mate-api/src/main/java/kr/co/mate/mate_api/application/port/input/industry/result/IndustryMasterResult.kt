package kr.co.mate.mate_api.application.port.input.industry.result

import java.time.LocalDateTime

/**
 * 업종 마스터 조회 결과를 controller나 다른 application caller에 반환할 때 사용하는 값이다.
 *
 * caller는 이 result를 통해 업종 코드, 업종명, 나라장터 공식 분류, Mate 대분류 매핑을 확인한다.
 */
data class IndustryMasterResult(
    /** 나라장터 indstrytyCd이며 Mate 업종 매칭의 기준값이다. */
    val code: String,
    val name: String,
    val classificationCode: String?,
    val classificationName: String?,
    val baseLawName: String?,
    val baseLawArticle: String?,
    val baseLawUrl: String?,
    val relatedRegulation: String?,
    val includedLicenseText: String?,
    val isActive: Boolean,
    /** 나라장터 기준 업종 등록 일시다. */
    val registeredAt: LocalDateTime?,
    /** 나라장터 기준 업종 변경 일시다. */
    val changedAt: LocalDateTime?,
    /** 이 업종이 노출될 Mate 화면용 대분류 코드 목록이다. */
    val categoryCodes: List<String>,
)
