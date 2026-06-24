package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessingUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class SourcePayloadProcessingDispatcherTest {
    @DisplayName("dispatcher는 source payload ID를 processing use case에 전달한다")
    @Test
    fun dispatch_callsProcessingUseCase() {
        val useCase = FakeSourcePayloadProcessingUseCase()
        val dispatcher = SourcePayloadProcessingDispatcher(useCase)

        dispatcher.dispatch(101L)

        assertThat(useCase.processedIds).containsExactly(101L)
    }

    @DisplayName("비동기 처리 예외는 원본 저장 흐름으로 다시 던지지 않는다")
    @Test
    fun dispatch_processingFailure_doesNotRethrow() {
        val useCase = FakeSourcePayloadProcessingUseCase(failure = RuntimeException("boom"))
        val dispatcher = SourcePayloadProcessingDispatcher(useCase)

        assertThatCode { dispatcher.dispatch(102L) }.doesNotThrowAnyException()
        assertThat(useCase.processedIds).containsExactly(102L)
    }

    private class FakeSourcePayloadProcessingUseCase(
        private val failure: RuntimeException? = null,
    ) : SourcePayloadProcessingUseCase {
        val processedIds = mutableListOf<Long>()

        override fun process(sourcePayloadId: Long): SourcePayloadProcessResult {
            processedIds += sourcePayloadId
            failure?.let { throw it }

            return SourcePayloadProcessResult(
                sourcePayloadId = sourcePayloadId,
                processed = true,
                status = SourcePayloadStatus.PROCESSED,
                succeededItemCount = 1,
                failedItemCount = 0,
            )
        }
    }
}
