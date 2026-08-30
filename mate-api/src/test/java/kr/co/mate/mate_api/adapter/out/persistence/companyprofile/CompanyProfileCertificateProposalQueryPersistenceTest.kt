package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationValueReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalTargetReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalValueReadModel
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfileCertificateProposalQueryPersistenceTest {
    @Autowired
    private lateinit var queryPort: CompanyProfileProposalQueryPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `증명서 proposal은 문서 revision과 기본정보 before after current를 typed 값으로 읽는다`() {
        val fixture = fixture()

        val proposal =
            queryPort
                .findPage(
                    CompanyProfileProposalReadQuery(
                        fixture.companyId,
                        setOf(CompanyProfileProposalStatus.PENDING),
                        offset = 0,
                        size = 2,
                    ),
                ).items
                .single()

        assertThat(proposal.sourceType).isEqualTo("BUSINESS_REGISTRATION_CERTIFICATE")
        assertThat(proposal.sourceDocumentId).isEqualTo(fixture.documentId)
        assertThat(proposal.sourceDocumentVersionId).isEqualTo(fixture.versionId)
        assertThat(proposal.sourceDocumentVersionNumber).isEqualTo(1)
        assertThat(proposal.sourceIssueDate).isEqualTo(ISSUE_DATE)
        assertThat(proposal.items.map { it.fieldType }).containsOnly(CompanyProfileProposalFieldType.BASIC_INFORMATION)

        val companyName = proposal.items.first { it.target == basicTarget(CompanyProfileBasicInformationField.COMPANY_NAME) }
        assertThat(companyName.beforeValue).isEqualTo(basicValue("기존 회사"))
        assertThat(companyName.afterValue).isEqualTo(basicValue("새 회사"))
        assertThat(companyName.currentTargetVersion).isZero()
        assertThat(companyName.currentValue).isEqualTo(basicValue("기존 회사"))

        val address = proposal.items.first { it.target == basicTarget(CompanyProfileBasicInformationField.BASE_ADDRESS) }
        assertThat(address.beforeValue).isEqualTo(basicValue("서울 중구 세종대로 100"))
        assertThat(address.afterValue).isEqualTo(basicValue("서울 중구 세종대로 110"))
        assertThat(address.currentValue).isEqualTo(basicValue("서울 중구 세종대로 100"))
    }

    private fun fixture(): Fixture {
        val accountId = insertAccount()
        val companyId = insertCompany()
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val ocrJobId = UUID.randomUUID()
        val ocrResultId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_documents(id,document_type,owner_account_id,company_id,current_version_id,status," +
                "created_at,updated_at) VALUES (?,'BUSINESS_REGISTRATION',?,?,?,'ACTIVE',?,?)",
            documentId,
            accountId,
            companyId,
            versionId,
            NOW,
            NOW,
        )
        insertVersion(documentId, versionId, accountId)
        insertOcrJob(versionId, ocrJobId)
        insertOcrResult(versionId, ocrJobId, ocrResultId)
        val proposalId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_document_id," +
                "source_document_version_id,source_ocr_result_id,status,version,detected_at,created_at,updated_at) " +
                "VALUES (?,?,'BUSINESS_REGISTRATION_CERTIFICATE',?,?,?,'PENDING',1,?,?,?)",
            proposalId,
            companyId,
            documentId,
            versionId,
            ocrResultId,
            NOW,
            NOW,
            NOW,
        )
        insertBasicItem(proposalId, companyId, "a".repeat(64), "COMPANY_NAME", "기존 회사", "새 회사")
        insertBasicItem(proposalId, companyId, "b".repeat(64), "BASE_ADDRESS", "서울 중구 세종대로 100", "서울 중구 세종대로 110")
        return Fixture(companyId, documentId, versionId)
    }

    private fun insertVersion(
        documentId: UUID,
        versionId: UUID,
        accountId: Long,
    ) {
        val quarantineKey = "quarantine/company-documents/2026/08/$documentId/$versionId"
        val managedKey = "managed/company-documents/2026/08/$documentId/$versionId"
        jdbc.update(
            """
            INSERT INTO company_document_versions
                (id,document_id,version_number,uploader_account_id,idempotency_key,status,original_filename,
                 declared_content_type,declared_size_bytes,sha256,storage_bucket,storage_key,upload_url_issued_at,
                 upload_url_expires_at,upload_session_expires_at,confirmed_content_type,confirmed_size_bytes,
                 storage_version_id,storage_encryption,storage_uploaded_at,upload_confirmed_at,quarantine_storage_bucket,
                 quarantine_storage_key,quarantine_storage_version_id,source_cleanup_pending,created_at,updated_at)
            VALUES (?,?,1,?,?,'OCR_SUCCEEDED','certificate.pdf','application/pdf',1024,?,'private-bucket',?,?,?,?
                    ,'application/pdf',1024,'managed-version','AES256',?,?,'private-bucket',?,'source-version',TRUE,?,?)
            """.trimIndent(),
            versionId,
            documentId,
            accountId,
            UUID.randomUUID(),
            SHA256,
            managedKey,
            NOW,
            NOW.plusMinutes(10),
            NOW.plusMinutes(30),
            NOW.plusSeconds(20),
            NOW.plusSeconds(20),
            quarantineKey,
            NOW,
            NOW.plusMinutes(1),
        )
    }

    private fun insertOcrJob(
        versionId: UUID,
        ocrJobId: UUID,
    ) {
        jdbc.update(
            "INSERT INTO company_document_ocr_jobs(id,version_id,sha256,processing_generation,status,attempt_count," +
                "last_attempt_started_at,engine,engine_version,model_version,result_digest,processed_at,created_at,updated_at) " +
                "VALUES (?,?,?,1,'SUCCEEDED',1,?,'paddleocr','3.2.0','PP-OCRv5',?,?,?,?)",
            ocrJobId,
            versionId,
            SHA256,
            NOW.plusSeconds(50),
            OCR_DIGEST,
            NOW.plusMinutes(1),
            NOW.plusSeconds(1),
            NOW.plusMinutes(1),
        )
    }

    private fun insertOcrResult(
        versionId: UUID,
        ocrJobId: UUID,
        ocrResultId: UUID,
    ) {
        jdbc.update(
            """
            INSERT INTO business_registration_ocr_results
                (id,ocr_job_id,version_id,sha256,detected_document_kind,document_kind_confidence,
                 business_number_normalized,business_number_confidence,company_name_raw,company_name_normalized,
                 company_name_confidence,company_name_provenance,representative_name_normalized,
                 representative_name_confidence,opening_date_normalized,opening_date_confidence,business_address_raw,
                 business_address_normalized,business_address_confidence,business_address_provenance,issue_date,
                 issue_date_confidence,detected_content_type,page_count,engine,engine_version,model_version,duration_ms,
                 result_digest,extracted_at,created_at,updated_at)
            VALUES (?,?,?,?,'BUSINESS_REGISTRATION_CERTIFICATE',0.9900,'1234567891',0.9900,'새 회사','새 회사',
                    0.9900,'BUSINESS_REGISTRATION_CERTIFICATE_OCR','새 대표',0.9900,'20210101',0.9900,
                    '서울 중구 세종대로 110','서울 중구 세종대로 110',0.9900,
                    'BUSINESS_REGISTRATION_CERTIFICATE_OCR',?,0.9900,'application/pdf',1,'paddleocr','3.2.0',
                    'PP-OCRv5',1000,?,?,?,?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            ISSUE_DATE,
            OCR_DIGEST,
            NOW.plusMinutes(1),
            NOW.plusMinutes(1),
            NOW.plusMinutes(1),
        )
    }

    private fun insertBasicItem(
        proposalId: UUID,
        companyId: Long,
        targetKey: String,
        field: String,
        beforeValue: String,
        afterValue: String,
    ) {
        jdbc.update(
            "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                "basic_field,before_text_value,after_text_value,expected_target_version,status,version,created_at,updated_at) " +
                "VALUES (?,?,?,'BASIC_INFORMATION','UPDATE',?,?,?,?,0,'PENDING',1,?,?)",
            UUID.randomUUID(),
            proposalId,
            companyId,
            targetKey,
            field,
            beforeValue,
            afterValue,
            NOW,
            NOW,
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "certificate-query-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,opening_date,base_address," +
                    "detail_address,verification_status) VALUES ('CONSTRUCTION','기존 회사',?,'기존 대표',DATE '2020-01-01'," +
                    "'서울  중구','세종대로  100','LEGACY') RETURNING id",
                Long::class.java,
                randomBusinessNumber(),
            ),
        )

    private fun basicTarget(field: CompanyProfileBasicInformationField) = CompanyProfileProposalTargetReadModel.BasicInformation(field)

    private fun basicValue(value: String) =
        CompanyProfileProposalValueReadModel.BasicInformation(CompanyProfileBasicInformationValueReadModel(value))

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '1')
            .take(10)

    private data class Fixture(
        val companyId: Long,
        val documentId: UUID,
        val versionId: UUID,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-20T00:00:00Z")
        val ISSUE_DATE: LocalDate = LocalDate.of(2026, 8, 19)
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val OCR_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
    }
}
