package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

/**
 * 같은 원문을 다시 실행해도 해결되지 않아 자동 재시도 없이 FAILED로 끝내야 하는 처리 오류다.
 */
class NaraSourcePayloadJobPermanentException(
    message: String,
) : RuntimeException(message)
