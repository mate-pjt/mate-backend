package kr.co.mate.mate_api.application.service.bid.participationregion.parser

/**
 * 응답 envelope 오류처럼 item 단위로 나눌 수 없는 batch 실패다.
 */
data class NaraBidNoticeParticipationRegionBatchFailure(
    val errorCode: NaraBidNoticeParticipationRegionParseErrorCode,
    val errorField: String?,
    val errorMessage: String,
)
