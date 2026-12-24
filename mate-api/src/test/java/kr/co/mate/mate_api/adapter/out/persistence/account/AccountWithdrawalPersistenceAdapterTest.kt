package kr.co.mate.mate_api.adapter.out.persistence.account

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.account.WithdrawAccountUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationDispatchUseCase
import kr.co.mate.mate_api.application.port.input.adminnotification.ConfirmAdminNotificationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ImportCompanyPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ResetPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.SavePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentPurgePersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentStorageLocation
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentUploadPersistencePort
import kr.co.mate.mate_api.application.port.out.companydocument.InitialCompanyDocumentSaveCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.AccountBusinessConnectionPersistencePort
import kr.co.mate.mate_api.application.port.out.companyregistration.ClearAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companyregistration.CreateAccountBusinessConnectionPersistenceCommand
import kr.co.mate.mate_api.application.service.companydocument.ProcessCompanyDocumentPurgeService
import kr.co.mate.mate_api.application.service.companyregistration.CompanyOnboardingRequestDigester
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentUpload
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentCleanupProperties
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.random.Random

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, AccountWithdrawalPersistenceAdapterTest.SlowClock::class)
class AccountWithdrawalPersistenceAdapterTest {
    @TestConfiguration(proxyBeanMethods = false)
    class SlowClock {
        /** DB가 갓 생성한 대기 신청의 취소 시각이 앞서지 않도록 앱 시계가 늦는 환경을 재현한다. */
        @Bean
        @Primary
        fun withdrawalTestClock(): Clock = Clock.offset(Clock.systemUTC(), Duration.ofMillis(-100))
    }

    @Autowired private lateinit var withdrawal: WithdrawAccountUseCase

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var uploads: CompanyDocumentUploadPersistencePort

    @Autowired private lateinit var filters: PersonalBidNoticeFilterUseCase

    @Autowired private lateinit var connections: AccountBusinessConnectionPersistencePort

    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    @Autowired private lateinit var purges: CompanyDocumentPurgePersistencePort

    @Autowired private lateinit var notifications: AdminNotificationDispatchUseCase

    @Test
    fun `직접 올린 사진은 탈퇴가 확정될 때만 파일 삭제를 예약한다`() {
        val owner = account()
        val photo = "managed/company-documents/${owner.accountId}/account-profile-photo/${UUID.randomUUID()}/${UUID.randomUUID()}"
        jdbc.update("UPDATE accounts SET profile_image_url=? WHERE id=?", photo, owner.accountId)

        TransactionTemplate(transactionManager).executeWithoutResult {
            withdrawal.withdraw(owner)
            it.setRollbackOnly()
        }
        val restored = jdbc.queryForMap("SELECT * FROM accounts WHERE id=?", owner.accountId)
        assertThat(restored["profile_image_url"]).isEqualTo(photo)
        assertThat(restored["profile_photo_cleanup_at"]).isNull()

        withdrawal.withdraw(owner)
        val former = jdbc.queryForMap("SELECT * FROM accounts WHERE id=?", owner.accountId)
        assertThat(former["status"]).isEqualTo("WITHDRAWN")
        assertThat(former["profile_image_url"]).isNull()
        assertThat(former["profile_photo_cleanup_at"]).describedAs("저장소의 사진 파일 삭제 예약").isNotNull()
    }

    @Test
    fun `다른 탭의 로그인 완료가 인증 시도를 잠근 동안 탈퇴는 계정을 먼저 잠그지 않는다`() {
        val owner = account()
        val attemptId = loginAttempt(owner.accountId)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                TransactionTemplate(transactionManager).execute {
                    jdbc.queryForMap("SELECT id FROM oauth_authorization_transactions WHERE id=? FOR UPDATE", attemptId)
                    val request = executor.submit { withdrawal.withdraw(owner) }
                    awaitBlockedRequest(request)
                    // 로그인 완료의 다음 잠금이 즉시 가능해야 두 작업이 서로 기다리지 않는다.
                    jdbc.queryForMap("SELECT id FROM accounts WHERE id=? FOR UPDATE NOWAIT", owner.accountId)
                    request
                }
            requireNotNull(future).get(10, TimeUnit.SECONDS)
            assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("WITHDRAWN")
            assertThat(jdbc.queryForList("SELECT id FROM oauth_authorization_transactions WHERE id=?", attemptId)).isEmpty()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `회사 조건 가져오기가 초대를 기다려도 초대자의 외래 키 검사는 진행된다`() {
        val owner = account()
        val companyId = company()
        join(owner, companyId, CompanyPermissionPreset.ADMIN)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                TransactionTemplate(transactionManager).execute {
                    jdbc.execute("SET LOCAL lock_timeout = '700ms'")
                    jdbc.queryForMap("SELECT id FROM companies WHERE id=? FOR UPDATE", companyId)
                    val command = ImportCompanyPersonalBidNoticeFilterCommand(owner.accountId, null)
                    val request = executor.submit { filters.importCompany(command) }
                    awaitBlockedRequest(request)
                    invite(companyId, owner.accountId, "invite-${owner.accountId}@example.invalid")
                    request
                }
            requireNotNull(future).get(10, TimeUnit.SECONDS)
            assertThat(status("SELECT status FROM company_membership_invitations WHERE company_id=?", companyId)).isEqualTo("PENDING")
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `먼저 계정을 잠근 콜백이 탈퇴 대기 중 연결한 인증 기록도 남지 않는다`() {
        val owner = account()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                TransactionTemplate(transactionManager).execute {
                    jdbc.queryForMap("SELECT id FROM accounts WHERE id=? FOR UPDATE", owner.accountId)
                    val request = executor.submit { withdrawal.withdraw(owner) }
                    awaitBlockedRequest(request)
                    // 콜백이 계정 확인을 마칠 때까지 탈퇴 쪽에서 인증 시도와 계정의 연결이 보이지 않는다.
                    loginAttempt(owner.accountId)
                    request
                }
            requireNotNull(future).get(10, TimeUnit.SECONDS)
            assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("WITHDRAWN")
            val sql = "SELECT id FROM oauth_authorization_transactions WHERE authenticated_account_id=?"
            val attempts = jdbc.queryForList(sql, owner.accountId)
            assertThat(attempts).isEmpty()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `미소속 회원의 활성 번호 연결과 임시 서류를 탈퇴와 함께 정리한다`() {
        val owner = account()
        connect(owner.accountId, "1234567891")
        val documentId = upload(owner.accountId)

        withdrawal.withdraw(owner)

        assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("WITHDRAWN")
        assertThat(status("SELECT status FROM account_business_connections WHERE account_id=?", owner.accountId)).isEqualTo("CLEARED")
        val doc = jdbc.queryForMap("SELECT status,purge_after FROM company_documents WHERE id=?", documentId)
        assertThat(doc["status"]).isEqualTo("DELETED")
        assertThat(doc["purge_after"]).isNotNull()
    }

    @Test
    fun `같은 사람이 올린 회사 귀속 서류와 임시 서류 중 임시 서류만 탈퇴로 삭제된다`() {
        val owner = account()
        val companyId = company()
        join(owner, companyId, CompanyPermissionPreset.ADMIN)
        join(account(), companyId, CompanyPermissionPreset.ADMIN)
        val shared = upload(owner.accountId)
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, shared)
        val personal = upload(owner.accountId)

        withdrawal.withdraw(owner)

        assertThat(jdbc.queryForObject("SELECT status FROM company_documents WHERE id=?", String::class.java, personal))
            .isEqualTo("DELETED")
        assertThat(jdbc.queryForObject("SELECT status FROM company_documents WHERE id=?", String::class.java, shared))
            .isEqualTo("ACTIVE")
    }

    @ParameterizedTest
    @ValueSource(strings = ["SAVE", "RESET", "UPLOAD"])
    fun `계정 탈퇴 직전 인증을 마친 요청이 필터와 임시 서류를 되살리지 않는다`(operation: String) {
        val owner = account()
        val id = owner.accountId
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                TransactionTemplate(transactionManager).execute {
                    withdrawal.withdraw(owner)
                    val request =
                        executor.submit<MateException> {
                            assertThrows<MateException> {
                                when (operation) {
                                    "UPLOAD" -> upload(id)
                                    "SAVE" -> filters.save(SavePersonalBidNoticeFilterCommand(id, null, PersonalBidNoticeFilter.empty()))
                                    else -> filters.reset(ResetPersonalBidNoticeFilterCommand(id, null))
                                }
                            }
                        }
                    awaitBlockedRequest(request)
                    request
                }
            val error = requireNotNull(future).get(10, TimeUnit.SECONDS)
            assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
            assertThat(jdbc.queryForList("SELECT 1 FROM account_bid_notice_filters WHERE account_id=?", id)).isEmpty()
            assertThat(jdbc.queryForList("SELECT 1 FROM company_documents WHERE owner_account_id=?", id)).isEmpty()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `통합 심사는 원본 회원과 최초 인증자의 탈퇴만 막고 대상 회사의 일반 팀원은 허용한다`() {
        val owner = account()
        val attemptId = loginAttempt(owner.accountId)
        val member = account()
        val original = account()
        val target = company()
        val source =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO companies(type,company_name,business_number,representative_name,verification_status)
                    SELECT 'CONSTRUCTION','합성 원본 회사',business_number,'합성 대표','UNVERIFIED' FROM companies WHERE id=?
                    RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    target,
                ),
            )
        join(owner, target, CompanyPermissionPreset.ADMIN)
        join(member, target, CompanyPermissionPreset.VIEWER)
        join(original, source, CompanyPermissionPreset.ADMIN)
        jdbc.update(
            """
            INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at)
            SELECT business_number,'VERIFIED',id,?,now(),now() FROM companies WHERE id=?
            """.trimIndent(),
            source,
            target,
        )
        jdbc.update(
            """
            INSERT INTO company_merge_cases(
                business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                initiator_membership_id,revision,decision_due_at,manual_settings_decision,created_at,updated_at
            ) SELECT business_number,'CROSS_COMPANY','REVIEW_PENDING',id,?,?,?,1,now()+interval '7 days','PENDING',now(),now()
              FROM companies WHERE id=?
            """.trimIndent(),
            source,
            owner.accountId,
            requireNotNull(memberships.findActiveByAccountId(owner.accountId)).id,
            target,
        )
        listOf(owner to target, original to source).forEach { (actor, companyId) ->
            val error = assertThrows<MateException> { withdrawal.withdraw(actor) }
            assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)
            assertThat(memberships.findActiveByAccountId(actor.accountId)?.companyId).isEqualTo(companyId)
            assertThat(status("SELECT status FROM accounts WHERE id=?", actor.accountId)).isEqualTo("ACTIVE")
        }
        assertThat(jdbc.queryForList("SELECT id FROM oauth_authorization_transactions WHERE id=?", attemptId)).hasSize(1)

        withdrawal.withdraw(member)

        assertThat(memberships.findActiveByAccountId(member.accountId)).isNull()
        assertThat(status("SELECT status FROM accounts WHERE id=?", member.accountId)).isEqualTo("WITHDRAWN")
    }

    @Test
    fun `같은 회사의 구성원 검토는 최초 인증자의 탈퇴만 막고 떠난 구성원을 검토 대상에서 뺀다`() {
        val initiator = account()
        val reviewed = account()
        val companyId = company()
        join(initiator, companyId, CompanyPermissionPreset.ADMIN)
        join(reviewed, companyId, CompanyPermissionPreset.ADMIN)
        val initiatorMembership = requireNotNull(memberships.findActiveByAccountId(initiator.accountId))
        val reviewedMembership = requireNotNull(memberships.findActiveByAccountId(reviewed.accountId))
        jdbc.update(
            """
            INSERT INTO business_identities(business_number,status,verified_company_id,created_at,updated_at)
            SELECT business_number,'VERIFIED',id,now(),now() FROM companies WHERE id=?
            """.trimIndent(),
            companyId,
        )
        val caseId =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO company_merge_cases(
                        business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,
                        initiator_membership_id,revision,review_requested_by_account_id,review_requested_by_membership_id,
                        review_requested_at,manual_settings_decision,created_at,updated_at
                    ) SELECT business_number,'IN_PLACE_MEMBER_REVIEW','REVIEW_PENDING',id,id,?,?,1,?,?,now(),'NOT_APPLICABLE',now(),now()
                      FROM companies WHERE id=? RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    initiator.accountId,
                    initiatorMembership.id,
                    initiator.accountId,
                    initiatorMembership.id,
                    companyId,
                ),
            )
        jdbc.update(
            """
            INSERT INTO company_merge_member_decisions(
                case_id,verified_company_id,source_company_id,source_membership_id,source_account_id,source_position_id,
                source_position_type,source_position_name,decision,created_at,updated_at
            ) VALUES (?,?,?,?,?,?,'CUSTOM','기존 직급','PENDING',now(),now())
            """.trimIndent(),
            caseId,
            companyId,
            companyId,
            reviewedMembership.id,
            reviewed.accountId,
            reviewedMembership.positionId,
        )

        val error = assertThrows<MateException> { withdrawal.withdraw(initiator) }
        assertThat(error.errorCode).isEqualTo(CompanyMergeErrorCode.COMPANY_CHANGE_LOCKED)

        withdrawal.withdraw(reviewed)

        assertThat(status("SELECT status FROM accounts WHERE id=?", reviewed.accountId)).isEqualTo("WITHDRAWN")
        assertThat(jdbc.queryForList("SELECT 1 FROM company_merge_member_decisions WHERE case_id=?", caseId)).isEmpty()
        assertThat(jdbc.queryForObject("SELECT revision FROM company_merge_cases WHERE id=?", Long::class.java, caseId)).isEqualTo(2L)
    }

    /** 가입할 때 사업자번호만 입력한 연결을 만든다. */
    private fun connect(
        accountId: Long,
        businessNumber: String,
    ) {
        val number = BusinessNumber.of(businessNumber)
        connections.create(
            CreateAccountBusinessConnectionPersistenceCommand(
                connectionId = UUID.randomUUID(),
                enrichmentRunId = UUID.randomUUID(),
                enrichmentStepIds = CompanyProfileEnrichmentPolicy.STEP_ORDER.associateWith { UUID.randomUUID() },
                accountId = accountId,
                businessNumber = number,
                idempotencyKey = UUID.randomUUID(),
                requestDigest = CompanyOnboardingRequestDigester().digestNumberOnly(number),
                connectedAt = OffsetDateTime.now(),
            ),
        )
    }

    /** 보내는 중인 맞춤 공고 메일과 개별 관리자 알림, 사업자번호로 조회한 회사 정보를 계정마다 남긴다. */
    private fun insertCopiedProfiles(vararg accountIds: Long) {
        jdbc.update(
            """
            WITH campaign AS (
                INSERT INTO matched_bid_email_campaigns
                    (delivery_date,window_start,window_end,prepared_at,account_id_upper_bound)
                VALUES ('2001-02-02','2001-02-01 08:30+09','2001-02-02 08:30+09',now(),?) RETURNING id
            ), jobs AS (
                INSERT INTO account_matched_bid_email_jobs
                    (campaign_id,account_id,status,filter_snapshot,recommendation_queried_at,claim_token,attempt_count,created_at,updated_at)
                SELECT campaign.id,account_id,'SENDING','{"schemaVersion":1}',now(),gen_random_uuid(),2,now(),now()
                FROM campaign,unnest(?) account_id RETURNING id,account_id,claim_token
            )
            INSERT INTO matched_bid_email_attempts
                (job_id,attempt_no,token,recipient_email,payload_snapshot,status,started_at,finished_at)
            SELECT jobs.id,attempt_no,CASE attempt_no WHEN 2 THEN claim_token ELSE gen_random_uuid() END,email,
                   '{"schemaVersion":1,"cards":[{}]}',CASE attempt_no WHEN 2 THEN 'SENDING' ELSE 'TEMPORARY_NOT_ACCEPTED' END,
                   now(),CASE attempt_no WHEN 1 THEN now() END
            FROM jobs JOIN accounts ON accounts.id=jobs.account_id,generate_series(1,2) attempt_no
            """.trimIndent(),
            accountIds.max(),
            accountIds,
        )
        jdbc.update(
            """
            INSERT INTO admin_notification_dispatches
                (request_key,request_hash,target_type,account_id,target_summary,title,body,created_principal,
                 confirmed_at,completed_at,recipient_count,delivered_count,status)
            SELECT gen_random_uuid(),repeat('a',64),'ACCOUNT',id,name,'합성 제목','합성 본문','synthetic',now(),now(),1,1,'COMPLETED'
            FROM accounts WHERE id=ANY(?)
            """.trimIndent(),
            accountIds,
        )
        jdbc.update(
            """
            INSERT INTO account_business_connection_company_profiles
                (connection_id,lookup_status,company_name,representative_name,base_address,observed_at,created_at,updated_at)
            SELECT id,'REGISTERED','합성 회사','합성 대표','합성 주소',now(),now(),now()
            FROM account_business_connections WHERE account_id=ANY(?)
            """.trimIndent(),
            accountIds,
        )
    }

    private fun copiedProfiles(accountId: Long): List<List<Any?>> =
        listOf(
            """
            SELECT attempt.status,attempt.recipient_email FROM matched_bid_email_attempts attempt
            JOIN account_matched_bid_email_jobs job ON job.id=attempt.job_id WHERE job.account_id=? ORDER BY attempt.attempt_no
            """.trimIndent(),
            "SELECT target_summary FROM admin_notification_dispatches WHERE account_id=?",
            """
            SELECT profile.representative_name FROM account_business_connection_company_profiles profile
            JOIN account_business_connections connection ON connection.id=profile.connection_id WHERE connection.account_id=?
            """.trimIndent(),
        ).flatMap { sql -> jdbc.queryForList(sql, accountId).map { it.values.toList() } }

    private fun upload(accountId: Long): UUID {
        val documentId = UUID.randomUUID()
        val versionId = UUID.randomUUID()
        val now = OffsetDateTime.now()
        uploads.createOrFind(
            InitialCompanyDocumentSaveCommand(
                documentId = documentId,
                versionId = versionId,
                uploaderAccountId = accountId,
                idempotencyKey = UUID.randomUUID(),
                upload = CompanyDocumentUpload.of("BUSINESS_REGISTRATION", "document.pdf", "application/pdf", 1024, "a".repeat(64)),
                storageLocation =
                    CompanyDocumentStorageLocation(
                        "private-bucket",
                        "quarantine/company-documents/2026/08/$documentId/$versionId",
                    ),
                uploadUrlIssuedAt = now,
                uploadUrlExpiresAt = now.plusMinutes(10),
                uploadSessionExpiresAt = now.plusMinutes(30),
                createdAt = now,
            ),
        )
        return documentId
    }

    private fun awaitBlockedRequest(request: Future<*>) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        while (!waitingForThisTransaction() && System.nanoTime() < deadline && !request.isDone) Thread.sleep(20)
        assertThat(waitingForThisTransaction()).isTrue()
    }

    private fun waitingForThisTransaction(): Boolean =
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))",
            Boolean::class.java,
        ) == true

    private fun loginAttempt(accountId: Long): UUID {
        val id = UUID.randomUUID()
        jdbc.update(
            """
            INSERT INTO oauth_authorization_transactions(
                id,provider,state_digest,browser_binding_digest,nonce_digest,return_to,return_origin,status,
                issued_at,expires_at,claimed_at,completed_at,created_at,updated_at,authenticated_account_id,session_completion_expires_at
            ) VALUES (?,'GOOGLE',?,'test-binding','test-nonce','/','https://example.invalid','COMPLETED',
                      now(),now()+interval '5 minutes',now(),now(),now(),now(),?,now()+interval '2 minutes')
            """.trimIndent(),
            id,
            id.toString(),
            accountId,
        )
        return id
    }

    @Test
    fun `미소속 회원은 개인정보와 재로그인 수단을 제거하고 본인 신청과 인증 이메일 초대만 취소한다`() {
        val owner = account()
        val other = account()
        val companyId = company()
        val id = owner.accountId
        val verified = "verified-$id@example.invalid"
        jdbc.update(
            """
            INSERT INTO account_social_identities
                (account_id,provider,subject,created_at,last_authenticated_at,updated_at,last_verified_email,last_verified_email_at)
            VALUES (?,'GOOGLE',?,now(),now(),now(),?,now())
            """.trimIndent(),
            id,
            "test-$id",
            verified,
        )
        jdbc.update("INSERT INTO account_notification_settings(account_id) VALUES (?), (?)", id, other.accountId)
        jdbc.update(
            """
            WITH campaign AS (
                INSERT INTO matched_bid_email_campaigns
                    (delivery_date,window_start,window_end,prepared_at,account_id_upper_bound)
                VALUES ('2001-01-02','2001-01-01 08:30+09','2001-01-02 08:30+09',now(),?) RETURNING id
            )
            INSERT INTO account_matched_bid_email_jobs
                (campaign_id,account_id,status,filter_snapshot,recommendation_queried_at,created_at,updated_at)
            SELECT id,?,'READY','{"schemaVersion":1}',now(),now(),now() FROM campaign
            """.trimIndent(),
            id,
            id,
        )
        jdbc.update(
            """
            INSERT INTO company_membership_requests(account_id,company_id,requested_representative,status,created_at,updated_at)
            VALUES (?,?,true,'PENDING',now(),now())
            """.trimIndent(),
            id,
            companyId,
        )
        invite(companyId, other.accountId, verified)
        invite(companyId, other.accountId, "contact-${owner.loginSessionId}@example.invalid")

        withdrawal.withdraw(owner)

        val account = jdbc.queryForMap("SELECT * FROM accounts WHERE id=?", id)
        assertThat(account["status"]).isEqualTo("WITHDRAWN")
        assertThat(account["deleted_at"]).isNotNull()
        assertThat(account["email"].toString()).startsWith("withdrawn-").endsWith("@example.invalid")
        assertThat(account["name"]).isNull()
        assertThat(account["birth_date"]).isNull()
        assertThat(account["profile_image_url"]).isNull()
        val session = jdbc.queryForMap("SELECT * FROM account_login_sessions WHERE account_id=?", id)
        assertThat(session["revoke_reason"]).isEqualTo("ACCOUNT_WITHDRAWN")
        assertThat(session["refresh_token_digest"]).isNull()
        assertThat(jdbc.queryForList("SELECT id FROM account_social_identities WHERE account_id=?", id)).isEmpty()
        assertThat(jdbc.queryForList("SELECT * FROM account_notification_settings WHERE account_id=?", id)).isEmpty()
        assertThat(jdbc.queryForList("SELECT * FROM account_notification_settings WHERE account_id=?", other.accountId)).hasSize(1)
        val job = jdbc.queryForMap("SELECT status,filter_snapshot FROM account_matched_bid_email_jobs WHERE account_id=?", id)
        assertThat(job["status"]).isEqualTo("INELIGIBLE")
        assertThat(job["filter_snapshot"]).isNull()
        val request =
            jdbc.queryForMap(
                "SELECT status,completed_at >= created_at AS ordered FROM company_membership_requests WHERE account_id=?",
                id,
            )
        assertThat(request["status"]).isEqualTo("CANCELED")
        assertThat(request["ordered"]).isEqualTo(true)
        val invitations =
            jdbc.queryForList(
                "SELECT status FROM company_membership_invitations WHERE company_id=? ORDER BY id",
                String::class.java,
                companyId,
            )
        assertThat(invitations).containsExactly("CANCELED", "PENDING")
        val repeated = assertThrows<MateException> { withdrawal.withdraw(owner) }
        assertThat(repeated.errorCode).isEqualTo(AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE)
    }

    @Test
    fun `네이버 회원이 탈퇴하면 네이버 로그인 이메일로 온 대기 초대만 취소한다`() {
        val owner = account()
        val inviter = account()
        val companyId = company()
        val naverEmail = "naver-${owner.accountId}@example.invalid"
        jdbc.update(
            """
            INSERT INTO account_social_identities
                (account_id,provider,subject,created_at,last_authenticated_at,updated_at,last_verified_email,last_verified_email_at)
            VALUES (?,'NAVER',?,now(),now(),now(),?,now())
            """.trimIndent(),
            owner.accountId,
            "test-${owner.accountId}",
            naverEmail,
        )
        invite(companyId, inviter.accountId, naverEmail)
        invite(companyId, inviter.accountId, "contact-${owner.loginSessionId}@example.invalid")

        withdrawal.withdraw(owner)

        val invitations =
            jdbc.queryForList(
                "SELECT status FROM company_membership_invitations WHERE company_id=? ORDER BY id",
                String::class.java,
                companyId,
            )
        assertThat(invitations).containsExactly("CANCELED", "PENDING")
    }

    @Test
    fun `타인 세션으로 탈퇴를 시도해도 계정과 세션은 그대로 남는다`() {
        val owner = account()
        val other = account()
        val error = assertThrows<MateException> { withdrawal.withdraw(owner.copy(loginSessionId = other.loginSessionId)) }
        assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.SESSION_INVALID)
        assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("ACTIVE")
        assertThat(status("SELECT status FROM accounts WHERE id=?", other.accountId)).isEqualTo("ACTIVE")
    }

    @ParameterizedTest
    @EnumSource(CompanyPermissionPreset::class, names = ["VIEWER", "ADMIN"])
    fun `다른 관리자가 남으면 본인 소속만 종료하고 회사를 유지한다`(role: CompanyPermissionPreset) {
        val owner = account()
        val other = account()
        val companyId = company()
        join(owner, companyId, role)
        join(other, companyId, CompanyPermissionPreset.ADMIN)
        val document = verifyWithDocument(companyId, owner.accountId)
        val history = insertHistory(companyId, owner.accountId)

        withdrawal.withdraw(owner)

        assertThat(status("SELECT status FROM company_documents WHERE id=?", document)).isEqualTo("ACTIVE")
        assertThat(history(companyId)).isEqualTo(history)
        assertThat(memberships.findActiveByAccountId(owner.accountId)).isNull()
        assertThat(memberships.findActiveByAccountId(other.accountId)?.companyId).isEqualTo(companyId)
        assertThat(memberships.countActiveAdmins(companyId)).isEqualTo(1)
        assertThat(jdbc.queryForMap("SELECT deleted_at FROM companies WHERE id=?", companyId)["deleted_at"]).isNull()
    }

    @Test
    fun `팀원이 남으면 마지막 관리자 탈퇴와 소속 종료를 함께 되돌린다`() {
        val owner = account()
        val companyId = company()
        join(owner, companyId, CompanyPermissionPreset.ADMIN)
        join(account(), companyId, CompanyPermissionPreset.VIEWER)

        val error = assertThrows<MateException> { withdrawal.withdraw(owner) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
        assertThat(memberships.countActiveAdmins(companyId)).isEqualTo(1)
        assertThat(memberships.findActiveByAccountId(owner.accountId)?.companyId).isEqualTo(companyId)
        assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("ACTIVE")
        val session = jdbc.queryForMap("SELECT revoked_at FROM account_login_sessions WHERE id=?", owner.loginSessionId)
        assertThat(session["revoked_at"]).isNull()
    }

    @Test
    fun `팀원을 두고 관리자 둘이 동시에 탈퇴하면 한 명만 성공한다`() {
        val companyId = company()
        val admins = listOf(account(), account())
        admins.forEach { join(it, companyId, CompanyPermissionPreset.ADMIN) }
        join(account(), companyId, CompanyPermissionPreset.VIEWER)
        val start = CyclicBarrier(2)
        Executors.newFixedThreadPool(2).use { pool ->
            val attempts =
                admins.map { admin ->
                    pool.submit<Boolean> {
                        start.await(10, TimeUnit.SECONDS)
                        try {
                            withdrawal.withdraw(admin)
                            true
                        } catch (error: MateException) {
                            assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)
                            false
                        }
                    }
                }
            assertThat(attempts.map { it.get(20, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(true, false)
        }
        assertThat(memberships.countActiveAdmins(companyId)).isEqualTo(1)
    }

    @ParameterizedTest
    @ValueSource(strings = ["VERIFIED", "LEGACY", "UNVERIFIED"])
    fun `한 명뿐이면 회사와 계정을 함께 비활성화하고 닫힌 회사의 대표자명과 주소, 전화번호만 지운다`(verificationStatus: String) {
        val owner = account()
        val companyId = company()
        val otherCompanyId = company()
        jdbc.update(
            """
            UPDATE companies SET phone='02-0000-0000',zip_code='00000',base_address='합성 주소',detail_address='합성 상세 주소',
                logo_url='https://example.invalid/logo.png',employee_scale='합성 규모',established_year=2020 WHERE id IN (?,?)
            """.trimIndent(),
            companyId,
            otherCompanyId,
        )
        join(owner, companyId, CompanyPermissionPreset.ADMIN)
        if (verificationStatus == "VERIFIED") {
            verifyWithDocument(companyId, owner.accountId)
        } else {
            val legacy = verificationStatus == "LEGACY"
            jdbc.update("UPDATE companies SET verification_status=? WHERE id=?", verificationStatus, companyId)
            jdbc.update(
                """
                INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at)
                SELECT business_number,?,CASE WHEN ? THEN id END,CASE WHEN NOT ? THEN id END,now(),now() FROM companies WHERE id=?
                """.trimIndent(),
                if (legacy) "VERIFIED" else "UNVERIFIED",
                legacy,
                legacy,
                companyId,
            )
        }
        invite(companyId, owner.accountId, "next-$companyId@example.invalid")
        val before = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", companyId)
        assertThat(before["verification_status"]).isEqualTo(verificationStatus)
        val otherBefore = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", otherCompanyId)

        withdrawal.withdraw(owner)

        assertThat(memberships.findActiveByAccountId(owner.accountId)).isNull()
        assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("WITHDRAWN")
        val company = jdbc.queryForMap("SELECT * FROM companies WHERE id=?", companyId)
        assertThat(company["deleted_at"]).isNotNull()
        // 미인증 회사만 대표자명을 비울 수 있다.
        val erased =
            mapOf("phone" to null, "zip_code" to null, "base_address" to null, "detail_address" to null) +
                ("representative_name" to if (verificationStatus == "UNVERIFIED") null else "삭제된 정보")
        val closedAt = setOf("deleted_at", "updated_at")
        assertThat(company - closedAt).isEqualTo(before + erased - closedAt)
        assertThat(jdbc.queryForMap("SELECT * FROM companies WHERE id=?", otherCompanyId)).isEqualTo(otherBefore)
        val identity = jdbc.queryForMap("SELECT * FROM business_identities WHERE business_number=?", company["business_number"])
        assertThat(identity["verified_company_id"]).isNull()
        assertThat(identity["unverified_company_id"]).isNull()
        assertThat(identity["status"]).isEqualTo("UNVERIFIED")
        assertThat(status("SELECT status FROM company_membership_invitations WHERE company_id=?", companyId)).isEqualTo("CANCELED")
    }

    @Test
    fun `마지막 구성원이 탈퇴하면 닫힌 회사의 서류를 30일 뒤로 예약하고 이력의 개인정보를 지운다`() {
        val owner = account()
        val keeper = account()
        val closed = company()
        val kept = company()
        join(owner, closed, CompanyPermissionPreset.ADMIN)
        join(keeper, kept, CompanyPermissionPreset.ADMIN)
        val closedDocument = verifyWithDocument(closed, owner.accountId)
        val keptDocument = verifyWithDocument(kept, keeper.accountId)
        insertHistory(closed, owner.accountId)
        val keptHistory = insertHistory(kept, keeper.accountId)

        withdrawal.withdraw(owner)

        val schedule =
            jdbc.queryForMap(
                """
                SELECT document.status,document.deleted_at=company.deleted_at AS closed_together,
                       document.purge_after=company.deleted_at+interval '30 days' AS after_30_days
                FROM company_documents document JOIN companies company ON company.id=document.company_id WHERE document.id=?
                """.trimIndent(),
                closedDocument,
            )
        assertThat(schedule).isEqualTo(mapOf("status" to "DELETED", "closed_together" to true, "after_30_days" to true))
        assertThat(history(closed)).containsExactly(
            listOf("CANCELED", "erased@example.invalid", "삭제된 정보", null),
            listOf("CANCELED", "erased@example.invalid", "삭제된 정보", null),
            listOf("EXPIRED", "erased@example.invalid", "삭제된 정보", null),
            listOf("REJECTED", null, "삭제된 정보"),
            listOf("CANCELED", null, null),
        )
        assertThat(status("SELECT status FROM company_documents WHERE id=?", keptDocument)).isEqualTo("ACTIVE")
        assertThat(history(kept)).isEqualTo(keptHistory)
    }

    @Test
    fun `닫힌 회사의 서류는 30일이 되면 파일까지 지우고 같은 번호로 등록한 새 회사는 그대로 둔다`() {
        val owner = account()
        val closed = company()
        join(owner, closed, CompanyPermissionPreset.ADMIN)
        val closedDocument = verifyWithDocument(closed, owner.accountId)
        withdrawal.withdraw(owner)
        val number = requireNotNull(status("SELECT business_number FROM companies WHERE id=?", closed))
        val reopened = company(number)
        val currentDocument = verifyWithDocument(reopened, account().accountId)
        val purgeAt =
            requireNotNull(
                jdbc.queryForObject("SELECT purge_after FROM company_documents WHERE id=?", OffsetDateTime::class.java, closedDocument),
            )

        assertThat(purgeFiles(purgeAt.minusSeconds(1))).noneMatch { it.contains("$closedDocument") }
        val versions = "SELECT uploader_display_name_snapshot FROM company_document_versions WHERE document_id=?"
        assertThat(jdbc.queryForList(versions, String::class.java, closedDocument)).containsExactly("합성 회원")

        val files = purgeFiles(purgeAt)

        assertThat(files).anyMatch { it.contains("$closedDocument") }.noneMatch { it.contains("$currentDocument") }
        assertThat(status("SELECT status FROM company_documents WHERE id=?", closedDocument)).isEqualTo("PURGED")
        assertThat(jdbc.queryForList(versions, String::class.java, closedDocument)).isEmpty()
        val current =
            jdbc.queryForMap(
                """
                SELECT document.status,identity.verified_company_id,
                       identity.verified_document_version_id=document.current_version_id AS identity_kept,
                       company.verified_by_document_version_id=document.current_version_id AS evidence_kept
                FROM company_documents document JOIN companies company ON company.id=document.company_id
                JOIN business_identities identity ON identity.business_number=company.business_number WHERE document.id=?
                """.trimIndent(),
                currentDocument,
            )
        assertThat(current).isEqualTo(
            mapOf("status" to "ACTIVE", "verified_company_id" to reopened, "identity_kept" to true, "evidence_kept" to true),
        )
    }

    @Test
    fun `다른 작업이 회사 서류를 쓰는 중이면 탈퇴를 모두 되돌리고 끝난 뒤 다시 탈퇴할 수 있다`() {
        val owner = account()
        val companyId = company()
        join(owner, companyId, CompanyPermissionPreset.ADMIN)
        val document = verifyWithDocument(companyId, owner.accountId)
        val history = insertHistory(companyId, owner.accountId)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val error =
                TransactionTemplate(transactionManager).execute {
                    jdbc.queryForMap("SELECT id FROM company_documents WHERE id=? FOR UPDATE", document)
                    executor
                        .submit<MateException> { assertThrows<MateException> { withdrawal.withdraw(owner) } }
                        .get(10, TimeUnit.SECONDS)
                }
            assertThat(error?.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        } finally {
            executor.shutdownNow()
        }
        assertThat(memberships.findActiveByAccountId(owner.accountId)?.companyId).isEqualTo(companyId)
        assertThat(jdbc.queryForMap("SELECT deleted_at FROM companies WHERE id=?", companyId)["deleted_at"]).isNull()
        assertThat(history(companyId)).isEqualTo(history)

        withdrawal.withdraw(owner)

        assertThat(status("SELECT status FROM company_documents WHERE id=?", document)).isEqualTo("DELETED")
    }

    @Test
    fun `탈퇴하면 발송 이력의 이메일과 이름, 조회한 회사 정보를 지우고 다른 계정의 것은 남긴다`() {
        val owner = account()
        val other = account()
        connect(owner.accountId, "1111111119")
        connections.clearCurrent(ClearAccountBusinessConnectionPersistenceCommand(owner.accountId, OffsetDateTime.now()))
        connect(owner.accountId, "1234567891")
        connect(other.accountId, "1111111119")
        insertCopiedProfiles(owner.accountId, other.accountId)
        val kept = copiedProfiles(other.accountId)
        assertThat(copiedProfiles(owner.accountId)).describedAs("메일 시도 2건, 알림 1건, 해제한 연결까지 2건").hasSize(5)

        withdrawal.withdraw(owner)

        assertThat(copiedProfiles(owner.accountId)).containsExactly(
            listOf("TEMPORARY_NOT_ACCEPTED", "erased@example.invalid"),
            listOf("SENDING", "erased@example.invalid"),
            listOf("탈퇴한 사용자"),
        )
        assertThat(copiedProfiles(other.accountId)).hasSize(4).isEqualTo(kept)
    }

    @Test
    fun `탈퇴와 겹친 관리자 알림 발송은 탈퇴가 끝난 뒤 대상을 다시 확인해 이름을 남기지 않는다`() {
        val member = account()
        val command =
            ConfirmAdminNotificationCommand(
                UUID.randomUUID(),
                AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = member.accountId),
                AdminNotificationContent("합성 제목", "합성 본문", "/notices"),
                null,
                AdminNotificationActor("synthetic", null),
            )
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                TransactionTemplate(transactionManager).execute {
                    withdrawal.withdraw(member)
                    val request = executor.submit<Result<Any>> { runCatching { notifications.confirm(command) } }
                    awaitBlockedRequest(request)
                    request
                }
            val confirmed = requireNotNull(future).get(10, TimeUnit.SECONDS)

            assertThat(
                jdbc.queryForList(
                    "SELECT target_summary FROM admin_notification_dispatches WHERE account_id=?",
                    String::class.java,
                    member.accountId,
                ),
            ).isEmpty()
            assertThat((confirmed.exceptionOrNull() as? MateException)?.errorCode).isEqualTo(AdminNotificationErrorCode.TARGET_NOT_FOUND)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `서류 자동 확인과 잠금이 엇갈려 DB가 탈퇴를 중단하면 다시 시도해 마친다`() {
        val owner = account()
        val companyId = company()
        join(owner, companyId, CompanyPermissionPreset.ADMIN)
        verifyWithDocument(companyId, owner.accountId)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val future =
                TransactionTemplate(transactionManager).execute {
                    // 자동 확인 쪽은 교착을 늦게 살펴보게 해 DB가 항상 탈퇴를 중단하게 한다.
                    jdbc.execute("SET LOCAL deadlock_timeout = '10s'")
                    jdbc.queryForMap("SELECT id FROM companies WHERE id=? FOR UPDATE", companyId)
                    val request = executor.submit { withdrawal.withdraw(owner) }
                    awaitBlockedRequest(request)
                    jdbc.queryForMap("SELECT status FROM business_identities WHERE verified_company_id=? FOR UPDATE", companyId)
                    request
                }
            requireNotNull(future).get(10, TimeUnit.SECONDS)
            assertThat(status("SELECT status FROM accounts WHERE id=?", owner.accountId)).isEqualTo("WITHDRAWN")
        } finally {
            executor.shutdownNow()
        }
    }

    /** 회사에 귀속된 서류로 인증하고 사업자번호를 그 회사에 연결한다. */
    private fun verifyWithDocument(
        companyId: Long,
        uploader: Long,
    ): UUID {
        val documentId = upload(uploader)
        jdbc.update("UPDATE company_documents SET company_id=? WHERE id=?", companyId, documentId)
        jdbc.update(
            """
            UPDATE companies SET verification_status='VERIFIED',opening_date='2020-01-01',verified_at=now(),
                verified_by_document_version_id=(SELECT current_version_id FROM company_documents WHERE id=?) WHERE id=?
            """.trimIndent(),
            documentId,
            companyId,
        )
        jdbc.update(
            """
            INSERT INTO business_identities
                (business_number,status,verified_company_id,verified_document_version_id,verified_at,created_at,updated_at)
            SELECT business_number,'VERIFIED',id,verified_by_document_version_id,verified_at,verified_at,verified_at FROM companies WHERE id=?
            ON CONFLICT (business_number) DO UPDATE SET status='VERIFIED',verified_company_id=excluded.verified_company_id,
                verified_document_version_id=excluded.verified_document_version_id,verified_at=excluded.verified_at,
                updated_at=excluded.updated_at
            """.trimIndent(),
            companyId,
        )
        return documentId
    }

    /** 대기·만료 초대와 거절·대기 신청을 개인정보가 든 글과 함께 남긴다. */
    private fun insertHistory(
        companyId: Long,
        handler: Long,
    ): List<List<Any?>> {
        repeat(3) { invite(companyId, handler, "invitee-$it-$companyId@example.invalid") }
        jdbc.update("UPDATE company_membership_invitations SET message='합성 초대 글' WHERE company_id=?", companyId)
        jdbc.update(
            """
            UPDATE company_membership_invitations SET status='EXPIRED',token_digest=NULL,completed_at=now()
            WHERE company_id=? AND invited_email=?
            """.trimIndent(),
            companyId,
            "invitee-2-$companyId@example.invalid",
        )
        jdbc.update(
            """
            INSERT INTO company_membership_requests
                (account_id,company_id,requested_representative,message,status,decided_by_account_id,decision_at,
                 rejection_reason,created_at,updated_at,completed_at)
            VALUES (?,?,true,'합성 신청 글','REJECTED',?,now(),'합성 거절 사유',now(),now(),now()),
                   (?,?,true,'합성 신청 글','PENDING',NULL,NULL,NULL,now(),now(),NULL)
            """.trimIndent(),
            account().accountId,
            companyId,
            handler,
            account().accountId,
            companyId,
        )
        return history(companyId)
    }

    private fun history(companyId: Long): List<List<Any?>> =
        listOf(
            "SELECT status,invited_email,invitee_display_name,message FROM company_membership_invitations WHERE company_id=? ORDER BY id",
            "SELECT status,message,rejection_reason FROM company_membership_requests WHERE company_id=? ORDER BY id",
        ).flatMap { sql -> jdbc.queryForList(sql, companyId).map { it.values.toList() } }

    /** 실제 파기 작업을 지정한 시각으로 끝까지 돌리고 저장소에서 지우라고 요청한 파일 경로를 반환한다. */
    private fun purgeFiles(now: OffsetDateTime): List<String> {
        val files = mutableListOf<String>()
        val clock = Clock.fixed(now.toInstant(), ZoneOffset.UTC)
        val worker = ProcessCompanyDocumentPurgeService(purges, { files.add(it.key) }, CompanyDocumentCleanupProperties(), clock)
        while (worker.processNext()) Unit
        return files
    }

    private fun account(): AccountPrincipal {
        val session = UUID.randomUUID()
        val id =
            requireNotNull(
                jdbc.queryForObject(
                    """
                    INSERT INTO accounts(email,name,status,birth_date,profile_image_url)
                    VALUES (?,'합성 회원','ACTIVE','2001-01-01','https://example.invalid/profile') RETURNING id
                    """.trimIndent(),
                    Long::class.java,
                    "contact-$session@example.invalid",
                ),
            )
        jdbc.update(
            """
            INSERT INTO account_login_sessions
                (id,account_id,client_type,refresh_token_digest,refresh_expires_at,last_refreshed_at,created_at,updated_at)
            VALUES (?,?,'WEB',?,now()+interval '1 day',now(),now(),now())
            """.trimIndent(),
            session,
            id,
            "test-$session",
        )
        return AccountPrincipal(id, session)
    }

    private fun company(businessNumber: String = Random.nextLong(1000000000, 9999999999).toString()): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies(type,company_name,business_number,representative_name,verification_status)
                VALUES ('CONSTRUCTION','합성 회사',?,'합성 대표','LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
                businessNumber,
            ),
        )

    private fun join(
        principal: AccountPrincipal,
        companyId: Long,
        role: CompanyPermissionPreset,
    ) {
        val position =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM',?) RETURNING id",
                    Long::class.java,
                    companyId,
                    "직급-${principal.accountId}",
                ),
            )
        val now = OffsetDateTime.now()
        memberships.insert(
            CompanyMembershipInsertCommand(
                principal.accountId,
                companyId,
                position,
                CompanyPermissionPresetRegistry.permissionsFor(role),
                now,
                now,
            ),
        )
    }

    private fun invite(
        companyId: Long,
        inviter: Long,
        email: String,
    ) {
        jdbc.update(
            """
            INSERT INTO company_membership_invitations
                (company_id,invited_email,invitee_display_name,invited_by_account_id,representative,status,
                 token_digest,expires_at,created_at,updated_at)
            VALUES (?,?,'합성 초대',?,true,'PENDING',?,now()+interval '1 day',now(),now())
            """.trimIndent(),
            companyId,
            email,
            inviter,
            UUID
                .randomUUID()
                .toString()
                .replace("-", "")
                .repeat(2),
        )
    }

    private fun status(
        query: String,
        id: Any,
    ): String? = jdbc.queryForObject(query, String::class.java, id)
}
