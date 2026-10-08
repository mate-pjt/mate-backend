package kr.co.mate.mate_api.application.port.out.industry.command

import java.time.OffsetDateTime

/**
 * 업종 마스터 저장을 위해 application service가 DB 저장 계층에 전달하는 값이다.
 *
 * input command와 거의 같은 모양이지만, 이 타입은 persistence adapter와의 계약이다.
 * 외부 요청 형태가 바뀌어도 DB 저장 계약을 분리해서 유지하기 위해 둔다.
 */
data class IndustryMasterSaveCommand(
    /** 나라장터 indstrytyCd이며 industries.code에 저장된다. */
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
    val registeredAt: OffsetDateTime?,
    val changedAt: OffsetDateTime?,
    /** 업종과 연결할 Mate 화면용 대분류 코드 목록이다. */
    val categoryCodes: List<String>,
    val sourcePayloadId: Long? = null,
    val sourceFetchedAt: OffsetDateTime? = null,
    /** 비문자 관계 필드면 기존 문자열 근거를 지우지 않는다. */
    val includedLicenseTextValid: Boolean = true,
)
