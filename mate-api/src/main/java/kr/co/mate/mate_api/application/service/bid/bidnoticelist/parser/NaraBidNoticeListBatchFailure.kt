package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

/**
 * page 전체를 정규화할 수 없는 batch 단위 오류다.
 *
 * envelope 자체가 깨졌거나 나라장터 resultCode가 실패면 item 단위 실패로 나누지 않고 source payload를 실패 처리한다.
 */
data class NaraBidNoticeListBatchFailure(
    val errorCode: NaraBidNoticeListParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
)
