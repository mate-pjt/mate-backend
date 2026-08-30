package kr.co.mate.mate_api.adapter.out.persistence.businessverification

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessRegistrationVerificationPersistencePort
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationCompletionOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationEnqueueOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobClaim
import kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationManualRetryOutcome
import kr.co.mate.mate_api.application.port.out.businessverification.ClaimBusinessVerificationJobCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteAcceptedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CompleteRejectedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.CreateManualBusinessVerificationRetryCommand
import kr.co.mate.mate_api.application.port.out.businessverification.EnqueueInitialBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.FailExhaustedBusinessVerificationLeaseCommand
import kr.co.mate.mate_api.application.port.out.businessverification.RecoverOrphanedBusinessVerificationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.ScheduleBusinessVerificationRetryCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentProcessingPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.FindCompanyDocumentProcessingCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegistrationProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistration.FindOwnedCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationRejectionReason
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationResultDigest
import kr.co.mate.mate_api.domain.businessverification.NaraCompanyLookupStatus
import kr.co.mate.mate_api.domain.businessverification.NaraCompanyProposal
import kr.co.mate.mate_api.domain.businessverification.NaraIndustryCandidate
import kr.co.mate.mate_api.domain.businessverification.NtsBusinessStatusEvidence
import kr.co.mate.mate_api.domain.businessverification.NtsValidationEvidence
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationProposalReadState
import kr.co.mate.mate_api.support.companymembership.insertCompanyMembershipFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BusinessRegistrationVerificationPersistenceAdapterTest {
    @Autowired
    private lateinit var port: BusinessRegistrationVerificationPersistencePort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var processingPort: CompanyDocumentProcessingPersistencePort

    @Autowired
    private lateinit var proposalQueryPort: CompanyRegistrationProposalQueryPort

    private lateinit var fixture: VerificationFixture

    @BeforeEach
    fun setUp() {
        cleanupOwnedGraph()
        fixture = insertOcrSucceededFixture()
    }

    @AfterEach
    fun tearDown() {
        cleanupOwnedGraph()
    }

    @Test
    fun `OCR 성공 결과는 최초 검증 job 한 건과 VERIFICATION_PENDING으로 전이한다`() {
        val first = enqueueInitial()
        val duplicate = enqueueInitial()

        assertThat(first).isEqualTo(BusinessVerificationEnqueueOutcome.APPLIED)
        assertThat(duplicate).isEqualTo(BusinessVerificationEnqueueOutcome.ALREADY_ENQUEUED)
        assertThat(versionStatus()).isEqualTo("VERIFICATION_PENDING")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM business_registration_verification_jobs WHERE ocr_result_id = ?",
                Long::class.java,
                fixture.ocrResultId,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `OCR 성공 뒤 최초 job이 없는 crash gap은 복구 claim으로 닫는다`() {
        val outcome =
            port.recoverNextOrphanedOcrSuccess(
                RecoverOrphanedBusinessVerificationCommand(VERIFICATION_JOB_ID),
            )

        assertThat(outcome).isEqualTo(BusinessVerificationEnqueueOutcome.APPLIED)
        assertThat(versionStatus()).isEqualTo("VERIFICATION_PENDING")
    }

    @Test
    fun `이미 최초 job이 있으면 crash gap 복구는 중복 job을 만들지 않는다`() {
        assertThat(enqueueInitial()).isEqualTo(BusinessVerificationEnqueueOutcome.APPLIED)

        val outcome =
            port.recoverNextOrphanedOcrSuccess(
                RecoverOrphanedBusinessVerificationCommand(UUID.randomUUID()),
            )

        assertThat(outcome).isEqualTo(BusinessVerificationEnqueueOutcome.REJECTED)
    }

    @Test
    fun `사라진 네 번째 worker의 만료 lease는 terminal 실패로 한 번만 회수한다`() {
        assertThat(enqueueInitial()).isEqualTo(BusinessVerificationEnqueueOutcome.APPLIED)
        jdbcTemplate.update(
            """
            UPDATE business_registration_verification_jobs
            SET status = 'PROCESSING', attempt_count = 4, next_attempt_at = NULL,
                lease_owner = ?, lease_until = created_at + INTERVAL '1 millisecond',
                last_attempt_started_at = created_at, updated_at = created_at
            WHERE id = ?
            """.trimIndent(),
            LEASE_OWNER,
            VERIFICATION_JOB_ID,
        )

        assertThat(port.failNextExhaustedLease(FailExhaustedBusinessVerificationLeaseCommand())).isTrue()
        assertThat(versionStatus()).isEqualTo("VERIFICATION_FAILED")
        assertThat(port.failNextExhaustedLease(FailExhaustedBusinessVerificationLeaseCommand())).isFalse()
    }

    @Test
    fun `동시 최초 enqueue는 한 job과 ALREADY_ENQUEUED로 수렴한다`() {
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val outcomes =
                listOf(VERIFICATION_JOB_ID, UUID.randomUUID()).map { jobId ->
                    executor.submit<BusinessVerificationEnqueueOutcome> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        enqueueInitial(jobId)
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()

            assertThat(outcomes.map { it.get(20, TimeUnit.SECONDS) })
                .containsExactlyInAnyOrder(
                    BusinessVerificationEnqueueOutcome.APPLIED,
                    BusinessVerificationEnqueueOutcome.ALREADY_ENQUEUED,
                )
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `동일 due job의 동시 claim은 한 worker만 획득한다`() {
        assertThat(enqueueInitial()).isEqualTo(BusinessVerificationEnqueueOutcome.APPLIED)
        val owners = listOf(UUID.randomUUID(), UUID.randomUUID())
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val claims =
                owners.map { owner ->
                    executor.submit<BusinessVerificationJobClaim?> {
                        ready.countDown()
                        check(start.await(10, TimeUnit.SECONDS))
                        port.claimNext(ClaimBusinessVerificationJobCommand(owner, Duration.ofMinutes(1)))
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()

            val acquired = claims.map { it.get(20, TimeUnit.SECONDS) }.filterNotNull()
            assertThat(acquired).hasSize(1)
            assertThat(acquired.single().attemptCount).isEqualTo(1)
            assertThat(acquired.single().leaseOwner).isIn(owners)
        } finally {
            start.countDown()
            executor.shutdownNow()
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
        }
    }

    @Test
    fun `만료 lease reclaim은 이전 실행을 fencing하고 terminal digest를 멱등 적용한다`() {
        assertThat(enqueueInitial()).isEqualTo(BusinessVerificationEnqueueOutcome.APPLIED)
        val firstClaim =
            requireNotNull(
                port.claimNext(ClaimBusinessVerificationJobCommand(LEASE_OWNER, Duration.ofMinutes(1))),
            )
        jdbcTemplate.update(
            """
            UPDATE business_registration_verification_jobs
            SET last_attempt_started_at = created_at,
                lease_until = created_at + INTERVAL '1 microsecond',
                updated_at = created_at
            WHERE id = ?
            """.trimIndent(),
            firstClaim.identity.jobId,
        )
        val newOwner = UUID.randomUUID()
        val reclaimed =
            requireNotNull(
                port.claimNext(ClaimBusinessVerificationJobCommand(newOwner, Duration.ofMinutes(1))),
            )

        assertThat(reclaimed.attemptCount).isEqualTo(firstClaim.attemptCount + 1)
        assertThat(reclaimed.leaseOwner).isEqualTo(newOwner)
        assertThat(
            port.completeAccepted(
                acceptedCommand(
                    claim = firstClaim,
                    leaseOwner = LEASE_OWNER,
                    resultId = UUID.randomUUID(),
                    resultDigest = "b".repeat(64),
                ),
            ),
        ).isEqualTo(BusinessVerificationCompletionOutcome.REJECTED)
        assertThat(
            port.scheduleRetry(
                ScheduleBusinessVerificationRetryCommand(
                    identity = firstClaim.identity,
                    leaseOwner = LEASE_OWNER,
                    attemptCount = firstClaim.attemptCount,
                    failureCategory = BusinessVerificationFailureCategory.NTS_UNAVAILABLE,
                ),
            ),
        ).isFalse()
        val activeLease =
            jdbcTemplate.queryForMap(
                """
                SELECT status, attempt_count, lease_owner
                FROM business_registration_verification_jobs
                WHERE id = ?
                """.trimIndent(),
                reclaimed.identity.jobId,
            )
        assertThat(activeLease["status"]).isEqualTo("PROCESSING")
        assertThat((activeLease["attempt_count"] as Number).toInt()).isEqualTo(reclaimed.attemptCount)
        assertThat(activeLease["lease_owner"]).isEqualTo(newOwner)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT lease_until FROM business_registration_verification_jobs WHERE id = ?",
                OffsetDateTime::class.java,
                reclaimed.identity.jobId,
            ),
        ).isEqualTo(reclaimed.leaseUntil)

        assertThat(
            port.completeAccepted(
                acceptedCommand(reclaimed, resultId = RESULT_ID, resultDigest = RESULT_DIGEST),
            ),
        ).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)
        assertThat(
            port.completeAccepted(
                acceptedCommand(reclaimed, resultId = UUID.randomUUID(), resultDigest = RESULT_DIGEST),
            ),
        ).isEqualTo(BusinessVerificationCompletionOutcome.ALREADY_APPLIED)
        assertThat(
            port.completeAccepted(
                acceptedCommand(reclaimed, resultId = UUID.randomUUID(), resultDigest = "f".repeat(64)),
            ),
        ).isEqualTo(BusinessVerificationCompletionOutcome.REJECTED)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM business_registration_verification_results WHERE verification_job_id = ?",
                Long::class.java,
                reclaimed.identity.jobId,
            ),
        ).isEqualTo(1L)
    }

    @Test
    fun `빈 나라장터 업종명은 active master 이름으로 보강하고 대표 업종을 주력으로 선택한다`() {
        val masterIndustryId = insertIndustry(FIRST_INDUSTRY_CODE, "금속·창호·지붕·건축물조립공사업", true)
        insertIndustry(REPRESENTATIVE_INDUSTRY_CODE, "기타 공사업", true)
        enqueueInitial()
        val claim =
            requireNotNull(
                port.claimNext(
                    ClaimBusinessVerificationJobCommand(LEASE_OWNER, Duration.ofMinutes(1)),
                ),
            )
        val executionStartedAt = claim.leaseUntil.minusMinutes(1)
        val result =
            port.completeAccepted(
                CompleteAcceptedBusinessVerificationCommand(
                    identity = claim.identity,
                    leaseOwner = LEASE_OWNER,
                    attemptCount = claim.attemptCount,
                    resultId = RESULT_ID,
                    ntsValidation = NtsValidationEvidence("01", executionStartedAt.plusSeconds(1)),
                    ntsBusinessStatus = NtsBusinessStatusEvidence("01", executionStartedAt.plusSeconds(2)),
                    naraProposal =
                        NaraCompanyProposal(
                            lookupStatus = NaraCompanyLookupStatus.REGISTERED,
                            checkedAt = executionStartedAt.plusSeconds(3),
                            companyName = "(주)테스트건설",
                            representativeName = "테스트대표",
                            baseAddress = "서울특별시 테스트구",
                            detailAddress = "상세주소",
                            telephoneNumber = "02-0000-0000",
                            industries =
                                listOf(
                                    NaraIndustryCandidate(1, FIRST_INDUSTRY_CODE, "", true),
                                    NaraIndustryCandidate(2, REPRESENTATIVE_INDUSTRY_CODE, "기타 공사업", false),
                                ),
                        ),
                    resultDigest = BusinessVerificationResultDigest(RESULT_DIGEST),
                    completedAt = executionStartedAt.plusSeconds(4),
                ),
            )

        assertThat(result).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)
        assertThat(versionStatus()).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
        val proposal =
            jdbcTemplate.queryForMap(
                """
                SELECT nts_authenticity_code, nts_business_status_code, proposed_base_address,
                       primary_industry_id, primary_resolved_industry_name
                FROM business_registration_verification_results
                WHERE id = ?
                """.trimIndent(),
                RESULT_ID,
            )
        assertThat(proposal["nts_authenticity_code"]).isEqualTo("01")
        assertThat(proposal["nts_business_status_code"]).isEqualTo("01")
        assertThat(proposal["proposed_base_address"]).isEqualTo("서울특별시 테스트구")
        assertThat(proposal["primary_industry_id"]).isEqualTo(masterIndustryId)
        assertThat(proposal["primary_resolved_industry_name"]).isEqualTo("금속·창호·지붕·건축물조립공사업")
        val polling =
            requireNotNull(
                processingPort.findCurrentProcessing(
                    FindCompanyDocumentProcessingCommand(fixture.accountId, fixture.documentId),
                ),
            )
        assertThat(polling.proposalId).isEqualTo(RESULT_ID)
        assertThat(polling.extractedFields?.businessNumber).isEqualTo("1234567891")
        assertThat(polling.retryExpiresAt).isNull()
        assertThat(
            jdbcTemplate.queryForObject(
                """
                SELECT resolved_industry_name
                FROM business_registration_verification_industry_matches
                WHERE verification_result_id = ? AND nara_industry_code = ?
                """.trimIndent(),
                String::class.java,
                RESULT_ID,
                FIRST_INDUSTRY_CODE,
            ),
        ).isEqualTo("금속·창호·지붕·건축물조립공사업")
    }

    @Test
    fun `owner 조회는 전체 후보를 조인하지 않고 대표 우선 주력 업종 한 건만 반환한다`() {
        insertIndustry(FIRST_INDUSTRY_CODE, "앞 순서 비대표 업종", true)
        val representativeIndustryId = insertIndustry(REPRESENTATIVE_INDUSTRY_CODE, "뒤 순서 대표 업종", true)
        completeAccepted(
            NaraCompanyProposal(
                lookupStatus = NaraCompanyLookupStatus.REGISTERED,
                checkedAt = OCR_COMPLETED_AT.plusSeconds(10),
                companyName = "(주)테스트건설",
                representativeName = "테스트대표",
                baseAddress = "서울특별시 테스트구",
                detailAddress = "상세주소",
                telephoneNumber = "02-0000-0000",
                industries =
                    listOf(
                        NaraIndustryCandidate(1, FIRST_INDUSTRY_CODE, "앞 순서 비대표 업종", false),
                        NaraIndustryCandidate(2, REPRESENTATIVE_INDUSTRY_CODE, "뒤 순서 대표 업종", true),
                    ),
            ),
        )

        val snapshot = findOwnedProposal()

        assertThat(snapshot?.state).isEqualTo(CompanyRegistrationProposalReadState.CURRENT)
        assertThat(snapshot?.revision?.value).isEqualTo(1)
        assertThat(snapshot?.documentId).isEqualTo(fixture.documentId)
        assertThat(snapshot?.versionId).isEqualTo(fixture.versionId)
        assertThat(snapshot?.identity?.businessNumber?.value).isEqualTo("1234567891")
        assertThat(snapshot?.identity?.representativeName).isEqualTo("테스트대표")
        assertThat(snapshot?.identity?.openingDate).isEqualTo("20200101")
        assertThat(snapshot?.profile?.companyName).isEqualTo("증명서 테스트건설")
        assertThat(snapshot?.profile?.baseAddress).isEqualTo("서울특별시 중구 세종대로 110")
        assertThat(snapshot?.profile?.detailAddress).isNull()
        assertThat(snapshot?.publicInformation?.companyName).isEqualTo("(주)테스트건설")
        assertThat(snapshot?.publicInformation?.businessAddress).isEqualTo("서울특별시 테스트구 상세주소")
        assertThat(snapshot?.primaryIndustry?.code).isEqualTo(REPRESENTATIVE_INDUSTRY_CODE)
        assertThat(snapshot?.primaryIndustry?.name).isEqualTo("뒤 순서 대표 업종")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM business_registration_verification_industry_matches WHERE verification_result_id = ?",
                Long::class.java,
                RESULT_ID,
            ),
        ).isEqualTo(2L)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT primary_industry_id FROM business_registration_verification_results WHERE id = ?",
                Long::class.java,
                RESULT_ID,
            ),
        ).isEqualTo(representativeIndustryId)
    }

    @Test
    fun `저장된 주력 업종이 inactive deleted code drift이면 제안은 current이고 업종만 null이다`() {
        val industryId = insertIndustry(REPRESENTATIVE_INDUSTRY_CODE, "금속창호공사업", true)
        completeAccepted(registeredProposal())

        assertThat(findOwnedProposal()?.primaryIndustry?.code).isEqualTo(REPRESENTATIVE_INDUSTRY_CODE)

        jdbcTemplate.update("UPDATE industries SET is_active = FALSE WHERE id = ?", industryId)
        assertCurrentWithoutPrimaryIndustry()

        jdbcTemplate.update(
            "UPDATE industries SET is_active = TRUE, code = ? WHERE id = ?",
            DRIFTED_INDUSTRY_CODE,
            industryId,
        )
        assertCurrentWithoutPrimaryIndustry()

        jdbcTemplate.update(
            "UPDATE industries SET code = ?, deleted_at = ? WHERE id = ?",
            REPRESENTATIVE_INDUSTRY_CODE,
            OCR_COMPLETED_AT,
            industryId,
        )
        assertCurrentWithoutPrimaryIndustry()
    }

    @Test
    fun `나라장터 미등록은 증명서 profile을 유지하고 공개 비교값과 주력 업종만 null로 반환한다`() {
        completeAccepted(
            NaraCompanyProposal(
                lookupStatus = NaraCompanyLookupStatus.NOT_REGISTERED,
                checkedAt = OCR_COMPLETED_AT.plusSeconds(10),
                companyName = null,
                representativeName = null,
                baseAddress = null,
                detailAddress = null,
                telephoneNumber = null,
                industries = emptyList(),
            ),
        )

        val snapshot = findOwnedProposal()

        assertThat(snapshot?.state).isEqualTo(CompanyRegistrationProposalReadState.CURRENT)
        assertThat(snapshot?.profile?.companyName).isEqualTo("증명서 테스트건설")
        assertThat(snapshot?.profile?.baseAddress).isEqualTo("서울특별시 중구 세종대로 110")
        assertThat(snapshot?.profile?.detailAddress).isNull()
        assertThat(snapshot?.profile?.telephoneNumber).isNull()
        assertThat(snapshot?.publicInformation).isNull()
        assertThat(snapshot?.primaryIndustry).isNull()
        assertThat(snapshot?.identity?.representativeName).isEqualTo("테스트대표")
    }

    @Test
    fun `미존재와 다른 owner는 같은 null로 masking하고 current status 불일치는 stale이다`() {
        insertIndustry(REPRESENTATIVE_INDUSTRY_CODE, "금속창호공사업", true)
        completeAccepted(registeredProposal())

        assertThat(
            proposalQueryPort.findOwned(
                FindOwnedCompanyRegistrationProposalQuery(fixture.accountId + 1, RESULT_ID),
            ),
        ).isNull()
        assertThat(
            proposalQueryPort.findOwned(
                FindOwnedCompanyRegistrationProposalQuery(fixture.accountId, UUID.randomUUID()),
            ),
        ).isNull()

        jdbcTemplate.update(
            "UPDATE company_document_versions SET status = 'VERIFIED' WHERE id = ?",
            fixture.versionId,
        )
        assertThat(findOwnedProposal()?.state).isEqualTo(CompanyRegistrationProposalReadState.STALE)
    }

    @Test
    fun `거절된 job result와 revision 없는 결과는 존재를 숨기지 않고 stale로 분류한다`() {
        enqueueInitial()
        val claim =
            requireNotNull(
                port.claimNext(
                    ClaimBusinessVerificationJobCommand(LEASE_OWNER, Duration.ofMinutes(1)),
                ),
            )
        val executionStartedAt = claim.leaseUntil.minusMinutes(1)
        assertThat(
            port.completeRejected(
                CompleteRejectedBusinessVerificationCommand(
                    identity = claim.identity,
                    leaseOwner = LEASE_OWNER,
                    attemptCount = claim.attemptCount,
                    resultId = RESULT_ID,
                    ntsValidation = NtsValidationEvidence("01", executionStartedAt.plusSeconds(1)),
                    ntsBusinessStatus = NtsBusinessStatusEvidence("02", executionStartedAt.plusSeconds(2)),
                    rejectionReason = BusinessVerificationRejectionReason.BUSINESS_NOT_ACTIVE,
                    resultDigest = BusinessVerificationResultDigest(RESULT_DIGEST),
                    completedAt = executionStartedAt.plusSeconds(3),
                ),
            ),
        ).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)

        val snapshot = findOwnedProposal()

        assertThat(snapshot?.state).isEqualTo(CompanyRegistrationProposalReadState.STALE)
        assertThat(snapshot?.revision).isNull()
        assertThat(snapshot?.primaryIndustry).isNull()
    }

    @Test
    fun `자동 시도 소진 뒤 수동 generation은 같은 멱등 key로 재생된다`() {
        enqueueInitial()
        val startedAt =
            requireNotNull(
                jdbcTemplate.queryForObject("SELECT CURRENT_TIMESTAMP", OffsetDateTime::class.java),
            )
        jdbcTemplate.update(
            """
            UPDATE business_registration_verification_jobs
            SET status = 'PROCESSING', attempt_count = 4, next_attempt_at = NULL,
                lease_owner = ?, lease_until = ?, last_attempt_started_at = ?, updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            LEASE_OWNER,
            startedAt.plusHours(1),
            startedAt,
            startedAt,
            VERIFICATION_JOB_ID,
        )
        val claim =
            kr.co.mate.mate_api.domain.businessverification.BusinessVerificationJobIdentity(
                VERIFICATION_JOB_ID,
                fixture.versionId,
                fixture.ocrResultId,
            )
        assertThat(
            port.markFailed(
                FailBusinessVerificationCommand(
                    identity = claim,
                    leaseOwner = LEASE_OWNER,
                    attemptCount = 4,
                    failureCategory = BusinessVerificationFailureCategory.NTS_UNAVAILABLE,
                ),
            ),
        ).isTrue()

        val command =
            CreateManualBusinessVerificationRetryCommand(
                jobId = MANUAL_JOB_ID,
                ownerAccountId = fixture.accountId,
                documentId = fixture.documentId,
                versionId = fixture.versionId,
                idempotencyKey = MANUAL_IDEMPOTENCY_KEY,
            )
        val created = port.createManualRetry(command)
        val replayed = port.createManualRetry(command.copy(jobId = UUID.randomUUID()))

        assertThat(created).isInstanceOf(BusinessVerificationManualRetryOutcome.Created::class.java)
        assertThat(replayed).isInstanceOf(BusinessVerificationManualRetryOutcome.Replayed::class.java)
        assertThat(versionStatus()).isEqualTo("VERIFICATION_PENDING")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT max(verification_generation) FROM business_registration_verification_jobs WHERE ocr_result_id = ?",
                Int::class.java,
                fixture.ocrResultId,
            ),
        ).isEqualTo(2)
    }

    @Test
    fun `회사 미귀속 candidate 성공은 실패 current를 보존하고 candidate를 current로 전환한다`() {
        val candidate = insertCandidate(fixture, "VERIFICATION_FAILED", attached = false)

        assertThat(completeAccepted(candidate)).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)

        assertThat(documentPointers(candidate.documentId))
            .containsEntry("current_version_id", candidate.versionId)
            .containsEntry("replacement_candidate_version_id", null)
        assertThat(versionStatus(candidate.versionId)).isEqualTo("COMPANY_CONFIRMATION_REQUIRED")
        assertThat(versionStatus(candidate.oldVersionId)).isEqualTo("VERIFICATION_FAILED")
        assertThat(profileProposalCount()).isZero()
    }

    @Test
    fun `claim 뒤 문서가 soft delete되면 늦은 공식 검증 성공은 부분 반영 없이 거부된다`() {
        assertThat(
            port.enqueueInitial(
                EnqueueInitialBusinessVerificationCommand(VERIFICATION_JOB_ID, fixture.versionId, fixture.ocrResultId),
            ),
        ).isEqualTo(BusinessVerificationEnqueueOutcome.APPLIED)
        val claim =
            requireNotNull(
                port.claimNext(ClaimBusinessVerificationJobCommand(LEASE_OWNER, Duration.ofMinutes(1))),
            )
        val deletedAt = claim.leaseUntil.minusSeconds(1)
        jdbcTemplate.update(
            """
            UPDATE company_documents
            SET status='DELETED', deleted_at=?, purge_after=?, purge_state='PENDING',
                purge_attempt_count=0, purge_next_attempt_at=?, updated_at=?
            WHERE id=?
            """.trimIndent(),
            deletedAt,
            deletedAt.plusDays(30),
            deletedAt.plusDays(30),
            deletedAt,
            fixture.documentId,
        )
        val startedAt = claim.leaseUntil.minusMinutes(1)

        val outcome =
            port.completeAccepted(
                CompleteAcceptedBusinessVerificationCommand(
                    claim.identity,
                    LEASE_OWNER,
                    claim.attemptCount,
                    RESULT_ID,
                    NtsValidationEvidence("01", startedAt.plusSeconds(1)),
                    NtsBusinessStatusEvidence("01", startedAt.plusSeconds(2)),
                    registeredProposal(),
                    BusinessVerificationResultDigest(RESULT_DIGEST),
                    startedAt.plusSeconds(4),
                ),
            )

        assertThat(outcome).isEqualTo(BusinessVerificationCompletionOutcome.REJECTED)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM business_registration_verification_results WHERE version_id=?",
                Long::class.java,
                fixture.versionId,
            ),
        ).isZero()
        assertThat(versionStatus()).isEqualTo("VERIFICATION_PENDING")
    }

    @Test
    fun `회사 귀속 candidate 성공은 profile을 보존하고 normalized 기본정보 제안을 멱등 생성한다`() {
        val candidate = insertCandidate(fixture, "VERIFIED", attached = true)
        val companyId = requireNotNull(candidate.companyId)
        val before = companySnapshot(companyId)
        jdbcTemplate.update(
            "UPDATE business_registration_ocr_results SET company_name_raw=?, business_address_raw=? WHERE id=?",
            "RAW 회사명",
            "RAW 주소",
            candidate.ocrResultId,
        )
        enqueueCandidate(candidate)
        val claim = claimCandidate(candidate)

        assertThat(completeAccepted(candidate, claim)).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)
        assertThat(completeAccepted(candidate, claim)).isEqualTo(BusinessVerificationCompletionOutcome.ALREADY_APPLIED)

        assertThat(versionStatus(candidate.versionId)).isEqualTo("VERIFIED")
        assertThat(versionStatus(candidate.oldVersionId)).isEqualTo("REPLACED")
        assertThat(documentPointers(candidate.documentId))
            .containsEntry("current_version_id", candidate.versionId)
            .containsEntry("replacement_candidate_version_id", null)
        val after = companySnapshot(companyId)
        assertThat(after.filterKeys { it !in setOf("verified_by_document_version_id", "verified_at", "updated_at") })
            .isEqualTo(before.filterKeys { it !in setOf("verified_by_document_version_id", "verified_at", "updated_at") })
        assertThat(after["verified_by_document_version_id"]).isEqualTo(candidate.versionId)
        assertThat(identityDocumentPointer()).isEqualTo(candidate.versionId)
        val proposal =
            jdbcTemplate.queryForMap(
                "SELECT source_document_id,source_document_version_id,source_ocr_result_id,status " +
                    "FROM company_profile_change_proposals WHERE company_id=?",
                companyId,
            )
        assertThat(proposal)
            .containsEntry("source_document_id", candidate.documentId)
            .containsEntry("source_document_version_id", candidate.versionId)
            .containsEntry("source_ocr_result_id", candidate.ocrResultId)
            .containsEntry("status", "PENDING")
        val items =
            jdbcTemplate
                .queryForList(
                    "SELECT basic_field,before_text_value,after_text_value FROM company_profile_change_proposal_items " +
                        "WHERE proposal_id=(SELECT id FROM company_profile_change_proposals WHERE company_id=?)",
                    companyId,
                ).associateBy { it["basic_field"] as String }
        assertThat(items.keys).containsExactlyInAnyOrder("COMPANY_NAME", "REPRESENTATIVE_NAME", "BASE_ADDRESS")
        assertThat(items.getValue("COMPANY_NAME"))
            .containsEntry("before_text_value", "보존회사명")
            .containsEntry("after_text_value", "증명서 테스트건설")
        assertThat(items.getValue("REPRESENTATIVE_NAME"))
            .containsEntry("before_text_value", "보존대표")
            .containsEntry("after_text_value", "테스트대표")
        assertThat(items.getValue("BASE_ADDRESS"))
            .containsEntry("before_text_value", "보존 기본주소 보존 상세주소")
            .containsEntry("after_text_value", "서울특별시 중구 세종대로 110")
        assertThat(items.values.flatMap { item -> item.values }).doesNotContain("RAW 회사명", "RAW 주소")
        assertThat(profileProposalCount()).isEqualTo(1L)
    }

    @Test
    fun `새 증명서가 현재값과 같아도 이전 partially decided 기본정보 proposal을 aggregate policy로 종료한다`() {
        val candidate = insertCandidate(fixture, "VERIFIED", attached = true)
        val companyId = requireNotNull(candidate.companyId)
        jdbcTemplate.update(
            "UPDATE companies SET company_name=?,representative_name=?,opening_date=DATE '2020-01-01'," +
                "base_address=?,detail_address=NULL WHERE id=?",
            "증명서 테스트건설",
            "테스트대표",
            "서울특별시 중구 세종대로 110",
            companyId,
        )
        val previousProposalId = insertPartiallyDecidedBasicProposal(candidate)

        assertThat(completeAccepted(candidate)).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM company_profile_change_proposals WHERE id=?",
                String::class.java,
                previousProposalId,
            ),
        ).isEqualTo("DECIDED")
        val previousItems =
            jdbcTemplate.queryForList(
                "SELECT status,superseded_by_document_version_id FROM company_profile_change_proposal_items " +
                    "WHERE proposal_id=? ORDER BY status",
                previousProposalId,
            )
        assertThat(previousItems.map { it["status"] }).containsExactly("ACCEPTED", "SUPERSEDED")
        assertThat(previousItems.single { it["status"] == "SUPERSEDED" }["superseded_by_document_version_id"])
            .isEqualTo(candidate.versionId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_profile_change_proposals WHERE source_document_version_id=?",
                Long::class.java,
                candidate.versionId,
            ),
        ).isZero()
    }

    @Test
    fun `새 증명서 기본정보가 다르면 이전 pending을 supersede하고 새 proposal을 함께 생성한다`() {
        val candidate = insertCandidate(fixture, "VERIFIED", attached = true)
        val companyId = requireNotNull(candidate.companyId)
        val before = companySnapshot(companyId)
        val previousProposalId = insertPartiallyDecidedBasicProposal(candidate)

        assertThat(completeAccepted(candidate)).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)

        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM company_profile_change_proposals WHERE id=?",
                String::class.java,
                previousProposalId,
            ),
        ).isEqualTo("DECIDED")
        val previousItems =
            jdbcTemplate.queryForList(
                "SELECT status,superseded_by_document_version_id FROM company_profile_change_proposal_items " +
                    "WHERE proposal_id=? ORDER BY status",
                previousProposalId,
            )
        assertThat(previousItems.map { it["status"] }).containsExactly("ACCEPTED", "SUPERSEDED")
        assertThat(previousItems.single { it["status"] == "SUPERSEDED" }["superseded_by_document_version_id"])
            .isEqualTo(candidate.versionId)

        val newProposal =
            jdbcTemplate.queryForMap(
                "SELECT id,status,source_document_id,source_ocr_result_id FROM company_profile_change_proposals " +
                    "WHERE company_id=? AND source_document_version_id=?",
                companyId,
                candidate.versionId,
            )
        assertThat(newProposal)
            .containsEntry("status", "PENDING")
            .containsEntry("source_document_id", candidate.documentId)
            .containsEntry("source_ocr_result_id", candidate.ocrResultId)
        assertThat(
            jdbcTemplate.queryForList(
                "SELECT basic_field,status FROM company_profile_change_proposal_items WHERE proposal_id=?",
                newProposal.getValue("id"),
            ),
        ).allSatisfy { item -> assertThat(item["status"]).isEqualTo("PENDING") }
            .extracting("basic_field")
            .containsExactlyInAnyOrder("COMPANY_NAME", "REPRESENTATIVE_NAME", "BASE_ADDRESS")
        val after = companySnapshot(companyId)
        assertThat(after.filterKeys { it !in setOf("verified_by_document_version_id", "verified_at", "updated_at") })
            .isEqualTo(before.filterKeys { it !in setOf("verified_by_document_version_id", "verified_at", "updated_at") })
    }

    @Test
    fun `회사 identity 불일치와 stale candidate의 늦은 성공은 부분 반영 없이 거부한다`() {
        val mismatch = insertCandidate(fixture, "VERIFIED", attached = true)
        jdbcTemplate.update(
            "UPDATE business_identities SET verified_document_version_id = NULL, verified_at = NULL WHERE business_number = ?",
            BUSINESS_NUMBER,
        )

        assertThat(completeAccepted(mismatch)).isEqualTo(BusinessVerificationCompletionOutcome.REJECTED)
        assertNoAcceptedPartialWrite(mismatch)

        cleanupOwnedGraph()
        val staleBase = insertOcrSucceededFixture("stale-candidate@example.com")
        val stale = insertCandidate(staleBase, "VERIFICATION_FAILED", attached = false)
        enqueueCandidate(stale)
        val claim = claimCandidate(stale)
        jdbcTemplate.update(
            "UPDATE company_documents SET replacement_candidate_version_id = NULL WHERE id = ?",
            stale.documentId,
        )

        assertThat(completeAccepted(stale, claim)).isEqualTo(BusinessVerificationCompletionOutcome.REJECTED)
        assertNoAcceptedPartialWrite(stale)
    }

    @Test
    fun `회사 검증 포인터가 가리키는 old current가 VERIFIED가 아니면 candidate 성공 전체를 rollback한다`() {
        val candidate = insertCandidate(fixture, "VERIFIED", attached = true)
        jdbcTemplate.update(
            """
            UPDATE company_document_versions
            SET status = 'VERIFICATION_FAILED', failure_code = 'NTS_UNAVAILABLE',
                verification_retry_expires_at = updated_at + INTERVAL '24 hours'
            WHERE id = ?
            """.trimIndent(),
            candidate.oldVersionId,
        )

        assertThat(completeAccepted(candidate)).isEqualTo(BusinessVerificationCompletionOutcome.REJECTED)
        assertNoAcceptedPartialWrite(candidate)
        assertThat(identityDocumentPointer()).isEqualTo(candidate.oldVersionId)
        assertThat(companySnapshot(requireNotNull(candidate.companyId))["verified_by_document_version_id"])
            .isEqualTo(candidate.oldVersionId)
    }

    @Test
    fun `candidate 거절은 current와 candidate pointer를 유지하고 managed cleanup을 예약한다`() {
        val candidate = insertCandidate(fixture, "VERIFICATION_FAILED", attached = false)
        enqueueCandidate(candidate)
        val claim = claimCandidate(candidate)
        val startedAt = claim.leaseUntil.minusMinutes(1)

        val outcome =
            port.completeRejected(
                CompleteRejectedBusinessVerificationCommand(
                    claim.identity,
                    LEASE_OWNER,
                    claim.attemptCount,
                    UUID.randomUUID(),
                    NtsValidationEvidence("02", startedAt.plusSeconds(1)),
                    null,
                    BusinessVerificationRejectionReason.NTS_AUTHENTICITY_MISMATCH,
                    BusinessVerificationResultDigest("9".repeat(64)),
                    startedAt.plusSeconds(2),
                ),
            )

        assertThat(outcome).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)
        assertThat(documentPointers(candidate.documentId))
            .containsEntry("current_version_id", candidate.oldVersionId)
            .containsEntry("replacement_candidate_version_id", candidate.versionId)
        assertThat(versionRow(candidate.versionId))
            .containsEntry("status", "VERIFICATION_REJECTED")
            .containsEntry("managed_cleanup_pending", true)
    }

    @Test
    fun `회사 candidate 검증 재시도는 문서관리 leaf만 허용하고 uploader와 stale replay를 숨긴다`() {
        val candidate = insertCandidate(fixture, "VERIFIED", attached = true)
        makeCandidateVerificationFailed(candidate)
        val companyId = requireNotNull(candidate.companyId)
        val memberId = insertAccount("candidate-member@example.com")
        insertMembership(memberId, companyId, "VIEWER", "ACTIVE")
        val leftId = insertAccount("candidate-left@example.com")
        insertMembership(leftId, companyId, "ADMIN", "LEFT")
        val outsiderId = insertAccount("candidate-outsider@example.com")

        assertThat(manualRetry(candidate, memberId, UUID.randomUUID())).isEqualTo(BusinessVerificationManualRetryOutcome.NotFound)
        assertThat(manualRetry(candidate, leftId, UUID.randomUUID())).isEqualTo(BusinessVerificationManualRetryOutcome.NotFound)
        assertThat(manualRetry(candidate, outsiderId, UUID.randomUUID())).isEqualTo(BusinessVerificationManualRetryOutcome.NotFound)
        assertThat(manualRetry(candidate, fixture.accountId, UUID.randomUUID())).isEqualTo(BusinessVerificationManualRetryOutcome.NotFound)
        assertThat(manualRetry(candidate, candidate.candidateUploaderAccountId, MANUAL_IDEMPOTENCY_KEY))
            .isEqualTo(BusinessVerificationManualRetryOutcome.NotFound)
        jdbcTemplate.update("UPDATE company_documents SET replacement_candidate_version_id = NULL WHERE id = ?", candidate.documentId)
        assertThat(manualRetry(candidate, candidate.candidateUploaderAccountId, MANUAL_IDEMPOTENCY_KEY))
            .isEqualTo(BusinessVerificationManualRetryOutcome.NotFound)

        cleanupOwnedGraph()
        val uploaderBase = insertOcrSucceededFixture("candidate-uploader@example.com")
        val uploaderCandidate = insertCandidate(uploaderBase, "VERIFIED", attached = true)
        makeCandidateVerificationFailed(uploaderCandidate)
        val secondAdminId = insertAccount("candidate-second-admin@example.com")
        insertMembership(secondAdminId, requireNotNull(uploaderCandidate.companyId), "ADMIN", "ACTIVE")
        assertThat(manualRetry(uploaderCandidate, secondAdminId, UUID.randomUUID()))
            .isInstanceOf(BusinessVerificationManualRetryOutcome.Created::class.java)
    }

    private fun insertCandidate(
        base: VerificationFixture,
        oldStatus: String,
        attached: Boolean,
    ): CandidateFixture {
        val candidateVersionId = UUID.randomUUID()
        val candidateOcrResultId = UUID.randomUUID()
        val candidateOcrJobId = UUID.randomUUID()
        val candidateUploaderAccountId = if (attached) insertAccount("candidate-${UUID.randomUUID()}@example.com") else base.accountId
        if (oldStatus == "VERIFIED") {
            jdbcTemplate.update(
                "UPDATE company_document_versions SET status = 'VERIFIED', activated_at = ?, updated_at = ? WHERE id = ?",
                OCR_COMPLETED_AT,
                OCR_COMPLETED_AT,
                base.versionId,
            )
        } else {
            jdbcTemplate.update(
                """
                UPDATE company_document_versions
                SET status = 'VERIFICATION_FAILED', failure_code = 'NTS_UNAVAILABLE',
                    verification_retry_expires_at = ?, updated_at = ?
                WHERE id = ?
                """.trimIndent(),
                OCR_COMPLETED_AT.plusHours(24),
                OCR_COMPLETED_AT,
                base.versionId,
            )
        }
        val candidateCreatedAt = BASE_TIME.plusMinutes(2)
        val candidateCompletedAt = BASE_TIME.plusMinutes(3)
        val quarantineKey = "quarantine/company-documents/2020/08/${base.documentId}/$candidateVersionId"
        val managedKey = "managed/company-documents/2020/08/${base.documentId}/$candidateVersionId"
        jdbcTemplate.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, uploader_account_id, idempotency_key, status,
                 original_filename, declared_content_type, declared_size_bytes, sha256,
                 storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                 upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                 storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                 quarantine_storage_bucket, quarantine_storage_key, quarantine_storage_version_id,
                 source_cleanup_pending, replaces_version_id, created_at, updated_at)
            VALUES (?, ?, 2, ?, ?, 'OCR_SUCCEEDED', 'replacement.pdf', 'application/pdf', 1024, ?,
                    'private-bucket', ?, ?, ?, ?, 'application/pdf', 1024,
                    ?, 'AES256', ?, ?, 'private-bucket', ?, ?, TRUE, ?, ?, ?)
            """.trimIndent(),
            candidateVersionId,
            base.documentId,
            candidateUploaderAccountId,
            UUID.randomUUID(),
            SHA256,
            managedKey,
            candidateCreatedAt,
            candidateCreatedAt.plusMinutes(10),
            candidateCreatedAt.plusMinutes(30),
            "managed-$candidateVersionId",
            candidateCreatedAt.plusSeconds(20),
            candidateCreatedAt.plusSeconds(20),
            quarantineKey,
            "source-$candidateVersionId",
            base.versionId,
            candidateCreatedAt,
            candidateCompletedAt,
        )
        jdbcTemplate.update(
            """
            INSERT INTO company_document_ocr_jobs
                (id, version_id, sha256, processing_generation, status, attempt_count,
                 last_attempt_started_at, engine, engine_version, model_version,
                 result_digest, processed_at, created_at, updated_at)
            VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, 'paddleocr', '3.2.0', 'PP-OCRv5', ?, ?, ?, ?)
            """.trimIndent(),
            candidateOcrJobId,
            candidateVersionId,
            SHA256,
            candidateCompletedAt.minusSeconds(5),
            OCR_RESULT_DIGEST,
            candidateCompletedAt,
            candidateCreatedAt.plusSeconds(21),
            candidateCompletedAt,
        )
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_ocr_results
                (id, ocr_job_id, version_id, sha256, business_number_normalized, business_number_confidence,
                 company_name_raw, company_name_normalized, company_name_confidence, company_name_provenance,
                 representative_name_normalized, representative_name_confidence,
                 opening_date_normalized, opening_date_confidence,
                 business_address_raw, business_address_normalized,
                 business_address_confidence, business_address_provenance,
                 detected_content_type, page_count,
                 engine, engine_version, model_version, duration_ms, result_digest, extracted_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 0.9800,
                    '증명서 테스트건설', '증명서 테스트건설', 0.9700, 'BUSINESS_REGISTRATION_CERTIFICATE_OCR',
                    '테스트대표', 0.9700, '20200101', 0.9600,
                    '서울특별시 중구 세종대로 110', '서울특별시 중구 세종대로 110', 0.9600,
                    'BUSINESS_REGISTRATION_CERTIFICATE_OCR',
                    'application/pdf', 1, 'paddleocr', '3.2.0', 'PP-OCRv5', 7312, ?, ?, ?, ?)
            """.trimIndent(),
            candidateOcrResultId,
            candidateOcrJobId,
            candidateVersionId,
            SHA256,
            BUSINESS_NUMBER,
            OCR_RESULT_DIGEST,
            candidateCompletedAt,
            candidateCompletedAt,
            candidateCompletedAt,
        )
        val companyId = if (attached) attachVerifiedCompany(base, candidateUploaderAccountId) else null
        jdbcTemplate.update(
            "UPDATE company_documents SET replacement_candidate_version_id = ?, company_id = ?, updated_at = ? WHERE id = ?",
            candidateVersionId,
            companyId,
            candidateCompletedAt,
            base.documentId,
        )
        return CandidateFixture(
            base.accountId,
            candidateUploaderAccountId,
            base.documentId,
            base.versionId,
            candidateVersionId,
            candidateOcrResultId,
            companyId,
        )
    }

    private fun attachVerifiedCompany(
        base: VerificationFixture,
        candidateUploaderAccountId: Long,
    ): Long {
        val companyId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    """
                    INSERT INTO companies
                        (type, company_name, business_number, representative_name, phone, opening_date,
                         base_address, detail_address, verification_status, verified_at,
                         verified_by_document_version_id, created_at, updated_at)
                    VALUES ('CONTRACTOR', '보존회사명', ?, '보존대표', '02-1234-5678', DATE '2020-01-01',
                            '보존 기본주소', '보존 상세주소', 'VERIFIED', ?, ?, ?, ?)
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    BUSINESS_NUMBER,
                    OCR_COMPLETED_AT,
                    base.versionId,
                    BASE_TIME,
                    OCR_COMPLETED_AT,
                ),
            )
        jdbcTemplate.update(
            """
            INSERT INTO business_identities
                (business_number, status, verified_company_id, verified_document_version_id,
                 verified_at, created_at, updated_at)
            VALUES (?, 'VERIFIED', ?, ?, ?, ?, ?)
            """.trimIndent(),
            BUSINESS_NUMBER,
            companyId,
            base.versionId,
            OCR_COMPLETED_AT,
            BASE_TIME,
            OCR_COMPLETED_AT,
        )
        insertMembership(base.accountId, companyId, "VIEWER", "ACTIVE")
        insertMembership(candidateUploaderAccountId, companyId, "VIEWER", "ACTIVE")
        return companyId
    }

    private fun insertPartiallyDecidedBasicProposal(candidate: CandidateFixture): UUID =
        UUID.randomUUID().also { proposalId ->
            val companyId = requireNotNull(candidate.companyId)
            jdbcTemplate.update(
                "INSERT INTO company_profile_change_proposals(id,company_id,source_type,source_document_id," +
                    "source_document_version_id,source_ocr_result_id,status,version,detected_at,created_at,updated_at) " +
                    "VALUES (?,?,'BUSINESS_REGISTRATION_CERTIFICATE',?,?,?,'PARTIALLY_DECIDED',2,?,?,?)",
                proposalId,
                companyId,
                candidate.documentId,
                candidate.oldVersionId,
                fixture.ocrResultId,
                BASE_TIME,
                BASE_TIME,
                OCR_COMPLETED_AT,
            )
            jdbcTemplate.update(
                "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                    "basic_field,before_text_value,after_text_value,expected_target_version,status,version," +
                    "decided_by_account_id,decided_at,created_at,updated_at) " +
                    "VALUES (?,?,?,'BASIC_INFORMATION','UPDATE',?,'COMPANY_NAME','이전 회사','승인 회사',0," +
                    "'ACCEPTED',2,?,?,?,?)",
                UUID.randomUUID(),
                proposalId,
                companyId,
                "c".repeat(64),
                fixture.accountId,
                OCR_COMPLETED_AT,
                BASE_TIME,
                OCR_COMPLETED_AT,
            )
            jdbcTemplate.update(
                "INSERT INTO company_profile_change_proposal_items(id,proposal_id,company_id,field_type,action,target_key," +
                    "basic_field,before_text_value,after_text_value,expected_target_version,status,version,created_at,updated_at) " +
                    "VALUES (?,?,?,'BASIC_INFORMATION','UPDATE',?,'REPRESENTATIVE_NAME','이전 대표','대기 대표',0," +
                    "'PENDING',1,?,?)",
                UUID.randomUUID(),
                proposalId,
                companyId,
                "d".repeat(64),
                BASE_TIME,
                BASE_TIME,
            )
        }

    private fun enqueueCandidate(candidate: CandidateFixture) {
        assertThat(
            port.enqueueInitial(
                EnqueueInitialBusinessVerificationCommand(UUID.randomUUID(), candidate.versionId, candidate.ocrResultId),
            ),
        ).isEqualTo(BusinessVerificationEnqueueOutcome.APPLIED)
    }

    private fun claimCandidate(candidate: CandidateFixture) =
        requireNotNull(
            port.claimNext(ClaimBusinessVerificationJobCommand(LEASE_OWNER, Duration.ofMinutes(1))),
        ).also { assertThat(it.identity.versionId).isEqualTo(candidate.versionId) }

    private fun completeAccepted(
        candidate: CandidateFixture,
        existingClaim: kr.co.mate.mate_api.application.port.out.businessverification.BusinessVerificationJobClaim? = null,
    ): BusinessVerificationCompletionOutcome {
        val claim =
            existingClaim ?: run {
                enqueueCandidate(candidate)
                claimCandidate(candidate)
            }
        val startedAt = claim.leaseUntil.minusMinutes(1)
        return port.completeAccepted(
            CompleteAcceptedBusinessVerificationCommand(
                claim.identity,
                LEASE_OWNER,
                claim.attemptCount,
                UUID.randomUUID(),
                NtsValidationEvidence("01", startedAt.plusSeconds(1)),
                NtsBusinessStatusEvidence("01", startedAt.plusSeconds(2)),
                registeredProposal(),
                BusinessVerificationResultDigest("a".repeat(64)),
                startedAt.plusSeconds(4),
            ),
        )
    }

    private fun makeCandidateVerificationFailed(candidate: CandidateFixture) {
        enqueueCandidate(candidate)
        val claim = claimCandidate(candidate)
        jdbcTemplate.update(
            "UPDATE business_registration_verification_jobs SET attempt_count = 4 WHERE id = ?",
            claim.identity.jobId,
        )
        assertThat(
            port.markFailed(
                FailBusinessVerificationCommand(
                    claim.identity,
                    LEASE_OWNER,
                    4,
                    BusinessVerificationFailureCategory.NTS_UNAVAILABLE,
                ),
            ),
        ).isTrue()
    }

    private fun manualRetry(
        candidate: CandidateFixture,
        accountId: Long,
        idempotencyKey: UUID,
    ): BusinessVerificationManualRetryOutcome =
        port.createManualRetry(
            CreateManualBusinessVerificationRetryCommand(
                UUID.randomUUID(),
                accountId,
                candidate.documentId,
                candidate.versionId,
                idempotencyKey,
            ),
        )

    private fun assertNoAcceptedPartialWrite(candidate: CandidateFixture) {
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM business_registration_verification_results WHERE version_id = ?",
                Long::class.java,
                candidate.versionId,
            ),
        ).isZero()
        assertThat(versionStatus(candidate.versionId)).isEqualTo("VERIFICATION_PENDING")
        assertThat(documentPointers(candidate.documentId)["current_version_id"]).isEqualTo(candidate.oldVersionId)
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT status FROM business_registration_verification_jobs WHERE version_id = ?",
                String::class.java,
                candidate.versionId,
            ),
        ).isEqualTo("PROCESSING")
    }

    private fun profileProposalCount(): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT count(*) FROM company_profile_change_proposals",
                Long::class.java,
            ),
        )

    private fun documentPointers(documentId: UUID): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT current_version_id, replacement_candidate_version_id FROM company_documents WHERE id = ?",
            documentId,
        )

    private fun versionRow(versionId: UUID): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT status, managed_cleanup_pending FROM company_document_versions WHERE id = ?",
            versionId,
        )

    private fun companySnapshot(companyId: Long): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            """
            SELECT company_name, representative_name, phone, opening_date, base_address, detail_address,
                   verified_by_document_version_id, verified_at, updated_at
            FROM companies WHERE id = ?
            """.trimIndent(),
            companyId,
        )

    private fun identityDocumentPointer(): UUID? =
        jdbcTemplate.queryForObject(
            "SELECT verified_document_version_id FROM business_identities WHERE business_number = ?",
            UUID::class.java,
            BUSINESS_NUMBER,
        )

    private fun insertAccount(email: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                Long::class.java,
                email,
            ),
        )

    private fun insertMembership(
        accountId: Long,
        companyId: Long,
        role: String,
        status: String,
    ) {
        jdbcTemplate.insertCompanyMembershipFixture(
            accountId,
            companyId,
            role,
            status,
            BASE_TIME,
            accountId,
        )
    }

    private fun enqueueInitial(jobId: UUID = VERIFICATION_JOB_ID): BusinessVerificationEnqueueOutcome =
        port.enqueueInitial(
            EnqueueInitialBusinessVerificationCommand(
                jobId,
                fixture.versionId,
                fixture.ocrResultId,
            ),
        )

    private fun completeAccepted(proposal: NaraCompanyProposal) {
        enqueueInitial()
        val claim =
            requireNotNull(
                port.claimNext(
                    ClaimBusinessVerificationJobCommand(LEASE_OWNER, Duration.ofMinutes(1)),
                ),
            )
        val executionStartedAt = claim.leaseUntil.minusMinutes(1)
        val outcome =
            port.completeAccepted(
                CompleteAcceptedBusinessVerificationCommand(
                    identity = claim.identity,
                    leaseOwner = LEASE_OWNER,
                    attemptCount = claim.attemptCount,
                    resultId = RESULT_ID,
                    ntsValidation = NtsValidationEvidence("01", executionStartedAt.plusSeconds(1)),
                    ntsBusinessStatus = NtsBusinessStatusEvidence("01", executionStartedAt.plusSeconds(2)),
                    naraProposal = proposal,
                    resultDigest = BusinessVerificationResultDigest(RESULT_DIGEST),
                    completedAt = executionStartedAt.plusSeconds(4),
                ),
            )
        assertThat(outcome).isEqualTo(BusinessVerificationCompletionOutcome.APPLIED)
    }

    private fun acceptedCommand(
        claim: BusinessVerificationJobClaim,
        leaseOwner: UUID = claim.leaseOwner,
        resultId: UUID,
        resultDigest: String,
    ): CompleteAcceptedBusinessVerificationCommand {
        val executionStartedAt = claim.leaseUntil.minusMinutes(1)
        return CompleteAcceptedBusinessVerificationCommand(
            identity = claim.identity,
            leaseOwner = leaseOwner,
            attemptCount = claim.attemptCount,
            resultId = resultId,
            ntsValidation = NtsValidationEvidence("01", executionStartedAt.plusSeconds(1)),
            ntsBusinessStatus = NtsBusinessStatusEvidence("01", executionStartedAt.plusSeconds(2)),
            naraProposal = registeredProposal(),
            resultDigest = BusinessVerificationResultDigest(resultDigest),
            completedAt = executionStartedAt.plusSeconds(4),
        )
    }

    private fun registeredProposal(): NaraCompanyProposal =
        NaraCompanyProposal(
            lookupStatus = NaraCompanyLookupStatus.REGISTERED,
            checkedAt = OCR_COMPLETED_AT.plusSeconds(10),
            companyName = "(주)테스트건설",
            representativeName = "테스트대표",
            baseAddress = "서울특별시 테스트구",
            detailAddress = "상세주소",
            telephoneNumber = "02-0000-0000",
            industries = listOf(NaraIndustryCandidate(1, REPRESENTATIVE_INDUSTRY_CODE, "금속창호공사업", true)),
        )

    private fun findOwnedProposal() =
        proposalQueryPort.findOwned(
            FindOwnedCompanyRegistrationProposalQuery(fixture.accountId, RESULT_ID),
        )

    private fun assertCurrentWithoutPrimaryIndustry() {
        val snapshot = findOwnedProposal()
        assertThat(snapshot?.state).isEqualTo(CompanyRegistrationProposalReadState.CURRENT)
        assertThat(snapshot?.primaryIndustry).isNull()
    }

    private fun insertOcrSucceededFixture(email: String = "verification-persistence@example.com"): VerificationFixture =
        requireNotNull(
            TransactionTemplate(transactionManager).execute {
                insertOcrSucceededFixtureInTransaction(email)
            },
        )

    private fun insertOcrSucceededFixtureInTransaction(email: String): VerificationFixture {
        val accountId =
            requireNotNull(
                jdbcTemplate.queryForObject(
                    "INSERT INTO accounts (email, status) VALUES (?, 'ACTIVE') RETURNING id",
                    Long::class.java,
                    email,
                ),
            )
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val ocrJobId = UUID.randomUUID()
        val ocrResultId = UUID.randomUUID()
        val quarantineKey = "quarantine/company-documents/2020/08/$documentId/$versionId"
        val managedKey = "managed/company-documents/2020/08/$documentId/$versionId"
        jdbcTemplate.update(
            """
            INSERT INTO company_documents
                (id, document_type, owner_account_id, current_version_id, status, created_at, updated_at)
            VALUES (?, 'BUSINESS_REGISTRATION', ?, ?, 'ACTIVE', ?, ?)
            """.trimIndent(),
            documentId,
            accountId,
            versionId,
            BASE_TIME,
            OCR_COMPLETED_AT,
        )
        jdbcTemplate.update(
            """
            INSERT INTO company_document_versions
                (id, document_id, version_number, uploader_account_id, idempotency_key, status,
                 original_filename, declared_content_type, declared_size_bytes, sha256,
                 storage_bucket, storage_key, upload_url_issued_at, upload_url_expires_at,
                 upload_session_expires_at, confirmed_content_type, confirmed_size_bytes,
                 storage_version_id, storage_encryption, storage_uploaded_at, upload_confirmed_at,
                 quarantine_storage_bucket, quarantine_storage_key, quarantine_storage_version_id,
                 source_cleanup_pending, created_at, updated_at)
            VALUES (?, ?, 1, ?, ?, 'OCR_SUCCEEDED', 'document.pdf', 'application/pdf', 1024, ?,
                    'private-bucket', ?, ?, ?, ?, 'application/pdf', 1024,
                    'managed-version', 'AES256', ?, ?, 'private-bucket', ?, 'source-version', TRUE, ?, ?)
            """.trimIndent(),
            versionId,
            documentId,
            accountId,
            UUID.randomUUID(),
            SHA256,
            managedKey,
            BASE_TIME,
            BASE_TIME.plusMinutes(10),
            BASE_TIME.plusMinutes(30),
            BASE_TIME.plusSeconds(20),
            BASE_TIME.plusSeconds(20),
            quarantineKey,
            BASE_TIME,
            OCR_COMPLETED_AT,
        )
        jdbcTemplate.update(
            """
            INSERT INTO company_document_ocr_jobs
                (id, version_id, sha256, processing_generation, status, attempt_count,
                 last_attempt_started_at, engine, engine_version, model_version,
                 result_digest, processed_at, created_at, updated_at)
            VALUES (?, ?, ?, 1, 'SUCCEEDED', 1, ?, 'paddleocr', '3.2.0', 'PP-OCRv5',
                    ?, ?, ?, ?)
            """.trimIndent(),
            ocrJobId,
            versionId,
            SHA256,
            OCR_COMPLETED_AT.minusSeconds(5),
            OCR_RESULT_DIGEST,
            OCR_COMPLETED_AT,
            BASE_TIME.plusSeconds(21),
            OCR_COMPLETED_AT,
        )
        jdbcTemplate.update(
            """
            INSERT INTO business_registration_ocr_results
                (id, ocr_job_id, version_id, sha256,
                 business_number_normalized, business_number_confidence,
                 company_name_raw, company_name_normalized, company_name_confidence, company_name_provenance,
                 representative_name_normalized, representative_name_confidence,
                 opening_date_normalized, opening_date_confidence,
                 business_address_raw, business_address_normalized,
                 business_address_confidence, business_address_provenance,
                 detected_content_type, page_count, engine, engine_version, model_version,
                 duration_ms, result_digest, extracted_at, created_at, updated_at)
            VALUES (?, ?, ?, ?, '1234567891', 0.9800,
                    '증명서 테스트건설', '증명서 테스트건설', 0.9700, 'BUSINESS_REGISTRATION_CERTIFICATE_OCR',
                    '테스트대표', 0.9700, '20200101', 0.9600,
                    '서울특별시 중구 세종대로 110', '서울특별시 중구 세종대로 110', 0.9600,
                    'BUSINESS_REGISTRATION_CERTIFICATE_OCR',
                    'application/pdf', 1, 'paddleocr', '3.2.0', 'PP-OCRv5', 7312, ?, ?, ?, ?)
            """.trimIndent(),
            ocrResultId,
            ocrJobId,
            versionId,
            SHA256,
            OCR_RESULT_DIGEST,
            OCR_COMPLETED_AT,
            OCR_COMPLETED_AT,
            OCR_COMPLETED_AT,
        )
        return VerificationFixture(accountId, documentId, versionId, ocrResultId)
    }

    private fun insertIndustry(
        code: String,
        name: String,
        active: Boolean,
    ): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "INSERT INTO industries (code, name, is_active) VALUES (?, ?, ?) RETURNING id",
                Long::class.java,
                code,
                name,
                active,
            ),
        )

    private fun cleanupOwnedGraph() {
        jdbcTemplate.execute("TRUNCATE TABLE company_documents, accounts CASCADE")
        jdbcTemplate.update(
            "DELETE FROM industries WHERE code IN (?, ?, ?)",
            FIRST_INDUSTRY_CODE,
            REPRESENTATIVE_INDUSTRY_CODE,
            DRIFTED_INDUSTRY_CODE,
        )
    }

    private fun versionStatus(): String = versionStatus(fixture.versionId)

    private fun versionStatus(versionId: UUID): String =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT status FROM company_document_versions WHERE id = ?",
                String::class.java,
                versionId,
            ),
        )

    private data class VerificationFixture(
        val accountId: Long,
        val documentId: UUID,
        val versionId: UUID,
        val ocrResultId: UUID,
    )

    private data class CandidateFixture(
        val ownerAccountId: Long,
        val candidateUploaderAccountId: Long,
        val documentId: UUID,
        val oldVersionId: UUID,
        val versionId: UUID,
        val ocrResultId: UUID,
        val companyId: Long?,
    )

    private companion object {
        val BASE_TIME: OffsetDateTime = OffsetDateTime.parse("2020-08-13T09:00:00+09:00")
        val OCR_COMPLETED_AT: OffsetDateTime = BASE_TIME.plusMinutes(1)
        val VERIFICATION_JOB_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000076")
        val MANUAL_JOB_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000076")
        val RESULT_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000076")
        val LEASE_OWNER: UUID = UUID.fromString("40000000-0000-0000-0000-000000000076")
        val MANUAL_IDEMPOTENCY_KEY: UUID = UUID.fromString("50000000-0000-0000-0000-000000000076")
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val OCR_RESULT_DIGEST = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"
        const val RESULT_DIGEST = "1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef"
        const val BUSINESS_NUMBER = "1234567891"
        const val FIRST_INDUSTRY_CODE = "9501"
        const val REPRESENTATIVE_INDUSTRY_CODE = "9502"
        const val DRIFTED_INDUSTRY_CODE = "9599"
    }
}
