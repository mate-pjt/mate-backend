package kr.co.mate.mate_api.application.service.industry.sourcepayload

import kr.co.mate.mate_api.application.port.input.industry.sourcepayload.IndustrySourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadJobLinkPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.IndustrySourcePayloadPort
import kr.co.mate.mate_api.application.port.out.industry.sourcepayload.result.IndustrySourcePayloadResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.domain.industry.entity.enums.IndustrySourcePayloadStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.context.ApplicationEventPublisher
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class IndustrySourcePayloadIngestionServiceTest {
    private val raws = Mockito.mock(IndustrySourcePayloadPort::class.java)
    private val jobs = Mockito.mock(NaraSourcePayloadProcessingJobPort::class.java)
    private val links = Mockito.mock(IndustrySourcePayloadJobLinkPort::class.java)
    private val events = Mockito.mock(ApplicationEventPublisher::class.java)
    private val mapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-10-07T00:00:00Z"), ZoneOffset.UTC)
    private val service =
        IndustrySourcePayloadIngestionService(
            raws,
            jobs,
            links,
            Mockito.mock(kr.co.mate.mate_api.application.port.out.industry.sync.IndustryMasterSyncRunPort::class.java),
            kr.co.mate.mate_api.application.service.industry.sync
                .IndustryMasterSyncPageContract(),
            events,
            clock,
        )

    @Test
    fun duplicate_preservesOriginalFetchedAtAndDoesNotDispatch() {
        val command = command()
        val raw = raw(command)
        Mockito.doReturn(raw).`when`(raws).findByRequestKey(command.requestKey)
        val result = service.ingest(command.copy(fetchedAt = command.fetchedAt.plusDays(1)))
        assertThat(result.duplicate).isTrue()
        assertThat(result.sourcePayloadId).isEqualTo(raw.id)
        assertThat(result.processingJobId).isEqualTo(raw.processingJobId)
        assertThat(result.status).isEqualTo(IndustrySourcePayloadStatus.RECEIVED)
        Mockito.verifyNoInteractions(jobs, events)
    }

    @Test
    fun duplicateWithDifferentBody_isConflictInsteadOfReplacingEvidence() {
        val command = command()
        Mockito.doReturn(raw(command)).`when`(raws).findByRequestKey(command.requestKey)
        assertThatThrownBy { service.ingest(command.copy(payloadJson = mapper.readTree("""{"changed":true}"""))) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo("I006") }
        Mockito.verifyNoInteractions(jobs, events)
    }

    @Test
    fun invalidOperation_isRejectedBeforeAnyPersistence() {
        assertThatThrownBy { service.ingest(command().copy(operation = "unsupported")) }
            .isInstanceOfSatisfying(MateException::class.java) { assertThat(it.errorCode.code).isEqualTo("I004") }
        Mockito.verifyNoInteractions(raws, jobs, events)
    }

    private fun command() =
        IndustrySourcePayloadIngestCommand(
            "NARA",
            "getIndstrytyBaseLawrgltInfoList",
            "synthetic-key",
            mapper.readTree("{}"),
            mapper.readTree("""{"response":{"header":{"resultCode":"00"},"body":{"items":[]}}}"""),
            OffsetDateTime.parse("2026-10-07T00:00:00Z"),
        )

    private fun raw(c: IndustrySourcePayloadIngestCommand) =
        IndustrySourcePayloadResult(
            1,
            c.requestKey,
            c.requestParams,
            c.payloadJson,
            c.fetchedAt,
            IndustrySourcePayloadStatus.RECEIVED,
            0,
            0,
            0,
            null,
            false,
            2,
            c.source,
            c.operation,
            NaraSourcePayloadJobStatus.RECEIVED,
        )
}
