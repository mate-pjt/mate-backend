package kr.co.mate.mate_api.application.port.out.industry.result

import java.time.LocalDateTime

/**
 * DB에서 조회한 업종 마스터를 application service로 돌려줄 때 사용하는 read model이다.
 *
 * jOOQ record를 service 밖으로 노출하지 않기 위해 persistence adapter가 이 타입으로 변환한다.
 */
data class IndustryMasterReadModel(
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
    val registeredAt: LocalDateTime?,
    val changedAt: LocalDateTime?,
    /** 이 업종에 연결된 Mate 화면용 대분류 코드 목록이다. */
    val categoryCodes: List<String>,
)
