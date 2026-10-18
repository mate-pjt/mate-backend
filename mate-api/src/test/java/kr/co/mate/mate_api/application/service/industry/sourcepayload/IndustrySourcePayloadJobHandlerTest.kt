package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.industry.sourcepayload.job.IndustrySourcePayloadJobFinalizer
import kr.co.mate.mate_api.application.service.industry.sourcepayload.job.IndustrySourcePayloadJobHandler
import kr.co.mate.mate_api.application.service.industry.sourcepayload.parser.NaraIndustryMasterPayloadParser
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.exception.IndustryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class IndustrySourcePayloadJobHandlerTest {
    @Test
    fun businessError_keepsWorkerClassificationButDropsDetailsAndExceptionChain() {
        listOf(
            NaraRangeCollectionErrorCode.WRITE_FENCED,
            NaraRangeCollectionErrorCode.INVALID_HISTORY,
            NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION,
            IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE,
        ).forEach { code ->
            val original =
                MateException(code, "SYNTHETIC_PRIVATE_DETAIL").apply {
                    initCause(IllegalStateException("SYNTHETIC_PRIVATE_CAUSE"))
                    addSuppressed(IllegalStateException("SYNTHETIC_PRIVATE_SUPPRESSED"))
                }
            val actual = propagated(original)
            assertThat(actual).isNotSameAs(original)
            assertThat(actual.errorCode).isSameAs(code)
            assertThat(actual.message).isEqualTo(code.message)
            assertThat(actual.retryAfterSeconds).isNull()
            assertThat(actual.cause).isNull()
            assertThat(actual.suppressed).isEmpty()
        }
    }

    @Test
    fun businessError_preservesExplicitRetryDelayWithoutPreservingCause() {
        val original =
            MateException(IndustryErrorCode.INVALID_INDUSTRY_CATEGORY_CODE, 30L).apply {
                initCause(IllegalStateException("SYNTHETIC_PRIVATE_CAUSE"))
            }
        val actual = propagated(original)
        assertThat(actual.errorCode).isSameAs(original.errorCode)
        assertThat(actual.retryAfterSeconds).isEqualTo(30L)
        assertThat(actual.message).isEqualTo(original.errorCode.message)
        assertThat(actual.cause).isNull()
    }

    @Test
    fun unsupportedV2WorkerCannotSilentlyUseV3Parser() {
        val links = mock(IndustrySourcePayloadJobLinkPort::class.java)
        val raws = mock(IndustrySourcePayloadPort::class.java)
        val parser = mock(NaraIndustryMasterPayloadParser::class.java)
        val finalizer = mock(IndustrySourcePayloadJobFinalizer::class.java)
        val claim = mock(NaraSourcePayloadJobClaimResult::class.java)
        val raw = mock(kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult::class.java)
        `when`(claim.jobId).thenReturn(1L)
        `when`(claim.payloadType).thenReturn(NaraSourcePayloadType.INDUSTRY_MASTER)
        `when`(raw.processingJobId).thenReturn(1L)
        `when`(raws.findById(10L)).thenReturn(raw)
        `when`(links.findByJobId(1L)).thenReturn(
            kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkResult(
                1L,
                10L,
                null,
                "INITIAL",
                null,
                "industry-master-v2",
                OffsetDateTime.parse("2030-01-01T00:00:00Z"),
            ),
        )
        val handler = IndustrySourcePayloadJobHandler(raws, links, parser, finalizer)
        val error =
            assertThrows<kr.co.mate.mate_api.application.service.nara.sourcepayloadjob.NaraSourcePayloadJobPermanentException> {
                handler.prepare(claim)
            }
        assertThat(error.message).isEqualTo("INDUSTRY_PROCESSING_PERMANENT_FAILURE")
        org.mockito.Mockito.verifyNoInteractions(parser, finalizer)
    }

    private fun propagated(original: MateException): MateException {
        val links = mock(IndustrySourcePayloadJobLinkPort::class.java)
        `when`(links.findByJobId(1L)).thenThrow(original)
        val handler =
            IndustrySourcePayloadJobHandler(
                mock(IndustrySourcePayloadPort::class.java),
                links,
                mock(NaraIndustryMasterPayloadParser::class.java),
                mock(IndustrySourcePayloadJobFinalizer::class.java),
            )
        val claim =
            NaraSourcePayloadJobClaimResult(
                jobId = 1L,
                payloadType = NaraSourcePayloadType.INDUSTRY_MASTER,
                requestKey = "synthetic-handler-error",
                processingToken = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingAttemptCount = 1,
                processingStartedAt = OffsetDateTime.parse("2030-01-01T00:00:00Z"),
                itemCount = 1,
                collectionRunId = null,
                collectionOperation = null,
                pageNo = null,
            )
        return assertThrows<MateException> { handler.prepare(claim) }
    }
}
