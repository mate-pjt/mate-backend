package kr.co.mate.mate_api.application.service.deployment

import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeError
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeFailure
import kr.co.mate.mate_api.application.port.input.deployment.CutoverProbeRequest
import kr.co.mate.mate_api.application.port.out.deployment.CutoverProbeSnapshotPort
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CutoverProbeServiceTest {
    @Test
    fun bothApprovedPairsInspectTheirExactSchemaAndEchoInput() {
        for (from in 0..1) {
            for (count in listOf(0L, 1L, Long.MAX_VALUE)) {
                var observedSchema = 0
                val service =
                    CutoverProbeService {
                        observedSchema = it
                        count
                    }
                val request = CutoverProbeRequest(from, 1)
                val result = service.probe(request)
                assertThat(observedSchema).isEqualTo(128 + from)
                assertThat(result.request).isEqualTo(request)
                assertThat(result.incompatibleNonterminal).isEqualTo(count)
                assertThat(result.status).isEqualTo(if (count == 0L) "safe" else "busy")
            }
        }
    }

    @Test
    fun unsupportedPairDoesNotReadDatabaseAndNegativeCountIsNotSafe() {
        val unread = CutoverProbeService { error("must not read") }
        for (request in listOf(CutoverProbeRequest(-1, 1), CutoverProbeRequest(2, 1), CutoverProbeRequest(0, 0))) {
            assertThatThrownBy { unread.probe(request) }.isInstanceOfSatisfying(CutoverProbeFailure::class.java) {
                assertThat(it.code).isEqualTo(CutoverProbeError.CUTOVER_PROBE_UNSUPPORTED_CONTRACT)
            }
        }
        assertThatThrownBy { CutoverProbeService { -1 }.probe(CutoverProbeRequest(0, 1)) }
            .isInstanceOf(CutoverProbeFailure::class.java)
    }

    @Test
    fun snapshotFailureCannotBeTurnedIntoZero() {
        val failure = CutoverProbeFailure(CutoverProbeError.CUTOVER_PROBE_SCHEMA_UNSUPPORTED)
        val service = CutoverProbeService(CutoverProbeSnapshotPort { throw failure })
        assertThatThrownBy { service.probe(CutoverProbeRequest(1, 1)) }.isSameAs(failure)
    }
}
