package kr.co.mate.mate_api.application.port.out.bid.licenselimit

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitReconciliationStoreCommand
import java.time.OffsetDateTime

/** 최신성 검증을 마친 업종 관계 재계산 결과만 현재 표시 목록과 fingerprint에 반영한다. */
interface BidNoticeLicenseLimitReconciliationStorePort {
    fun store(
        command: BidNoticeLicenseLimitReconciliationStoreCommand,
        reconciledAt: OffsetDateTime,
    )
}
