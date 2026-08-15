package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.LockedCompanyProfileProposalItem
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileChangeAction
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalItemStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfileProposalAbsenceSourceVerificationPersistenceTest {
    @Autowired
    private lateinit var capabilityVerifier: CompanyCapabilityProposalSourceVerifier

    @Autowired
    private lateinit var certificationVerifier: CompanyCertificationProposalSourceVerifier

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `report company가 있지만 exact target이 없으면 REMOVE source를 허용한다`() {
        val fixture = fixture(includeReportCompany = true)
        val capabilityEvidence =
            capabilityVerifier.verify(
                fixture.companyId,
                fixture.snapshotId,
                capabilityRemove(fixture.primaryIndustryId),
                fixture.primaryIndustryId,
                TARGET_NAME,
            )

        assertThat(capabilityEvidence.snapshotDate).isEqualTo(SNAPSHOT_DATE)
        assertThat(
            certificationVerifier.verify(
                fixture.companyId,
                fixture.snapshotId,
                certificationRemove(),
                ProcurementCompanyCertificationType.WOMEN_OWNED,
            ),
        ).isEqualTo(SNAPSHOT_DATE)
    }

    @Test
    fun `exact capability candidate가 있으면 forged REMOVE를 거절하고 source row를 변경하지 않는다`() {
        val fixture = fixture(includeReportCompany = true)
        insertCapability(fixture.reportCompanyId!!, fixture.primaryIndustryId, TARGET_NAME, BigDecimal("100"))
        val sourceRowsBefore = sourceRowCount(fixture.snapshotId)

        assertThrows<MateException> {
            capabilityVerifier.verify(
                fixture.companyId,
                fixture.snapshotId,
                capabilityRemove(fixture.primaryIndustryId),
                fixture.primaryIndustryId,
                TARGET_NAME,
            )
        }

        assertThat(sourceRowCount(fixture.snapshotId)).isEqualTo(sourceRowsBefore)
        assertThat(profileWriteCount(fixture.companyId)).isZero()
    }

    @Test
    fun `UNKNOWN certification candidate도 같은 type REMOVE를 거절하고 write하지 않는다`() {
        val fixture = fixture(includeReportCompany = true)
        insertCertification(
            fixture.reportCompanyId!!,
            ProcurementCompanyCertificationType.WOMEN_OWNED,
            CompanyProfileCertificationStatus.UNKNOWN,
        )
        val sourceRowsBefore = sourceRowCount(fixture.snapshotId)

        assertThrows<MateException> {
            certificationVerifier.verify(
                fixture.companyId,
                fixture.snapshotId,
                certificationRemove(),
                ProcurementCompanyCertificationType.WOMEN_OWNED,
            )
        }

        assertThat(sourceRowCount(fixture.snapshotId)).isEqualTo(sourceRowsBefore)
        assertThat(profileWriteCount(fixture.companyId)).isZero()
    }

    @Test
    fun `다른 industry normalized source certification type만 있으면 exact REMOVE를 허용한다`() {
        val fixture = fixture(includeReportCompany = true)
        insertCapability(fixture.reportCompanyId!!, fixture.secondaryIndustryId, "금속창호공사업", BigDecimal("100"))
        insertCapability(fixture.reportCompanyId, fixture.primaryIndustryId, "다른토공사", BigDecimal("200"))
        insertCertification(
            fixture.reportCompanyId,
            ProcurementCompanyCertificationType.DISABLED_OWNED,
            CompanyProfileCertificationStatus.YES,
        )

        capabilityVerifier.verify(
            fixture.companyId,
            fixture.snapshotId,
            capabilityRemove(fixture.primaryIndustryId),
            fixture.primaryIndustryId,
            TARGET_NAME,
        )
        certificationVerifier.verify(
            fixture.companyId,
            fixture.snapshotId,
            certificationRemove(),
            ProcurementCompanyCertificationType.WOMEN_OWNED,
        )
    }

    @Test
    fun `authoritative하지 않은 snapshot은 REMOVE source가 아니다`() {
        val fixture = fixture(includeReportCompany = false, status = "RECEIVED")

        assertThrows<MateException> {
            capabilityVerifier.verify(
                fixture.companyId,
                fixture.snapshotId,
                capabilityRemove(fixture.primaryIndustryId),
                fixture.primaryIndustryId,
                TARGET_NAME,
            )
        }
        assertThrows<MateException> {
            certificationVerifier.verify(
                fixture.companyId,
                fixture.snapshotId,
                certificationRemove(),
                ProcurementCompanyCertificationType.WOMEN_OWNED,
            )
        }
    }

    @Test
    fun `REMOVE가 source observation을 참조하면 거절한다`() {
        val fixture = fixture(includeReportCompany = false)

        assertThrows<MateException> {
            capabilityVerifier.verify(
                fixture.companyId,
                fixture.snapshotId,
                capabilityRemove(fixture.primaryIndustryId, sourceObservationId = 1L),
                fixture.primaryIndustryId,
                TARGET_NAME,
            )
        }
        assertThrows<MateException> {
            certificationVerifier.verify(
                fixture.companyId,
                fixture.snapshotId,
                certificationRemove(sourceObservationId = 1L),
                ProcurementCompanyCertificationType.WOMEN_OWNED,
            )
        }
    }

    @Test
    fun `다른 회사의 exact observation은 REMOVE를 막지 않는다`() {
        val fixture = fixture(includeReportCompany = false)
        val otherCompany = insertCompany(nextBusinessNumber())
        val otherReportCompany = insertReportCompany(fixture.snapshotId, businessNumber(otherCompany))
        insertCapability(otherReportCompany, fixture.primaryIndustryId, TARGET_NAME, BigDecimal("100"))
        insertCertification(
            otherReportCompany,
            ProcurementCompanyCertificationType.WOMEN_OWNED,
            CompanyProfileCertificationStatus.UNKNOWN,
        )

        capabilityVerifier.verify(
            fixture.companyId,
            fixture.snapshotId,
            capabilityRemove(fixture.primaryIndustryId),
            fixture.primaryIndustryId,
            TARGET_NAME,
        )
        certificationVerifier.verify(
            fixture.companyId,
            fixture.snapshotId,
            certificationRemove(),
            ProcurementCompanyCertificationType.WOMEN_OWNED,
        )
    }

    private fun fixture(
        includeReportCompany: Boolean,
        status: String = "PROCESSED",
    ): Fixture {
        val businessNumber = nextBusinessNumber()
        val companyId = insertCompany(businessNumber)
        val snapshotId = insertSnapshot(status)
        return Fixture(
            companyId = companyId,
            snapshotId = snapshotId,
            reportCompanyId = if (includeReportCompany) insertReportCompany(snapshotId, businessNumber) else null,
            primaryIndustryId = industryId("4989"),
            secondaryIndustryId = industryId("4991"),
        )
    }

    private fun capabilityRemove(
        industryId: Long,
        sourceObservationId: Long? = null,
    ): LockedCompanyProfileProposalItem =
        removeItem(
            fieldType = CompanyProfileProposalFieldType.CAPABILITY_AMOUNT,
            industryId = industryId,
            normalizedName = TARGET_NAME,
            sourceCapabilityObservationId = sourceObservationId,
        )

    private fun certificationRemove(sourceObservationId: Long? = null): LockedCompanyProfileProposalItem =
        removeItem(
            fieldType = CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION,
            certificationType = ProcurementCompanyCertificationType.WOMEN_OWNED,
            sourceCertificationObservationId = sourceObservationId,
        )

    @Suppress("LongParameterList")
    private fun removeItem(
        fieldType: CompanyProfileProposalFieldType,
        industryId: Long? = null,
        normalizedName: String? = null,
        certificationType: ProcurementCompanyCertificationType? = null,
        sourceCapabilityObservationId: Long? = null,
        sourceCertificationObservationId: Long? = null,
    ): LockedCompanyProfileProposalItem =
        LockedCompanyProfileProposalItem(
            id = UUID.randomUUID(),
            version = 1L,
            lifecycleFloor = NOW,
            fieldType = fieldType,
            industryItemType = null,
            action = CompanyProfileChangeAction.REMOVE,
            status = CompanyProfileProposalItemStatus.PENDING,
            expectedTargetVersion = 1L,
            displayIndustryId = industryId,
            normalizedSourceName = normalizedName,
            certificationType = certificationType,
            beforeAmountKrw = if (industryId == null) null else BigDecimal("100"),
            afterAmountKrw = null,
            beforeRepresentativeLicense = null,
            afterRepresentativeLicense = null,
            beforeCertificationStatus = if (certificationType == null) null else CompanyProfileCertificationStatus.YES,
            afterCertificationStatus = null,
            sourceCapabilityObservationId = sourceCapabilityObservationId,
            sourceCertificationObservationId = sourceCertificationObservationId,
            industryId = null,
            beforeIndustryPresent = null,
            afterIndustryPresent = null,
            beforeRepresentativeStatus = null,
            afterRepresentativeStatus = null,
            beforeRepresentativeIndustryId = null,
            afterRepresentativeIndustryId = null,
            sourceIndustryObservationId = null,
        )

    private fun insertSnapshot(status: String): UUID =
        UUID.randomUUID().also { id ->
            if (status == "PROCESSED") {
                jdbc.update(
                    "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename," +
                        "content_sha256,status,total_row_count,success_row_count,company_count,uploaded_at," +
                        "processing_started_at,processed_at,created_at,updated_at) " +
                        "VALUES (?,'G2B_REPORT',?,?,'synthetic.tsv',?,'PROCESSED',1,1,1,?,?,?,?,?)",
                    id,
                    "absence-${UUID.randomUUID()}",
                    SNAPSHOT_DATE,
                    digest(),
                    NOW,
                    NOW,
                    NOW,
                    NOW,
                    NOW,
                )
            } else {
                jdbc.update(
                    "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename," +
                        "content_sha256,status,uploaded_at,created_at,updated_at) " +
                        "VALUES (?,'G2B_REPORT',?,?,'synthetic.tsv',?,'RECEIVED',?,?,?)",
                    id,
                    "absence-${UUID.randomUUID()}",
                    SNAPSHOT_DATE,
                    digest(),
                    NOW,
                    NOW,
                    NOW,
                )
            }
        }

    private fun insertReportCompany(
        snapshotId: UUID,
        businessNumber: String,
    ): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) VALUES (?,?,?) RETURNING id",
                Long::class.java,
                snapshotId,
                businessNumber,
                NOW,
            ),
        )

    private fun insertCapability(
        reportCompanyId: Long,
        industryId: Long,
        normalizedName: String,
        amount: BigDecimal?,
    ) {
        jdbc.update(
            "INSERT INTO procurement_company_capability_observations(report_company_id,source_row_number,row_fingerprint," +
                "raw_industry_name,normalized_source_name,raw_amount_text,amount_krw,mapping_status,target_industry_id,created_at) " +
                "VALUES (?,1,?,?,?,?,?,'CURRENT_CODE',?,?)",
            reportCompanyId,
            digest(),
            normalizedName,
            normalizedName,
            amount?.toPlainString() ?: "",
            amount,
            industryId,
            NOW,
        )
    }

    private fun insertCertification(
        reportCompanyId: Long,
        type: ProcurementCompanyCertificationType,
        status: CompanyProfileCertificationStatus,
    ) {
        jdbc.update(
            "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number," +
                "certification_type,raw_value,normalized_status,created_at) VALUES (?,1,?,'',?,?)",
            reportCompanyId,
            type.name,
            status.name,
            NOW,
        )
    }

    private fun insertCompany(businessNumber: String): Long =
        required(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) " +
                    "VALUES ('CONSTRUCTION','absence-company',?,'representative','LEGACY') RETURNING id",
                Long::class.java,
                businessNumber,
            ),
        )

    private fun businessNumber(companyId: Long): String =
        required(jdbc.queryForObject("SELECT business_number FROM companies WHERE id=?", String::class.java, companyId))

    private fun industryId(code: String): Long =
        required(jdbc.queryForObject("SELECT id FROM industries WHERE code=?", Long::class.java, code))

    private fun sourceRowCount(snapshotId: UUID): Long =
        required(
            jdbc.queryForObject(
                "SELECT count(*) FROM procurement_company_report_companies rc " +
                    "LEFT JOIN procurement_company_capability_observations co ON co.report_company_id=rc.id " +
                    "LEFT JOIN procurement_company_certification_observations ce ON ce.report_company_id=rc.id " +
                    "WHERE rc.snapshot_id=?",
                Long::class.java,
                snapshotId,
            ),
        )

    private fun profileWriteCount(companyId: Long): Long =
        required(
            jdbc.queryForObject(
                "SELECT (SELECT count(*) FROM company_construction_capability_entries WHERE company_id=?) + " +
                    "(SELECT count(*) FROM company_public_certification_values WHERE company_id=?)",
                Long::class.java,
                companyId,
                companyId,
            ),
        )

    private fun digest(): String =
        UUID
            .randomUUID()
            .toString()
            .replace("-", "")
            .repeat(2)

    private fun nextBusinessNumber(): String {
        val prefix = (businessSequence++ % 1_000_000_000).toString().padStart(9, '0')
        val weights = intArrayOf(1, 3, 7, 1, 3, 7, 1, 3, 5)
        var sum = prefix.indices.sumOf { (prefix[it] - '0') * weights[it] }
        sum += ((prefix[8] - '0') * 5) / 10
        return prefix + ((10 - sum % 10) % 10)
    }

    private fun <T : Any> required(value: T?): T = requireNotNull(value)

    private data class Fixture(
        val companyId: Long,
        val snapshotId: UUID,
        val reportCompanyId: Long?,
        val primaryIndustryId: Long,
        val secondaryIndustryId: Long,
    )

    private companion object {
        const val TARGET_NAME = "토공사업"
        val SNAPSHOT_DATE: LocalDate = LocalDate.of(2026, 8, 15)
        val NOW: OffsetDateTime = OffsetDateTime.of(2026, 8, 15, 12, 0, 0, 0, ZoneOffset.UTC)
        var businessSequence = 840_000_000
    }
}
