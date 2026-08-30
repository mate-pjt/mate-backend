package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalConflictReason
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalDecisionPersistencePort
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionOutcome
import kr.co.mate.mate_api.application.service.companyprofile.proposal.CompanyProfileProposalDecisionTransactionService
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileBasicInformationField
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfileBasicInformationProposalDecisionPersistenceTest {
    @Autowired
    private lateinit var statePort: CompanyProfileProposalDecisionPersistencePort

    @Autowired
    private lateinit var aggregatePort: CompanyProfileProposalAggregatePersistencePort

    @Autowired
    private lateinit var capabilityPort: CompanyCapabilityProposalDecisionPort

    @Autowired
    private lateinit var certificationPort: CompanyCertificationProposalDecisionPort

    @Autowired
    private lateinit var membershipPort: CompanyIndustryMembershipProposalDecisionPort

    @Autowired
    private lateinit var representativePort: CompanyIndustryRepresentativeProposalDecisionPort

    @Autowired
    private lateinit var basicInformationPort: CompanyProfileBasicInformationProposalDecisionPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `선택한 기본정보만 회사 row에 적용하고 주소 파생값과 region을 같은 결정시각에 갱신한다`() {
        val fixture = fixture()
        val items = proposalItems(fixture.proposalId).associateBy(BasicItem::field)

        val outcome =
            decide(
                fixture,
                listOf(
                    accept(items.getValue(CompanyProfileBasicInformationField.COMPANY_NAME)),
                    reject(items.getValue(CompanyProfileBasicInformationField.REPRESENTATIVE_NAME)),
                    accept(items.getValue(CompanyProfileBasicInformationField.OPENING_DATE)),
                    accept(items.getValue(CompanyProfileBasicInformationField.BASE_ADDRESS)),
                ),
            )

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        val company =
            jdbc.queryForMap(
                "SELECT company_name,representative_name,opening_date,base_address,detail_address,zip_code,region_id " +
                    "FROM companies WHERE id=?",
                fixture.companyId,
            )
        assertThat(company)
            .containsEntry("company_name", "새 회사")
            .containsEntry("representative_name", "기존 대표")
            .containsEntry("base_address", "새특별시 새구 새로 2")
            .containsEntry("detail_address", null)
            .containsEntry("zip_code", null)
            .containsEntry("region_id", fixture.newRegionId)
        assertThat(company["opening_date"].toString()).isEqualTo("2021-02-03")
        val decisionTime =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT min(decided_at) FROM company_profile_change_proposal_items WHERE proposal_id=?",
                    OffsetDateTime::class.java,
                    fixture.proposalId,
                ),
            )
        val companyUpdatedAt =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT updated_at FROM companies WHERE id=?",
                    OffsetDateTime::class.java,
                    fixture.companyId,
                ),
            )
        assertThat(companyUpdatedAt).isEqualTo(decisionTime)
        assertThat(itemStatuses(fixture.proposalId))
            .containsEntry(CompanyProfileBasicInformationField.COMPANY_NAME.name, "ACCEPTED")
            .containsEntry(CompanyProfileBasicInformationField.REPRESENTATIVE_NAME.name, "REJECTED")
            .containsEntry(CompanyProfileBasicInformationField.OPENING_DATE.name, "ACCEPTED")
            .containsEntry(CompanyProfileBasicInformationField.BASE_ADDRESS.name, "ACCEPTED")
        assertThat(headerStatus(fixture.proposalId)).isEqualTo("DECIDED")
        assertThat(company.values).doesNotContain("RAW 회사", "RAW 주소")
    }

    @Test
    fun `proposal 뒤 선택 필드 current가 바뀌면 mixed batch 전체가 target stale이다`() {
        val fixture = fixture()
        val items = proposalItems(fixture.proposalId).associateBy(BasicItem::field)
        jdbc.update("UPDATE companies SET company_name='수기 변경 회사' WHERE id=?", fixture.companyId)

        val outcome =
            decide(
                fixture,
                listOf(
                    accept(items.getValue(CompanyProfileBasicInformationField.COMPANY_NAME)),
                    reject(items.getValue(CompanyProfileBasicInformationField.REPRESENTATIVE_NAME)),
                ),
            )

        assertThat(outcome).isEqualTo(
            CompanyProfileProposalDecisionTransactionOutcome.Conflict(CompanyProfileProposalConflictReason.TARGET_STALE),
        )
        assertThat(
            jdbc.queryForObject("SELECT company_name FROM companies WHERE id=?", String::class.java, fixture.companyId),
        ).isEqualTo("수기 변경 회사")
        assertThat(itemStatuses(fixture.proposalId).values).containsOnly("PENDING")
        assertThat(headerStatus(fixture.proposalId)).isEqualTo("PENDING")
    }

    @Test
    fun `source document current version이 바뀌면 ACCEPT 전에 전체를 거부한다`() {
        val fixture = fixture()
        val otherVersionId = insertOtherVerifiedVersion(fixture)
        jdbc.update("UPDATE company_documents SET current_version_id=? WHERE id=?", otherVersionId, fixture.documentId)
        val item = proposalItems(fixture.proposalId).first()

        assertThrows<MateException> { decide(fixture, listOf(accept(item))) }

        assertThat(itemStatuses(fixture.proposalId).values).containsOnly("PENDING")
        assertThat(
            jdbc.queryForObject("SELECT company_name FROM companies WHERE id=?", String::class.java, fixture.companyId),
        ).isEqualTo("기존 회사")
    }

    @Test
    fun `저장된 after 값이 source OCR과 다르면 mixed batch 전체를 적용하지 않는다`() {
        val fixture = fixture()
        val items = proposalItems(fixture.proposalId).associateBy(BasicItem::field)
        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET after_text_value='변조 회사' " +
                "WHERE proposal_id=? AND basic_field='COMPANY_NAME'",
            fixture.proposalId,
        )

        assertThrows<MateException> {
            decide(
                fixture,
                listOf(
                    accept(items.getValue(CompanyProfileBasicInformationField.COMPANY_NAME)),
                    reject(items.getValue(CompanyProfileBasicInformationField.REPRESENTATIVE_NAME)),
                ),
            )
        }

        assertThat(
            jdbc.queryForMap(
                "SELECT company_name,representative_name,opening_date,base_address,detail_address,zip_code,region_id " +
                    "FROM companies WHERE id=?",
                fixture.companyId,
            ),
        ).containsEntry("company_name", "기존 회사")
            .containsEntry("representative_name", "기존 대표")
            .containsEntry("base_address", "기존시  기존구")
            .containsEntry("detail_address", "기존로  1")
            .containsEntry("zip_code", "01234")
            .containsEntry("region_id", fixture.oldRegionId)
        assertThat(itemStatuses(fixture.proposalId).values).containsOnly("PENDING")
        assertThat(headerStatus(fixture.proposalId)).isEqualTo("PENDING")
    }

    @Test
    fun `더 최신 증명서가 supersede한 기본정보 item은 결정하지 않는다`() {
        val fixture = fixture()
        val item = proposalItems(fixture.proposalId).first()
        jdbc.update(
            "UPDATE company_profile_change_proposal_items SET status='SUPERSEDED',version=2," +
                "superseded_by_document_version_id=?,updated_at=? WHERE id=?",
            fixture.versionId,
            NOW.plusMinutes(3),
            item.id,
        )

        val outcome = decide(fixture, listOf(accept(item)))

        assertThat(outcome).isEqualTo(
            CompanyProfileProposalDecisionTransactionOutcome.Conflict(
                CompanyProfileProposalConflictReason.ITEM_SUPERSEDED,
            ),
        )
        assertThat(
            jdbc.queryForObject("SELECT status FROM company_profile_change_proposal_items WHERE id=?", String::class.java, item.id),
        ).isEqualTo("SUPERSEDED")
        assertThat(headerStatus(fixture.proposalId)).isEqualTo("PENDING")
        assertThat(
            jdbc.queryForObject("SELECT company_name FROM companies WHERE id=?", String::class.java, fixture.companyId),
        ).isEqualTo("기존 회사")
    }

    @Test
    fun `전체 REJECT는 source current version이 바뀌어도 회사값 검증 없이 item만 결정한다`() {
        val fixture = fixture()
        val otherVersionId = insertOtherVerifiedVersion(fixture)
        jdbc.update("UPDATE company_documents SET current_version_id=? WHERE id=?", otherVersionId, fixture.documentId)

        val outcome = decide(fixture, proposalItems(fixture.proposalId).map(::reject))

        assertThat(outcome).isEqualTo(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        assertThat(itemStatuses(fixture.proposalId).values).containsOnly("REJECTED")
        assertThat(
            jdbc.queryForMap(
                "SELECT company_name,representative_name,opening_date,base_address,detail_address,zip_code,region_id " +
                    "FROM companies WHERE id=?",
                fixture.companyId,
            ),
        ).containsEntry("company_name", "기존 회사")
            .containsEntry("representative_name", "기존 대표")
            .containsEntry("base_address", "기존시  기존구")
            .containsEntry("detail_address", "기존로  1")
            .containsEntry("zip_code", "01234")
            .containsEntry("region_id", fixture.oldRegionId)
    }

    private fun decide(
        fixture: Fixture,
        decisions: List<CompanyProfileProposalItemDecisionCommand>,
    ): CompanyProfileProposalDecisionTransactionOutcome =
        service().decide(fixture.accountId, fixture.companyId, fixture.proposalId, decisions)

    private fun service() =
        CompanyProfileProposalDecisionTransactionService(
            mock(CompanyAuthorizationUseCase::class.java),
            statePort,
            aggregatePort,
            capabilityPort,
            certificationPort,
            membershipPort,
            representativePort,
            basicInformationPort,
            Clock.systemUTC(),
        )

    private fun fixture(): Fixture {
        val accountId = insertAccount()
        val oldRegionId = insertRegion("기존시 기존구")
        val newRegionId = insertRegion("새특별시 새구")
        val businessNumber = randomBusinessNumber()
        val companyId = insertCompany(oldRegionId, businessNumber)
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
        insertVersion(documentId, versionId, accountId, 1)
        insertOcrJob(versionId, ocrJobId)
        insertOcrResult(versionId, ocrJobId, ocrResultId, businessNumber)
        jdbc.update(
            "UPDATE company_document_versions SET status='VERIFIED',activated_at=?,updated_at=? WHERE id=?",
            NOW.plusMinutes(2),
            NOW.plusMinutes(2),
            versionId,
        )
        jdbc.update(
            "UPDATE companies SET verification_status='VERIFIED',verified_by_document_version_id=?,verified_at=? WHERE id=?",
            versionId,
            NOW.plusMinutes(2),
            companyId,
        )
        val proposalId = insertProposal(companyId, documentId, versionId, ocrResultId)
        return Fixture(accountId, companyId, documentId, versionId, proposalId, oldRegionId, newRegionId)
    }

    private fun insertProposal(
        companyId: Long,
        documentId: UUID,
        versionId: UUID,
        ocrResultId: UUID,
    ): UUID =
        UUID.randomUUID().also { proposalId ->
            jdbc.update(
                "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_document_id," +
                    "source_document_version_id,source_ocr_result_id,status,version,detected_at,created_at,updated_at) " +
                    "VALUES (?,?,'BUSINESS_REGISTRATION_CERTIFICATE',?,?,?,'PENDING',1,?,?,?)",
                proposalId,
                companyId,
                documentId,
                versionId,
                ocrResultId,
                NOW.plusMinutes(2),
                NOW.plusMinutes(2),
                NOW.plusMinutes(2),
            )
            insertItem(proposalId, companyId, "a".repeat(64), "COMPANY_NAME", "기존 회사", "새 회사")
            insertItem(proposalId, companyId, "b".repeat(64), "REPRESENTATIVE_NAME", "기존 대표", "새 대표")
            insertItem(proposalId, companyId, "c".repeat(64), "OPENING_DATE", "2020-01-01", "2021-02-03")
            insertItem(
                proposalId,
                companyId,
                "d".repeat(64),
                "BASE_ADDRESS",
                "기존시 기존구 기존로 1",
                "새특별시 새구 새로 2",
            )
        }

    private fun insertItem(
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
            NOW.plusMinutes(2),
            NOW.plusMinutes(2),
        )
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "basic-decision-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(
        regionId: Long,
        businessNumber: String,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,opening_date,base_address," +
                    "detail_address,zip_code,region_id,verification_status,created_at,updated_at) " +
                    "VALUES ('CONTRACTOR','기존 회사',?,'기존 대표',DATE '2020-01-01','기존시  기존구','기존로  1'," +
                    "?,?,'LEGACY',?,?) RETURNING id",
                Long::class.java,
                businessNumber,
                "01234",
                regionId,
                NOW,
                NOW,
            ),
        )

    private fun insertRegion(normalizedName: String): Long {
        val regionId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO regions(code,name,full_name,depth,is_active) VALUES (?,?,?,2,TRUE) RETURNING id",
                    Long::class.java,
                    UUID.randomUUID().toString().take(12),
                    normalizedName.substringAfterLast(' '),
                    normalizedName,
                ),
            )
        jdbc.update(
            "INSERT INTO region_names(region_id,name,normalized_name,name_type) VALUES (?,?,?,'OFFICIAL_FULL_NAME')",
            regionId,
            normalizedName,
            normalizedName,
        )
        return regionId
    }

    private fun insertVersion(
        documentId: UUID,
        versionId: UUID,
        accountId: Long,
        versionNumber: Int,
        replacesVersionId: UUID? = null,
    ) {
        val quarantineKey = "quarantine/company-documents/2026/08/$documentId/$versionId"
        val managedKey = "managed/company-documents/2026/08/$documentId/$versionId"
        jdbc.update(
            """
            INSERT INTO company_document_versions
                (id,document_id,version_number,replaces_version_id,uploader_account_id,idempotency_key,status,original_filename,
                 declared_content_type,declared_size_bytes,sha256,storage_bucket,storage_key,upload_url_issued_at,
                 upload_url_expires_at,upload_session_expires_at,confirmed_content_type,confirmed_size_bytes,
                 storage_version_id,storage_encryption,storage_uploaded_at,upload_confirmed_at,quarantine_storage_bucket,
                 quarantine_storage_key,quarantine_storage_version_id,source_cleanup_pending,created_at,updated_at)
            VALUES (?,?,?,?,?,?,'OCR_SUCCEEDED','certificate.pdf','application/pdf',1024,?,'private-bucket',?,?,?,?
                    ,'application/pdf',1024,?,'AES256',?,?,'private-bucket',?,'source-version',TRUE,?,?)
            """.trimIndent(),
            versionId,
            documentId,
            versionNumber,
            replacesVersionId,
            accountId,
            UUID.randomUUID(),
            SHA256,
            managedKey,
            NOW,
            NOW.plusMinutes(10),
            NOW.plusMinutes(30),
            "managed-$versionId",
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
        businessNumber: String,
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
            VALUES (?,?,?,?,'BUSINESS_REGISTRATION_CERTIFICATE',0.9900,?,0.9900,'RAW 회사','새 회사',
                    0.9900,'BUSINESS_REGISTRATION_CERTIFICATE_OCR','새 대표',0.9900,'20210203',0.9900,
                    'RAW 주소','새특별시 새구 새로 2',0.9900,'BUSINESS_REGISTRATION_CERTIFICATE_OCR',DATE '2026-08-19',
                    0.9900,'application/pdf',1,'paddleocr','3.2.0','PP-OCRv5',1000,?,?,?,?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            businessNumber,
            OCR_DIGEST,
            NOW.plusMinutes(1),
            NOW.plusMinutes(1),
            NOW.plusMinutes(1),
        )
    }

    private fun insertOtherVerifiedVersion(fixture: Fixture): UUID =
        UUID.randomUUID().also { versionId ->
            insertVersion(fixture.documentId, versionId, fixture.accountId, 2, fixture.versionId)
            jdbc.update(
                "UPDATE company_document_versions SET status='VERIFIED',activated_at=?,updated_at=? WHERE id=?",
                NOW.plusMinutes(3),
                NOW.plusMinutes(3),
                versionId,
            )
        }

    private fun proposalItems(proposalId: UUID): List<BasicItem> =
        jdbc.query(
            "SELECT id,basic_field,version FROM company_profile_change_proposal_items WHERE proposal_id=? ORDER BY basic_field",
            { result, _ ->
                BasicItem(
                    UUID.fromString(result.getString("id")),
                    enumValueOf(result.getString("basic_field")),
                    result.getLong("version"),
                )
            },
            proposalId,
        )

    private fun itemStatuses(proposalId: UUID): Map<String, String> =
        jdbc
            .queryForList(
                "SELECT basic_field,status FROM company_profile_change_proposal_items WHERE proposal_id=?",
                proposalId,
            ).associate { row -> row["basic_field"] as String to row["status"] as String }

    private fun headerStatus(proposalId: UUID): String =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT status FROM company_profile_change_proposals WHERE id=?",
                String::class.java,
                proposalId,
            ),
        )

    private fun accept(item: BasicItem) =
        CompanyProfileProposalItemDecisionCommand(item.id, CompanyProfileProposalDecision.ACCEPT, item.version)

    private fun reject(item: BasicItem) =
        CompanyProfileProposalItemDecisionCommand(item.id, CompanyProfileProposalDecision.REJECT, item.version)

    private fun randomBusinessNumber(): String =
        UUID
            .randomUUID()
            .toString()
            .filter(Char::isDigit)
            .padEnd(10, '1')
            .take(10)

    private data class Fixture(
        val accountId: Long,
        val companyId: Long,
        val documentId: UUID,
        val versionId: UUID,
        val proposalId: UUID,
        val oldRegionId: Long,
        val newRegionId: Long,
    )

    private data class BasicItem(
        val id: UUID,
        val field: CompanyProfileBasicInformationField,
        val version: Long,
    )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-20T00:00:00Z")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val OCR_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
    }
}
