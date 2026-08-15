package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.input.companyprofile.IndustryReferenceResolver
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceMatchMethod
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolution
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceResolutionRequest
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ProcurementCompanyReportBatchAccumulatorTest {
    @Test
    fun `duplicate와 conflict candidate를 제거하지 않고 DB 판정을 위해 row별 전달한다`() {
        val resolver = RecordingResolver()
        val accumulator = ProcurementCompanyReportBatchAccumulator(ProcurementCompanyReportFieldPolicy(), resolver)
        val first = rawRow(2, industry = "토공사업", amount = "1,000")
        val duplicate = first.copy(sourceRowNumber = 3)
        val conflict = first.copy(sourceRowNumber = 4, rawCapabilityAmount = "2,000")

        val result = accumulator.accumulate(events(first, duplicate, conflict))

        assertThat(result.totalRowCount).isEqualTo(3)
        assertThat(result.rows).hasSize(3)
        assertThat(result.failures).isEmpty()
        assertThat(result.toString())
            .isEqualTo(
                "ProcurementCompanyReportObservationBatch(totalRowCount=3, rowCount=3, " +
                    "failureCount=0, observations=[REDACTED])",
            )
    }

    @Test
    fun `회사별 certification 충돌은 row failure이고 resolver에는 legal regime null만 전달한다`() {
        val resolver = RecordingResolver()
        val accumulator = ProcurementCompanyReportBatchAccumulator(ProcurementCompanyReportFieldPolicy(), resolver)
        val first = rawRow(2, industry = "토공사업", women = "Y")
        val conflict = rawRow(3, industry = "포장공사업", women = "N")

        val result = accumulator.accumulate(events(first, conflict))

        assertThat(result.rows).hasSize(2)
        assertThat(resolver.requests).allMatch { it.legalRegime == null && it.rawCode == null }
    }

    @Test
    fun `서로 다른 raw normalized source는 같은 current target이어도 합치지 않는다`() {
        val resolver = RecordingResolver()
        val accumulator = ProcurementCompanyReportBatchAccumulator(ProcurementCompanyReportFieldPolicy(), resolver)

        val result =
            accumulator.accumulate(events(rawRow(2, industry = "토공사업"), rawRow(3, industry = "포장공사업")))

        assertThat(
            result.rows
                .map { it.capability }
                .map { it.normalizedSourceName },
        ).containsExactly("토공사업", "포장공사업")
        assertThat(
            result.rows
                .map { it.capability }
                .map { it.targetIndustryId },
        ).containsOnly(1L)
    }

    private fun events(vararg rows: ProcurementCompanyReportRawRow): List<ProcurementCompanyReportParseEvent> =
        rows.map(ProcurementCompanyReportParseEvent::DataRow)

    private fun ProcurementCompanyReportBatchAccumulator.accumulate(
        events: List<ProcurementCompanyReportParseEvent>,
    ): ProcurementCompanyReportObservationBatch {
        val batch = startBatch(events.size)
        events.forEach { event -> accumulate(batch, event) }
        return batch.finish()
    }

    private fun rawRow(
        rowNumber: Int,
        industry: String,
        amount: String = "1,000",
        women: String = "N",
    ) = ProcurementCompanyReportRawRow(
        sourceRowNumber = rowNumber,
        rawCompanyName = "합성회사",
        rawBusinessNumber = "124-81-00998",
        rawCompanyType = "일반",
        rawIndustryName = industry,
        rawRepresentativeLicense = "Y",
        rawWomenCertification = women,
        rawDisabledCertification = "N",
        rawSocialCertification = "N",
        rawCapabilityAmount = amount,
    )

    private class RecordingResolver : IndustryReferenceResolver {
        val requests = mutableListOf<IndustryReferenceResolutionRequest>()

        override fun resolve(request: IndustryReferenceResolutionRequest): IndustryReferenceResolution {
            requests += request
            return IndustryReferenceResolution.Resolved(
                target = IndustryReferenceTarget(1, "4989", "지반조성ㆍ포장공사업"),
                matchMethod = IndustryReferenceMatchMethod.CURRENT_NAME,
                mappingId = null,
                displaySubcategoryName = null,
                normalizedSourceName = request.rawName,
            )
        }
    }
}
