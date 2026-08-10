package kr.co.mate.mate_api.application.service.bid.attachment

import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentStreamPermit
import kr.co.mate.mate_api.global.config.properties.BidNoticeAttachmentContentProperties
import kr.co.mate.mate_api.global.exception.BidNoticeAttachmentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** 나라장터 연결을 열기 전에 전체 첨부파일 stream 수를 즉시 제한한다. */
@Component
class BidNoticeAttachmentStreamAdmissionController(
    properties: BidNoticeAttachmentContentProperties,
) {
    private val semaphore = Semaphore(properties.maxConcurrentStreams, true)

    /** 대기 없이 permit을 확보하며 여유가 없으면 원천 연결 전에 503으로 거부한다. */
    internal fun acquire(): BidNoticeAttachmentStreamPermit {
        if (!semaphore.tryAcquire()) {
            throw MateException(BidNoticeAttachmentErrorCode.STREAM_CAPACITY_EXCEEDED)
        }
        return SemaphorePermit(semaphore)
    }

    /** 중복 close에도 semaphore permit을 정확히 한 번만 반환한다. */
    private class SemaphorePermit(
        private val semaphore: Semaphore,
    ) : BidNoticeAttachmentStreamPermit {
        private val released = AtomicBoolean(false)

        override fun close() {
            if (released.compareAndSet(false, true)) semaphore.release()
        }
    }
}
