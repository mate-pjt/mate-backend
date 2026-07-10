package kr.co.mate.mate_api.application.service.bid.participationregion

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadProcessingUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class ParticipationRegionSourcePayloadProcessingDispatcherTest {
    @Test
    @DisplayName("dispatcher는 참가가능지역 원문 저장 ID를 processing use case에 전달한다")
    fun dispatch_callsProcessingUseCase() {
        val useCase = FakeProcessingUseCase()
        val dispatcher = ParticipationRegionSourcePayloadProcessingDispatcher(useCase)

        dispatcher.dispatch(101L)

        assertThat(useCase.processedIds).containsExactly(101L)
    }

    @Test
    @DisplayName("비동기 처리 예외는 원문 저장 흐름으로 다시 던지지 않는다")
    fun dispatch_processingFailure_doesNotRethrow() {
        val useCase = FakeProcessingUseCase(failure = RuntimeException("boom"))
        val dispatcher = ParticipationRegionSourcePayloadProcessingDispatcher(useCase)

        assertThatCode { dispatcher.dispatch(102L) }.doesNotThrowAnyException()
        assertThat(useCase.processedIds).containsExactly(102L)
    }

    private class FakeProcessingUseCase(
        private val failure: RuntimeException? = null,
    ) : BidNoticeParticipationRegionSourcePayloadProcessingUseCase {
        val processedIds = mutableListOf<Long>()

        override fun process(sourcePayloadId: Long): BidNoticeParticipationRegionSourcePayloadProcessResult {
            processedIds += sourcePayloadId
            failure?.let { throw it }

            return BidNoticeParticipationRegionSourcePayloadProcessResult(
                sourcePayloadId = sourcePayloadId,
                processed = true,
                status = BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED,
            )
        }
    }
}
