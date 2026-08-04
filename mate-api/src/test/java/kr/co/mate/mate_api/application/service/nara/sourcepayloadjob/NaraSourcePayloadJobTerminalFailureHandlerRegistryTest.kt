package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class NaraSourcePayloadJobTerminalFailureHandlerRegistryTest {
    @DisplayName("BASE_AMOUNT handler가 없으면 애플리케이션 구성 오류로 거부한다")
    @Test
    fun constructor_withoutBaseAmountHandler_rejectsConfiguration() {
        assertThatThrownBy { NaraSourcePayloadJobTerminalFailureHandlerRegistry(emptyList()) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @DisplayName("같은 payload type handler가 둘 이상이면 애플리케이션 구성 오류로 거부한다")
    @Test
    fun constructor_duplicatePayloadType_rejectsConfiguration() {
        assertThatThrownBy {
            NaraSourcePayloadJobTerminalFailureHandlerRegistry(
                listOf(RecordingHandler(), RecordingHandler()),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @DisplayName("handler가 없는 다른 원문 종류는 기존 실패 흐름을 유지한다")
    @Test
    fun handleIfPresent_unregisteredPayloadType_keepsExistingFlow() {
        val baseAmountHandler = RecordingHandler()
        val registry = NaraSourcePayloadJobTerminalFailureHandlerRegistry(listOf(baseAmountHandler))

        registry.handleIfPresent(context(NaraSourcePayloadType.PARTICIPATION_REGION))

        assertThat(baseAmountHandler.contexts).isEmpty()
    }

    @DisplayName("BASE_AMOUNT 최종 실패는 등록된 handler를 정확히 한 번 호출한다")
    @Test
    fun handleIfPresent_baseAmount_callsRegisteredHandlerOnce() {
        val baseAmountHandler = RecordingHandler()
        val registry = NaraSourcePayloadJobTerminalFailureHandlerRegistry(listOf(baseAmountHandler))
        val context = context(NaraSourcePayloadType.BASE_AMOUNT)

        registry.handleIfPresent(context)

        assertThat(baseAmountHandler.contexts).containsExactly(context)
    }

    private fun context(payloadType: NaraSourcePayloadType) =
        NaraSourcePayloadJobTerminalFailureContext(
            jobId = 11L,
            payloadType = payloadType,
            requestKey = "request-key",
            collectionRunId = 21L,
            collectionOperation = NaraCollectionRunOperation.BASE_AMOUNT,
            errorCode = "PERMANENT_PROCESSING_FAILURE",
            errorMessage = "원문 처리 실패",
            failedAt = OffsetDateTime.parse("2026-07-29T06:00:00Z"),
        )

    private class RecordingHandler : NaraSourcePayloadJobTerminalFailureHandler {
        override val payloadType = NaraSourcePayloadType.BASE_AMOUNT
        val contexts = mutableListOf<NaraSourcePayloadJobTerminalFailureContext>()

        override fun handle(context: NaraSourcePayloadJobTerminalFailureContext) {
            contexts += context
        }
    }
}
