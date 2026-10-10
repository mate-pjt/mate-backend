package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/**
 * 업종 마스터 원문 전체를 정규화할 수 없을 때 사용하는 batch 단위 실패다.
 *
 * envelope나 items 구조를 신뢰할 수 없는 경우다. 개별 항목 오류는 별도 위치 근거로 격리한다.
 */
data class NaraIndustryMasterBatchFailure(
    val errorCode: NaraIndustryMasterParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
)
