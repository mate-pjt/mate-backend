package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/** 원문을 복제하지 않고 0-based 항목과 1-based 관계 그룹의 오류 위치만 보존한다. */
data class NaraIndustryMasterItemFailure(
    val itemIndex: Int,
    val scope: String,
    val errorCode: NaraIndustryMasterParseErrorCode,
    val errorField: String?,
    val groupIndex: Int? = null,
    /** 확실히 해석한 제한/허용 코드만 보존한다. 구조 손상 등으로 식별할 수 없으면 null이다. */
    val relationPair: Pair<String, String>? = null,
)
