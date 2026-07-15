package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType

/**
 * 현재 실제 handler와 정책을 제공해 운영 처리를 지원하는 원문 Job 종류다.
 *
 * enum에 미래 종류를 먼저 추가하더라도 이 목록에 등록하기 전까지 시작 검증 대상이 되지 않는다.
 */
object NaraSourcePayloadJobSupport {
    val payloadTypes: Set<NaraSourcePayloadType> =
        setOf(
            NaraSourcePayloadType.PARTICIPATION_REGION,
            NaraSourcePayloadType.BID_NOTICE_LIST,
            NaraSourcePayloadType.LICENSE_LIMIT,
        )
}
