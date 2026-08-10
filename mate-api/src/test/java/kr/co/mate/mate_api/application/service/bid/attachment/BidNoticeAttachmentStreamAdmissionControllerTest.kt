package kr.co.mate.mate_api.application.service.bid.attachment

import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentDisposition
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentContentResult
import kr.co.mate.mate_api.application.port.input.bid.attachment.BidNoticeAttachmentStreamPermit
import kr.co.mate.mate_api.application.port.out.bid.attachment.result.BidNoticeAttachmentOpenedContent
import kr.co.mate.mate_api.global.config.properties.BidNoticeAttachmentContentProperties
import kr.co.mate.mate_api.global.exception.BidNoticeAttachmentErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BidNoticeAttachmentStreamAdmissionControllerTest {
    @Test
    @DisplayName("동시 stream 한도를 채우면 대기하지 않고 BNA007이며 permit 반환 후 다시 허용한다")
    fun acquire_capacityFull_rejectsImmediatelyAndAllowsAfterRelease() {
        val controller = controller(maxConcurrentStreams = 1)
        val first = controller.acquire()

        assertCapacityExceeded { controller.acquire() }

        first.close()
        controller.acquire().close()
    }

    @Test
    @DisplayName("permit 중복 close는 semaphore를 초과 반환하지 않는다")
    fun close_duplicate_releasesPermitOnce() {
        val controller = controller(maxConcurrentStreams = 1)
        val first = controller.acquire()

        first.close()
        first.close()
        val second = controller.acquire()

        assertCapacityExceeded { controller.acquire() }
        second.close()
    }

    @Test
    @DisplayName("동시에 경쟁해도 한도 1에서는 정확히 한 요청만 permit을 확보한다")
    fun acquire_concurrentRequests_allowsExactlyOne() {
        val controller = controller(maxConcurrentStreams = 1)
        val start = CountDownLatch(1)
        val attempted = CountDownLatch(2)
        val releaseWinner = CountDownLatch(1)
        val permits = CopyOnWriteArrayList<AutoCloseable>()
        val failures = CopyOnWriteArrayList<MateException>()
        val executor = Executors.newFixedThreadPool(2)

        try {
            val futures =
                (1..2).map {
                    executor.submit {
                        start.await()
                        try {
                            val permit = controller.acquire()
                            permits += permit
                            attempted.countDown()
                            releaseWinner.await(5, TimeUnit.SECONDS)
                            permit.close()
                        } catch (exception: MateException) {
                            failures += exception
                            attempted.countDown()
                        }
                    }
                }
            start.countDown()

            assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue()
            assertThat(permits).hasSize(1)
            assertThat(failures).hasSize(1)
            assertThat(failures.single().errorCode).isEqualTo(BidNoticeAttachmentErrorCode.STREAM_CAPACITY_EXCEEDED)
            releaseWinner.countDown()
            futures.forEach { it.get(5, TimeUnit.SECONDS) }
        } finally {
            releaseWinner.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    @DisplayName("원천 resource close가 실패해도 결과는 permit을 정확히 한 번 반환한다")
    fun contentResult_contentCloseFailure_releasesPermitOnce() {
        val permitCloseCount = AtomicInteger()
        val content =
            object : BidNoticeAttachmentOpenedContent {
                override val contentLength: Long = 1

                override fun transferTo(outputStream: OutputStream): Long = 0

                override fun close() = throw IOException("close failed")
            }
        val result =
            BidNoticeAttachmentContentResult(
                bidNoticeId = 1,
                attachmentId = 2,
                fileName = "notice.pdf",
                contentType = "application/pdf",
                contentLength = 1,
                disposition = BidNoticeAttachmentContentDisposition.ATTACHMENT,
                content = content,
                streamPermit = BidNoticeAttachmentStreamPermit { permitCloseCount.incrementAndGet() },
            )

        assertThatThrownBy { result.close() }
            .isInstanceOf(IOException::class.java)
            .hasMessage("close failed")
        result.close()

        assertThat(permitCloseCount).hasValue(1)
    }

    private fun controller(maxConcurrentStreams: Int) =
        BidNoticeAttachmentStreamAdmissionController(
            BidNoticeAttachmentContentProperties(maxConcurrentStreams = maxConcurrentStreams),
        )

    private fun assertCapacityExceeded(action: () -> Unit) {
        assertThatThrownBy(action)
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(BidNoticeAttachmentErrorCode.STREAM_CAPACITY_EXCEEDED)
            }
    }
}
