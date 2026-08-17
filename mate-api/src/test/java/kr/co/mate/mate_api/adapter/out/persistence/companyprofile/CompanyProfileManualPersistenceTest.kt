package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CreateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.DeleteCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCapabilityManualPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.UpdateCompanyCertificationManualPersistenceCommand
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualPolicy
import kr.co.mate.mate_api.domain.companyprofile.CompanyCapabilityManualValues
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyProfileManualPersistenceTest {
    @Autowired
    private lateinit var capabilityAdapter: CompanyCapabilityManualPersistenceAdapter

    @Autowired
    private lateinit var certificationAdapter: CompanyCertificationManualPersistenceAdapter

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private var companyId = 0L
    private var otherCompanyId = 0L
    private var accountId = 0L
    private val snapshotIds = mutableListOf<UUID>()

    @BeforeEach
    fun setUp() {
        accountId = insertAccount()
        companyId = insertCompany()
        otherCompanyId = insertCompany()
    }

    @AfterEach
    fun tearDown() {
        listOf(companyId, otherCompanyId).filter { it > 0L }.forEach(::deleteCompanyProfile)
        snapshotIds.forEach { snapshotId ->
            jdbc.update(
                "DELETE FROM procurement_company_capability_observations WHERE report_company_id IN (SELECT id FROM procurement_company_report_companies WHERE snapshot_id=?)",
                snapshotId,
            )
            jdbc.update(
                "DELETE FROM procurement_company_certification_observations WHERE report_company_id IN (SELECT id FROM procurement_company_report_companies WHERE snapshot_id=?)",
                snapshotId,
            )
            jdbc.update("DELETE FROM procurement_company_report_companies WHERE snapshot_id=?", snapshotId)
            jdbc.update("DELETE FROM procurement_company_report_snapshots WHERE id=?", snapshotId)
        }
        if (accountId > 0L) jdbc.update("DELETE FROM accounts WHERE id=?", accountId)
    }

    @Test
    fun `capability create no-op update delete reactivation은 stable ID와 반개구간 history를 보존한다`() {
        val created =
            tx {
                capabilityAdapter.create(
                    createCapability("토ㆍ공사", "100", null, NOW, representativeLicense = true),
                )
            }
        val replayed =
            tx {
                capabilityAdapter.update(
                    updateCapability(
                        created.assessmentId,
                        "100",
                        null,
                        1L,
                        NOW.plusMinutes(1),
                        representativeLicense = true,
                    ),
                )
            }
        val updated =
            tx {
                capabilityAdapter.update(
                    updateCapability(
                        created.assessmentId,
                        MAX_AMOUNT,
                        2026,
                        1L,
                        NOW.plusMinutes(2),
                        representativeLicense = false,
                    ),
                )
            }
        tx {
            capabilityAdapter.delete(
                DeleteCompanyCapabilityManualPersistenceCommand(companyId, accountId, created.assessmentId, NOW.plusMinutes(3)),
            )
        }
        val removedCurrent =
            jdbc.queryForMap(
                "SELECT is_active,representative_license FROM company_construction_capability_entries WHERE id=?",
                created.assessmentId,
            )
        val reactivated = tx { capabilityAdapter.create(createCapability("토공사", "0", 2025, NOW.plusMinutes(4))) }

        assertThat(replayed.version).isEqualTo(1L)
        assertThat(replayed.confirmedAt).isEqualTo(NOW)
        assertThat(replayed.representativeLicense).isTrue()
        assertThat(updated.version).isEqualTo(2L)
        assertThat(updated.representativeLicense).isFalse()
        assertThat(removedCurrent["is_active"]).isEqualTo(false)
        assertThat(removedCurrent["representative_license"]).isEqualTo(false)
        assertThat(reactivated.assessmentId).isEqualTo(created.assessmentId)
        assertThat(reactivated.version).isEqualTo(4L)
        assertThat(reactivated.assessmentSubjectName).isEqualTo("토ㆍ공사")
        assertThat(reactivated.amountKrw).isEqualByComparingTo(BigDecimal.ZERO)
        assertThat(reactivated.representativeLicense).isNull()

        val current = jdbc.queryForMap("SELECT * FROM company_construction_capability_entries WHERE id=?", created.assessmentId)
        assertThat(current["version"]).isEqualTo(4L)
        assertThat(current["is_active"]).isEqualTo(true)
        assertThat(current["assessment_subject_name"]).isEqualTo("토ㆍ공사")
        assertThat(current["representative_license"]).isNull()
        assertThat(current["source_snapshot_id"]).isNull()
        val histories =
            jdbc.queryForList(
                "SELECT action,resulting_version,valid_from,valid_to,before_amount_krw,after_amount_krw,before_representative_license,after_representative_license FROM company_construction_capability_entry_history WHERE capability_entry_id=? ORDER BY resulting_version",
                created.assessmentId,
            )
        assertThat(histories.map { it["action"] }).containsExactly("ADD", "UPDATE", "REMOVE", "ADD")
        assertThat(histories.map { it["resulting_version"] }).containsExactly(1L, 2L, 3L, 4L)
        assertThat(histories.take(3)).allMatch { it["valid_to"] != null }
        assertThat(histories.last()["valid_to"]).isNull()
        assertThat(histories[2]["before_amount_krw"].toString()).isEqualTo(MAX_AMOUNT)
        assertThat(histories[2]["after_amount_krw"]).isNull()
        assertThat(histories.map { it["before_representative_license"] }).containsExactly(null, true, false, null)
        assertThat(histories.map { it["after_representative_license"] }).containsExactly(true, false, null, null)
    }

    @Test
    fun `capability create false와 explicit null은 current와 ADD history after에 저장한다`() {
        listOf("대표면허없음" to false, "대표면허미확인" to null).forEach { (subject, representativeLicense) ->
            val created =
                tx {
                    capabilityAdapter.create(
                        createCapability(subject, "100", 2025, NOW, representativeLicense),
                    )
                }

            assertThat(created.representativeLicense).isEqualTo(representativeLicense)
            val current =
                jdbc.queryForMap(
                    "SELECT representative_license FROM company_construction_capability_entries WHERE id=?",
                    created.assessmentId,
                )
            assertThat(current["representative_license"]).isEqualTo(representativeLicense)
            val history =
                jdbc.queryForMap(
                    "SELECT before_representative_license,after_representative_license FROM company_construction_capability_entry_history WHERE capability_entry_id=?",
                    created.assessmentId,
                )
            assertThat(history["before_representative_license"]).isNull()
            assertThat(history["after_representative_license"]).isEqualTo(representativeLicense)
        }
    }

    @Test
    fun `capability representativeLicense만 변경해도 current와 UPDATE history가 새 version을 기록한다`() {
        val created =
            tx {
                capabilityAdapter.create(
                    createCapability("대표면허단독수정", "100", 2025, NOW, representativeLicense = true),
                )
            }

        val updated =
            tx {
                capabilityAdapter.update(
                    updateCapability(
                        created.assessmentId,
                        "100",
                        2025,
                        1L,
                        NOW.plusMinutes(1),
                        representativeLicense = false,
                    ),
                )
            }

        assertThat(updated.version).isEqualTo(2L)
        assertThat(updated.representativeLicense).isFalse()
        val current =
            jdbc.queryForMap(
                "SELECT amount_krw,assessment_year,representative_license,version FROM company_construction_capability_entries WHERE id=?",
                created.assessmentId,
            )
        assertThat(current["amount_krw"].toString()).isEqualTo("100")
        assertThat(current["assessment_year"]).isEqualTo(2025)
        assertThat(current["representative_license"]).isEqualTo(false)
        assertThat(current["version"]).isEqualTo(2L)
        val histories =
            jdbc.queryForList(
                "SELECT action,before_representative_license,after_representative_license FROM company_construction_capability_entry_history WHERE capability_entry_id=? ORDER BY resulting_version",
                created.assessmentId,
            )
        assertThat(histories.map { it["action"] }).containsExactly("ADD", "UPDATE")
        assertThat(histories.map { it["before_representative_license"] }).containsExactly(null, true)
        assertThat(histories.map { it["after_representative_license"] }).containsExactly(true, false)
    }

    @Test
    fun `external capability same value는 manual ownership으로 material 전환하고 기존 provenance를 보존한다`() {
        val source = insertExternalSource(includeCapability = true, includeCertification = false)
        val entryId = insertExternalCapability(source)

        val result =
            tx {
                capabilityAdapter.update(
                    updateCapability(entryId, "100", 2025, 1L, NOW.plusDays(1), representativeLicense = true),
                )
            }

        assertThat(result.version).isEqualTo(2L)
        assertThat(result.representativeLicense).isTrue()
        val current = jdbc.queryForMap("SELECT * FROM company_construction_capability_entries WHERE id=?", entryId)
        assertThat(current["value_source"]).isEqualTo("ADMIN_MANUAL")
        assertThat(current["source_snapshot_id"]).isNull()
        assertThat(count("company_construction_capability_provenances", "capability_entry_id", entryId)).isEqualTo(1L)
        val histories =
            jdbc.queryForList(
                "SELECT value_source,valid_to FROM company_construction_capability_entry_history WHERE capability_entry_id=? ORDER BY resulting_version",
                entryId,
            )
        assertThat(histories.map { it["value_source"] }).containsExactly("AUTO_INITIAL", "ADMIN_MANUAL")
        assertThat(histories.first()["valid_to"]).isNotNull()
    }

    @Test
    fun `capability duplicate stale version cross-company와 두 번째 delete는 축약 오류다`() {
        val created = tx { capabilityAdapter.create(createCapability("토공사", "100", 2025, NOW)) }

        assertError(CompanyProfileManualErrorCode.CAPABILITY_DUPLICATE) {
            tx { capabilityAdapter.create(createCapability("토ㆍ공사", "200", 2026, NOW.plusMinutes(1))) }
        }
        assertError(CompanyProfileManualErrorCode.CAPABILITY_VERSION_CONFLICT) {
            tx { capabilityAdapter.update(updateCapability(created.assessmentId, "200", 2026, 9L, NOW.plusMinutes(1))) }
        }
        assertError(CompanyProfileManualErrorCode.CAPABILITY_VERSION_CONFLICT) {
            tx { capabilityAdapter.update(updateCapability(created.assessmentId, "200", 2026, 0L, NOW.plusMinutes(1))) }
        }
        assertError(CompanyProfileManualErrorCode.CAPABILITY_NOT_FOUND) {
            tx {
                capabilityAdapter.update(
                    updateCapability(created.assessmentId, "200", 2026, 1L, NOW.plusMinutes(1)).copy(companyId = otherCompanyId),
                )
            }
        }
        tx {
            capabilityAdapter.delete(
                DeleteCompanyCapabilityManualPersistenceCommand(companyId, accountId, created.assessmentId, NOW.plusMinutes(2)),
            )
        }
        assertError(CompanyProfileManualErrorCode.CAPABILITY_NOT_FOUND) {
            tx {
                capabilityAdapter.delete(
                    DeleteCompanyCapabilityManualPersistenceCommand(companyId, accountId, created.assessmentId, NOW.plusMinutes(3)),
                )
            }
        }
    }

    @Test
    fun `certification create no-op update inactive reactivation은 stable ID version과 REMOVE close ADD open을 보존한다`() {
        val type = ProcurementCompanyCertificationType.WOMEN_OWNED
        val created = tx { certificationAdapter.update(certification(type, CompanyProfileCertificationStatus.YES, 0L, NOW)) }
        assertError(CompanyProfileManualErrorCode.CERTIFICATION_VERSION_CONFLICT) {
            tx { certificationAdapter.update(certification(type, CompanyProfileCertificationStatus.NO, 0L, NOW.plusSeconds(1))) }
        }
        val replayed =
            tx { certificationAdapter.update(certification(type, CompanyProfileCertificationStatus.YES, 1L, NOW.plusMinutes(1))) }
        val updated = tx { certificationAdapter.update(certification(type, CompanyProfileCertificationStatus.NO, 1L, NOW.plusMinutes(2))) }
        val id = certificationId(type)
        insertCertificationRemove(id, type, updated.version, NOW.plusMinutes(3))
        assertError(CompanyProfileManualErrorCode.CERTIFICATION_VERSION_CONFLICT) {
            tx { certificationAdapter.update(certification(type, CompanyProfileCertificationStatus.UNKNOWN, 3L, NOW.plusSeconds(181))) }
        }
        val reactivated =
            tx { certificationAdapter.update(certification(type, CompanyProfileCertificationStatus.UNKNOWN, 0L, NOW.plusMinutes(4))) }

        assertThat(created.version).isEqualTo(1L)
        assertThat(replayed.version).isEqualTo(1L)
        assertThat(replayed.confirmedAt).isEqualTo(NOW)
        assertThat(updated.version).isEqualTo(2L)
        assertThat(reactivated.version).isEqualTo(4L)
        assertThat(certificationId(type)).isEqualTo(id)
        val histories =
            jdbc.queryForList(
                "SELECT action,resulting_version,valid_to FROM company_public_certification_value_history WHERE certification_value_id=? ORDER BY resulting_version",
                id,
            )
        assertThat(histories.map { it["action"] }).containsExactly("ADD", "UPDATE", "REMOVE", "ADD")
        assertThat(histories.take(3)).allMatch { it["valid_to"] != null }
        assertThat(histories.last()["valid_to"]).isNull()
    }

    @Test
    fun `external certification same 상태는 manual ownership 전환 후에도 provenance를 보존한다`() {
        val source = insertExternalSource(includeCapability = false, includeCertification = true)
        val valueId = insertExternalCertification(source)

        val result =
            tx {
                certificationAdapter.update(
                    certification(
                        ProcurementCompanyCertificationType.DISABLED_OWNED,
                        CompanyProfileCertificationStatus.YES,
                        1L,
                        NOW.plusDays(1),
                    ),
                )
            }

        assertThat(result.version).isEqualTo(2L)
        assertThat(count("company_public_certification_provenances", "certification_value_id", valueId)).isEqualTo(1L)
        val current = jdbc.queryForMap("SELECT * FROM company_public_certification_values WHERE id=?", valueId)
        assertThat(current["value_source"]).isEqualTo("ADMIN_MANUAL")
        assertThat(current["source_observation_id"]).isNull()
    }

    @Test
    fun `동시 capability create race는 stable row와 ADD history를 한 건만 만든다`() {
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val futures =
            (1..2).map {
                executor.submit<String> {
                    start.await()
                    try {
                        tx { capabilityAdapter.create(createCapability("동시토공사", "100", 2025, NOW)) }
                        "CREATED"
                    } catch (exception: MateException) {
                        exception.errorCode.code
                    }
                }
            }
        start.countDown()
        val outcomes = futures.map { it.get() }
        executor.shutdownNow()

        assertThat(outcomes).containsExactlyInAnyOrder("CREATED", CompanyProfileManualErrorCode.CAPABILITY_DUPLICATE.code)
        val entryId =
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM company_construction_capability_entries WHERE company_id=?",
                    UUID::class.java,
                    companyId,
                ),
            )
        assertThat(count("company_construction_capability_entries", "company_id", companyId)).isEqualTo(1L)
        assertThat(count("company_construction_capability_entry_history", "capability_entry_id", entryId)).isEqualTo(1L)
    }

    @Test
    fun `동시 capability PATCH는 exact expected version의 한 요청만 material update한다`() {
        val created = tx { capabilityAdapter.create(createCapability("동시수정공사", "100", 2025, NOW)) }
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val futures =
            listOf("200", "300").map { amount ->
                executor.submit<String> {
                    start.await()
                    try {
                        tx {
                            capabilityAdapter.update(
                                updateCapability(created.assessmentId, amount, 2026, 1L, NOW.plusMinutes(1)),
                            )
                        }
                        "UPDATED"
                    } catch (exception: MateException) {
                        exception.errorCode.code
                    }
                }
            }
        start.countDown()
        val outcomes = futures.map { it.get() }
        executor.shutdownNow()

        assertThat(outcomes).containsExactlyInAnyOrder("UPDATED", CompanyProfileManualErrorCode.CAPABILITY_VERSION_CONFLICT.code)
        assertThat(count("company_construction_capability_entry_history", "capability_entry_id", created.assessmentId)).isEqualTo(2L)
        assertThat(
            jdbc.queryForObject(
                "SELECT version FROM company_construction_capability_entries WHERE id=?",
                Long::class.java,
                created.assessmentId,
            ),
        ).isEqualTo(2L)
    }

    private fun createCapability(
        subject: String,
        amount: String,
        year: Int?,
        now: OffsetDateTime,
        representativeLicense: Boolean? = null,
    ) = CreateCompanyCapabilityManualPersistenceCommand(
        companyId,
        accountId,
        industryId(),
        CompanyCapabilityManualPolicy.validateCreate(subject, BigDecimal(amount), year, representativeLicense, 2026),
        now,
    )

    private fun updateCapability(
        id: UUID,
        amount: String,
        year: Int?,
        version: Long,
        now: OffsetDateTime,
        representativeLicense: Boolean? = null,
    ) = UpdateCompanyCapabilityManualPersistenceCommand(
        companyId,
        accountId,
        id,
        CompanyCapabilityManualValues(BigDecimal(amount), year, representativeLicense),
        version,
        now,
    )

    private fun certification(
        type: ProcurementCompanyCertificationType,
        status: CompanyProfileCertificationStatus,
        version: Long,
        now: OffsetDateTime,
    ) = UpdateCompanyCertificationManualPersistenceCommand(companyId, accountId, type, status, version, now)

    private fun insertCertificationRemove(
        id: UUID,
        type: ProcurementCompanyCertificationType,
        currentVersion: Long,
        now: OffsetDateTime,
    ) {
        tx {
            jdbc.update(
                "UPDATE company_public_certification_value_history SET valid_to=? WHERE certification_value_id=? AND valid_to IS NULL",
                now,
                id,
            )
            jdbc.update(
                "UPDATE company_public_certification_values SET version=?,is_active=FALSE,value_source='ADMIN_MANUAL',source_snapshot_id=NULL,source_observation_id=NULL,source_snapshot_date=NULL,confirmed_by_account_id=?,confirmed_at=?,deactivated_at=?,updated_at=? WHERE id=?",
                currentVersion + 1,
                accountId,
                now,
                now,
                now,
                id,
            )
            jdbc.update(
                "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,before_status,resulting_version,value_source,confirmed_by_account_id,valid_from,created_at) VALUES (?,?,?,'REMOVE','NO',?,'ADMIN_MANUAL',?,?,?)",
                id,
                companyId,
                type.name,
                currentVersion + 1,
                accountId,
                now,
                now,
            )
        }
    }

    private fun insertExternalSource(
        includeCapability: Boolean,
        includeCertification: Boolean,
    ): ExternalSource {
        val snapshotId = UUID.randomUUID().also(snapshotIds::add)
        jdbc.update(
            "INSERT INTO procurement_company_report_snapshots(id,source,report_name,snapshot_date,original_filename,content_sha256,status,total_row_count,success_row_count,failure_row_count,duplicate_row_count,company_count,uploaded_at,processing_started_at,processed_at,created_at,updated_at) VALUES (?,'G2B_REPORT',?,?,?,?,'PROCESSED',1,1,0,0,1,?,?,?,?,?)",
            snapshotId,
            "manual-${UUID.randomUUID()}",
            NOW.toLocalDate(),
            "synthetic.tsv",
            "a".repeat(64),
            NOW,
            NOW,
            NOW,
            NOW,
            NOW,
        )
        val reportCompanyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO procurement_company_report_companies(snapshot_id,business_number,created_at) SELECT ?,business_number,? FROM companies WHERE id=? RETURNING id",
                    Long::class.java,
                    snapshotId,
                    NOW,
                    companyId,
                ),
            )
        val capabilityObservationId =
            if (includeCapability) {
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO procurement_company_capability_observations(report_company_id,source_row_number,row_fingerprint,raw_industry_name,normalized_source_name,raw_amount_text,amount_krw,raw_representative_license,representative_license,mapping_status,target_industry_id,created_at) VALUES (?,1,?,'토공사','토공사','100',100,'Y',TRUE,'CURRENT_NAME',?,?) RETURNING id",
                        Long::class.java,
                        reportCompanyId,
                        "b".repeat(64),
                        industryId(),
                        NOW,
                    ),
                )
            } else {
                null
            }
        val certificationObservationId =
            if (includeCertification) {
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO procurement_company_certification_observations(report_company_id,source_row_number,certification_type,raw_value,normalized_status,created_at) VALUES (?,1,'DISABLED_OWNED','Y','YES',?) RETURNING id",
                        Long::class.java,
                        reportCompanyId,
                        NOW,
                    ),
                )
            } else {
                null
            }
        return ExternalSource(snapshotId, capabilityObservationId, certificationObservationId)
    }

    private fun insertExternalCapability(source: ExternalSource): UUID {
        val id = UUID.randomUUID()
        val observationId = requireNotNull(source.capabilityObservationId)
        jdbc.update(
            "INSERT INTO company_construction_capability_entries(id,company_id,display_industry_id,normalized_source_name,assessment_subject_name,amount_krw,assessment_year,representative_license,source_snapshot_date,value_source,source_snapshot_id,source_observation_id,version,is_active,confirmed_at,created_at,updated_at) VALUES (?,?,?,'토공사','토공사',100,2025,TRUE,?,'AUTO_INITIAL',?,?,1,TRUE,?,?,?)",
            id,
            companyId,
            industryId(),
            NOW.toLocalDate(),
            source.snapshotId,
            observationId,
            NOW,
            NOW,
            NOW,
        )
        val historyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_construction_capability_entry_history(capability_entry_id,company_id,display_industry_id,normalized_source_name,action,after_amount_krw,after_representative_license,after_assessment_year,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,?,'토공사','ADD',100,TRUE,2025,1,'AUTO_INITIAL',?,?,?,?) RETURNING id",
                    Long::class.java,
                    id,
                    companyId,
                    industryId(),
                    source.snapshotId,
                    observationId,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "INSERT INTO company_construction_capability_provenances(capability_entry_id,capability_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            id,
            historyId,
            source.snapshotId,
            observationId,
            NOW,
            NOW,
        )
        return id
    }

    private fun insertExternalCertification(source: ExternalSource): UUID {
        val id = UUID.randomUUID()
        val observationId = requireNotNull(source.certificationObservationId)
        jdbc.update(
            "INSERT INTO company_public_certification_values(id,company_id,certification_type,certification_status,value_source,source_snapshot_id,source_observation_id,source_snapshot_date,version,is_active,confirmed_at,created_at,updated_at) VALUES (?,?,'DISABLED_OWNED','YES','AUTO_INITIAL',?,?,?,1,TRUE,?,?,?)",
            id,
            companyId,
            source.snapshotId,
            observationId,
            NOW.toLocalDate(),
            NOW,
            NOW,
            NOW,
        )
        val historyId =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_public_certification_value_history(certification_value_id,company_id,certification_type,action,after_status,resulting_version,value_source,source_snapshot_id,source_observation_id,valid_from,created_at) VALUES (?,?,'DISABLED_OWNED','ADD','YES',1,'AUTO_INITIAL',?,?,?,?) RETURNING id",
                    Long::class.java,
                    id,
                    companyId,
                    source.snapshotId,
                    observationId,
                    NOW,
                    NOW,
                ),
            )
        jdbc.update(
            "INSERT INTO company_public_certification_provenances(certification_value_id,certification_history_id,source_snapshot_id,source_observation_id,observed_at,created_at) VALUES (?,?,?,?,?,?)",
            id,
            historyId,
            source.snapshotId,
            observationId,
            NOW,
            NOW,
        )
        return id
    }

    private fun deleteCompanyProfile(targetCompanyId: Long) {
        jdbc.update(
            "DELETE FROM company_construction_capability_provenances WHERE capability_entry_id IN (SELECT id FROM company_construction_capability_entries WHERE company_id=?)",
            targetCompanyId,
        )
        jdbc.update("DELETE FROM company_construction_capability_entry_history WHERE company_id=?", targetCompanyId)
        jdbc.update("DELETE FROM company_construction_capability_entries WHERE company_id=?", targetCompanyId)
        jdbc.update(
            "DELETE FROM company_public_certification_provenances WHERE certification_value_id IN (SELECT id FROM company_public_certification_values WHERE company_id=?)",
            targetCompanyId,
        )
        jdbc.update("DELETE FROM company_public_certification_value_history WHERE company_id=?", targetCompanyId)
        jdbc.update("DELETE FROM company_public_certification_values WHERE company_id=?", targetCompanyId)
        jdbc.update("DELETE FROM companies WHERE id=?", targetCompanyId)
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts(email,password_hash,status) VALUES (?,'encoded','ACTIVE') RETURNING id",
                Long::class.java,
                "manual-${UUID.randomUUID()}@example.com",
            ),
        )

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status) VALUES ('CONSTRUCTION','manual',?,'representative','LEGACY') RETURNING id",
                Long::class.java,
                nextBusinessNumber(),
            ),
        )

    private fun industryId(): Long = requireNotNull(jdbc.queryForObject("SELECT id FROM industries WHERE code='4989'", Long::class.java))

    private fun certificationId(type: ProcurementCompanyCertificationType): UUID =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT id FROM company_public_certification_values WHERE company_id=? AND certification_type=?",
                UUID::class.java,
                companyId,
                type.name,
            ),
        )

    private fun count(
        table: String,
        column: String,
        value: Any,
    ): Long = requireNotNull(jdbc.queryForObject("SELECT count(*) FROM $table WHERE $column=?", Long::class.java, value))

    private fun assertError(
        expected: CompanyProfileManualErrorCode,
        block: () -> Unit,
    ) {
        val error = assertThrows<MateException>(block)
        assertThat(error.errorCode).isEqualTo(expected)
    }

    private fun <T> tx(block: () -> T): T = requireNotNull(transactionTemplate.execute { block() })

    private fun nextBusinessNumber(): String = (businessSequence++).toString().padStart(10, '0').takeLast(10)

    private data class ExternalSource(
        val snapshotId: UUID,
        val capabilityObservationId: Long?,
        val certificationObservationId: Long?,
    )

    private companion object {
        const val MAX_AMOUNT = "99999999999999999999"
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
        var businessSequence = 8_700_000_000L
    }
}
