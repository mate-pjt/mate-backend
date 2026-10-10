package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/** 원문을 복제하지 않고 0-based 항목과 1-based 관계 그룹의 오류 위치만 보존한다. */
data class NaraIndustryMasterItemFailure(
    val itemIndex: Int,
    val scope: String,
    val errorCode: NaraIndustryMasterParseErrorCode,
    val errorField: String?,
    val groupIndex: Int? = null,
)
