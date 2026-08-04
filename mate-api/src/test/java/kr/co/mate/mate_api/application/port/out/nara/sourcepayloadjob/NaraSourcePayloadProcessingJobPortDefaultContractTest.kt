package kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.mock

class NaraSourcePayloadProcessingJobPortDefaultContractTest {
    @DisplayName("수동 요청 기능을 구현하지 않은 기존 포트 구현은 잠금 조회 기본값으로 null을 반환한다")
    @Test
    fun optionalManualLookupMethods_defaultToNull() {
        val port = mock(NaraSourcePayloadProcessingJobPort::class.java, CALLS_REAL_METHODS)

        assertThat(port.findByRequestKeyIncludingDeletedForUpdate("request-key")).isNull()
        assertThat(port.findStateForUpdate(1L)).isNull()
    }
}
