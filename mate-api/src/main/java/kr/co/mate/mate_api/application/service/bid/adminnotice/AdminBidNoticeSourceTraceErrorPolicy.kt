package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.trace.AdminBidNoticeSourceTraceErrorCode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.springframework.stereotype.Component

/** 저장된 오류 문장을 사용하지 않고 Job 상태를 고정된 안전 문구로 변환한다. */
@Component
class AdminBidNoticeSourceTraceErrorPolicy {
    fun project(status: NaraSourcePayloadJobStatus): Pair<AdminBidNoticeSourceTraceErrorCode?, String?> =
        when (status) {
            NaraSourcePayloadJobStatus.FAILED ->
                AdminBidNoticeSourceTraceErrorCode.SOURCE_JOB_FAILED to "원천 데이터 처리 작업이 실패했습니다."
            NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED ->
                AdminBidNoticeSourceTraceErrorCode.SOURCE_JOB_PARTIALLY_PROCESSED to
                    "원천 데이터 일부 항목을 처리하지 못했습니다."
            else -> null to null
        }
}
