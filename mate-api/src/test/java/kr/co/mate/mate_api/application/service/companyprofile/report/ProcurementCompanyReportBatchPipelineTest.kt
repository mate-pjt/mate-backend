package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.input.companyprofile.IndustryReferenceResolver
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportBatchWriteResult
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportObservationWritePort
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import kr.co.mate.mate_api.global.config.properties.ProcurementCompanyReportProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class ProcurementCompanyReportBatchPipelineTest {
    @Test
    fun `five streaming rows는 batch size two 이하의 세 writer transaction으로 나뉜다`() {
        val properties = ProcurementCompanyReportProperties(maxRows = 10, batchSize = 2)
        val batchSizes = mutableListOf<Int>()
        var writerCallCount = 0
        val writePort =
            ProcurementCompanyReportObservationWritePort { command ->
                batchSizes += command.rows.size + command.failures.size
                writerCallCount += 1
                when (writerCallCount) {
                    1 -> ProcurementCompanyReportBatchWriteResult(2, 1, 0, 1, 1)
                    2 -> ProcurementCompanyReportBatchWriteResult(2, 0, 1, 1, 0)
                    else -> ProcurementCompanyReportBatchWriteResult(1, 1, 0, 0, 0)
                }
            }
        val pipeline =
            ProcurementCompanyReportBatchPipeline(
                parser = ProcurementCompanyReportParser(BoundedUtf16TsvReader(properties), properties),
                accumulator =
                    ProcurementCompanyReportBatchAccumulator(
                        ProcurementCompanyReportFieldPolicy(),
                        currentTargetResolver(),
                    ),
                batchWriter = WriteProcurementCompanyReportObservationBatchService(writePort, FIXED_CLOCK),
                properties = properties,
            )

        val result = pipeline.process(UUID.randomUUID(), SyntheticProcurementCompanyReportFixture.source(fiveRows()))

        assertThat(batchSizes).containsExactly(2, 2, 1)
        assertThat(batchSizes).allMatch { it <= properties.batchSize }
        assertThat(result.maxBufferedRowCount).isEqualTo(2)
        assertThat(result.totalRowCount).isEqualTo(5)
        assertThat(result.successRowCount).isEqualTo(2)
        assertThat(result.failureRowCount).isEqualTo(1)
        assertThat(result.duplicateRowCount).isEqualTo(2)
        assertThat(result.companyCount).isEqualTo(1)
    }

    @Test
    fun `두번째 batch 저장 실패는 첫번째 committed 집계만 실패 결과에 보존한다`() {
        val properties = ProcurementCompanyReportProperties(maxRows = 10, batchSize = 2)
        var writerCallCount = 0
        val writePort =
            ProcurementCompanyReportObservationWritePort {
                writerCallCount += 1
                if (writerCallCount == 2) error("synthetic write failure")
                ProcurementCompanyReportBatchWriteResult(
                    totalRowCount = 2,
                    successRowCount = 1,
                    failureRowCount = 0,
                    duplicateRowCount = 1,
                    newCompanyCount = 1,
                )
            }
        val pipeline =
            ProcurementCompanyReportBatchPipeline(
                parser = ProcurementCompanyReportParser(BoundedUtf16TsvReader(properties), properties),
                accumulator =
                    ProcurementCompanyReportBatchAccumulator(
                        ProcurementCompanyReportFieldPolicy(),
                        currentTargetResolver(),
                    ),
                batchWriter = WriteProcurementCompanyReportObservationBatchService(writePort, FIXED_CLOCK),
                properties = properties,
            )

        val exception =
            assertThrows<ProcurementCompanyReportPipelineException> {
                pipeline.process(UUID.randomUUID(), SyntheticProcurementCompanyReportFixture.source(fiveRows()))
            }

        assertThat(exception.failureCode).isEqualTo("OBSERVATION_WRITE_FAILED")
        assertThat(exception.committedSummary)
            .isEqualTo(ProcurementCompanyReportIngestionSummary(2, 1, 0, 1, 1, 2))
    }

    private fun currentTargetResolver() =
        IndustryReferenceResolver { request ->
            IndustryReferenceResolution.Resolved(
                target = IndustryReferenceTarget(1, "4989", "지반조성·포장공사업"),
                matchMethod = IndustryReferenceMatchMethod.CURRENT_NAME,
                mappingId = null,
                displaySubcategoryName = null,
                normalizedSourceName = request.rawName,
            )
        }

    private fun fiveRows(): String =
        buildString {
            appendLine(HEADER)
            repeat(5) { index ->
                appendLine("합성회사\t124-81-00998\t일반\t합성업종$index\tY\tN\tN\t\t${index + 1}")
            }
        }

    private companion object {
        val FIXED_CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-14T00:00:00Z"), ZoneOffset.UTC)
        const val HEADER =
            "업체명\t사업자등록번호\t기업구분\t면허업종\t대표면허여부\t여성기업인증여부\t장애인기업인증여부\t사회적기업인증여부\t시공능력평가금액"
    }
}
