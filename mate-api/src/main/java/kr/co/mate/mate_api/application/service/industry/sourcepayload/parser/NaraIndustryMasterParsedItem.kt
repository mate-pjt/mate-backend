package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

import java.time.LocalDateTime

/**
 * 나라장터 업종 item 하나를 Mate 업종 마스터 의미로 읽은 결과다.
 *
 * code는 나라장터 indstrytyCd이며 업종 매칭 기준값이고,
 * name은 indstrytyNm이며 사용자에게 보여주는 표시값이다.
 */
data class NaraIndustryMasterParsedItem(
    val itemIndex: Int,
    val code: String,
    val name: String,
    val classificationCode: String?,
    val classificationName: String?,
    val baseLawName: String?,
    val baseLawArticle: String?,
    val baseLawUrl: String?,
    val relatedRegulation: String?,
    val includedLicenseText: String?,
    val inclusionRelations: List<NaraIndustryInclusionRelation>,
    val isActive: Boolean,
    val registeredAt: LocalDateTime?,
    val changedAt: LocalDateTime?,
    val categoryCodes: List<String>,
    val relationDeferred: Boolean = false,
    val includedLicenseTextValid: Boolean = true,
    val resolvedNameCount: Int = 0,
    val relationObservations: List<NaraIndustryRelationObservation> = emptyList(),
)
