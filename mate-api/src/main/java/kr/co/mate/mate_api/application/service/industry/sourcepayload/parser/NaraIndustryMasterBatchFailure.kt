package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/**
 * 업종 마스터 원문 전체를 정규화할 수 없을 때 사용하는 batch 단위 실패다.
 *
 * 업종 마스터는 기준 데이터라 일부 item만 저장하지 않고, 원문을 고쳐 다시 수집하도록 전체 실패로 처리한다.
 */
data class NaraIndustryMasterBatchFailure(
    val errorCode: NaraIndustryMasterParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
)
