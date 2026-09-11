package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipRemoveCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.AccountLoginSessionPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.command.AccountLoginSessionInsertCommand
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.auth.enums.AuthClientType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class CompanyMergeMembershipBoundaryIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var memberships: CompanyMembershipPort

    @Autowired private lateinit var mutations: CompanyMembershipCommandUseCase

    @Autowired private lateinit var review: ReviewCompanyMergeUseCase

    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var issuer: AccessTokenIssuerPort

    @Autowired private lateinit var sessions: AccountLoginSessionPort

    @Autowired private lateinit var clock: Clock

    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    private lateinit var fixtures: AdminRetentionFixtures

    @BeforeEach
    fun setUp() {
        jdbc.execute("TRUNCATE TABLE companies, accounts RESTART IDENTITY CASCADE")
        fixtures = AdminRetentionFixtures(jdbc, memberships, review)
    }

    @ParameterizedTest
    @CsvSource(
        "PENDING,permissions",
        "PENDING,position",
        "PENDING,remove",
        "APPROVED,permissions",
        "APPROVED,position",
        "APPROVED,remove",
        "REJECTED,permissions",
        "REJECTED,position",
        "REJECTED,remove",
    )
    @DisplayName("인증된 target 관리자의 원본 ID 일반 변경은 모든 검토 상태에서 거절되고 합치기는 계속된다")
    fun mutate_sourceMembershipInReview_preservesDatabaseAndAllowsFinalize(
        state: String,
        operation: String,
    ) {
        val f = fixture()
        if (state != "PENDING") fixtures.decide(f, CompanyPermissionPreset.VIEWER.takeIf { state == "APPROVED" })
        val token = token(f.reviewer.accountId)
        val source = current(f.sources.first().id)
        val otherPosition =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM','원본 새 직급') RETURNING id",
                    Long::class.java,
                    f.source,
                ),
            )
        val before = fixtures.snapshot()
        request(operation, token, source, otherPosition)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("CM005"))
        assertThat(fixtures.snapshot()).isEqualTo(before)
        assertThat(current(source.id).status).isEqualTo(CompanyMembershipStatus.ACTIVE)

        // 일반 API의 거절은 합치기 검토의 거절·승인 결정을 잠그거나 revision을 소비하지 않는다.
        review.decideMember(
            DecideCompanyMergeMemberCommand(
                f.reviewer.accountId,
                f.target,
                f.caseId,
                source.id,
                fixtures.revision(f),
                CompanyMergeMemberReviewDecision.REJECT,
                null,
            ),
        )
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val result = review.finalize(f.finalization(fixtures.revision(f)))
        assertThat(result.status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(result.finalizedMemberCount).isEqualTo(1)
        assertFinalizedMemberships(f)
    }

    @Test
    @DisplayName("최종화된 새 target ID에는 실제 인증 일반 변경이 적용되고 종료된 원본 ID는 복원되지 않는다")
    fun mutate_finalizedTargetMembership_appliesNormalRulesAndLeavesSourceClosed() {
        val f = fixture()
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val command = f.finalization(fixtures.revision(f))
        review.finalize(command)
        val token = token(f.reviewer.accountId)
        val joined = joined(f)
        assertThat(joined.id).isNotEqualTo(f.sources.first().id)
        assertThat(joined.companyId).isEqualTo(f.target)
        val closed = fixtures.snapshot()
        listOf("permissions", "position", "remove").forEach { operation ->
            request(operation, token, current(f.sources.first().id), f.targetPosition)
                .andExpect(status().isNotFound)
            assertThat(fixtures.snapshot()).isEqualTo(closed)
        }
        request("permissions", token, joined, f.targetPosition).andExpect(status().isOk)
        assertThat(current(joined.id).permissions.toSet()).contains(CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT)
        assertThat(current(joined.id).version).isEqualTo(joined.version + 1)
        request("position", token, current(joined.id), f.targetPosition).andExpect(status().isOk)
        assertThat(current(joined.id).positionId).isEqualTo(f.targetPosition)
        request("remove", token, current(joined.id), f.targetPosition).andExpect(status().isOk)
        assertThat(current(joined.id).status).isEqualTo(CompanyMembershipStatus.REMOVED)
        assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(1)
        val removed = fixtures.snapshot()
        review.finalize(command)
        assertThat(fixtures.snapshot()).isEqualTo(removed)
        assertThat(current(f.sources.first().id).status).isEqualTo(CompanyMembershipStatus.LEFT)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    @DisplayName("일반 제거와 최종화가 실제 회사 잠금에서 경합해도 원본 종료·신규 합류 결과를 보존한다")
    fun remove_racesFinalizeInBothLockOrders_neverEndsOrRestoresSource(finalizeFirst: Boolean) {
        val f = fixture()
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val command = f.finalization(fixtures.revision(f))
        val source = current(f.sources.first().id)
        val removal = CompanyMembershipRemoveCommand(f.reviewer.accountId, source.id, source.version)
        val holderPid = AtomicInteger()
        val waiterPid = AtomicInteger()
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val transaction = TransactionTemplate(transactionManager).apply { timeout = 20 }

        fun action(finalize: Boolean) {
            if (finalize) review.finalize(command) else mutations.remove(removal)
        }
        try {
            val holder =
                executor.submit<Result<Unit>> {
                    runCatching {
                        transaction.executeWithoutResult {
                            holderPid.set(backendPid())
                            // 첫 요청의 회사 잠금 순서를 재현한다. 최종화는 ID 순서로 두 회사, 제거는 원본 회사만 잠근다.
                            val companyIds = if (finalizeFirst) listOf(f.target, f.source).sorted() else listOf(f.source)
                            companyIds.forEach { companyId ->
                                jdbc.queryForObject("SELECT id FROM companies WHERE id=? FOR UPDATE", Long::class.java, companyId)
                            }
                            locked.countDown()
                            check(release.await(10, TimeUnit.SECONDS)) { "lock holder was not released" }
                            action(finalizeFirst)
                        }
                    }
                }
            check(locked.await(10, TimeUnit.SECONDS)) { "company lock was not acquired" }
            val waiter =
                executor.submit<Result<Unit>> {
                    runCatching {
                        transaction.executeWithoutResult {
                            waiterPid.set(backendPid())
                            action(!finalizeFirst)
                        }
                    }
                }
            await().atMost(Duration.ofSeconds(10)).untilAsserted {
                assertThat(waiterPid.get()).isPositive()
                assertThat(
                    jdbc.queryForObject(
                        "SELECT ? = ANY(pg_blocking_pids(?))",
                        Boolean::class.java,
                        holderPid.get(),
                        waiterPid.get(),
                    ),
                ).isTrue()
            }
            release.countDown()
            val holderResult = holder.get(20, TimeUnit.SECONDS)
            val waiterResult = waiter.get(20, TimeUnit.SECONDS)
            val finalized = if (finalizeFirst) holderResult else waiterResult
            val denied = if (finalizeFirst) waiterResult else holderResult
            assertThat(finalized.isSuccess).isTrue()
            assertThat(denied.exceptionOrNull()).isInstanceOf(MateException::class.java)
            val error = denied.exceptionOrNull() as MateException
            assertThat(error.errorCode).isEqualTo(
                if (finalizeFirst) CompanyErrorCode.COMPANY_NOT_FOUND else CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN,
            )
            assertFinalizedMemberships(f)
            val saved = fixtures.snapshot()
            review.finalize(command)
            assertThat(fixtures.snapshot()).isEqualTo(saved)
        } finally {
            release.countDown()
            executor.shutdownNow()
            check(executor.awaitTermination(20, TimeUnit.SECONDS)) { "membership race workers did not stop" }
        }
    }

    @Test
    @DisplayName("합치기의 선행 저장 시각이 현재 시계보다 앞서도 새 소속을 정상 제거하고 종료 순서를 보존한다")
    fun remove_finalizedMembershipWithStoredPrecedingTimeAhead_preservesLifecycle() {
        val f = fixture()
        fixtures.decide(f, CompanyPermissionPreset.VIEWER)
        val command = f.finalization(fixtures.revision(f))
        val preceding = OffsetDateTime.now(clock).plusHours(1).truncatedTo(ChronoUnit.MICROS)
        val companyTimes =
            jdbc.queryForObject(
                "SELECT created_at,updated_at FROM companies WHERE id=?",
                { row, _ ->
                    row.getObject("created_at", OffsetDateTime::class.java).toInstant() to
                        row.getObject("updated_at", OffsetDateTime::class.java).toInstant()
                },
                f.source,
            )!!
        assertThat(preceding.toInstant()).isAfterOrEqualTo(companyTimes.first).isAfterOrEqualTo(companyTimes.second)
        // 실제 종료할 원본 회사의 선행 기록만 준비한다. 합류 시각은 실제 합치기에서 만들어야 한다.
        assertThat(jdbc.update("UPDATE companies SET updated_at=? WHERE id=?", preceding, f.source)).isEqualTo(1)
        val savedPreceding =
            jdbc.queryForObject("SELECT updated_at FROM companies WHERE id=?", OffsetDateTime::class.java, f.source)!!
        assertThat(savedPreceding.toInstant()).isEqualTo(preceding.toInstant())
        assertThat(savedPreceding.nano % 1_000).isZero()

        val finalized = review.finalize(command)
        assertThat(finalized.status).isEqualTo(CompanyMergeCaseStatus.FINALIZED)
        assertThat(finalized.finalizedMemberCount).isEqualTo(1)
        assertFinalizedMemberships(f)
        val member = joined(f)
        assertThat(member.id).isNotEqualTo(f.sources.first().id)
        assertThat(member.companyId).isEqualTo(f.target)
        assertThat(member.accountId).isEqualTo(f.sources.first().accountId)
        assertThat(member.joinedAt.toInstant()).isEqualTo(preceding.toInstant())
        assertThat(member.createdAt.toInstant()).isEqualTo(preceding.toInstant())
        assertThat(member.updatedAt.toInstant()).isEqualTo(preceding.toInstant())
        assertThat(
            jdbc.queryForObject("SELECT deleted_at FROM companies WHERE id=?", OffsetDateTime::class.java, f.source)!!.toInstant(),
        ).isEqualTo(preceding.toInstant())
        assertThat(
            jdbc
                .queryForObject("SELECT finalized_at FROM company_merge_cases WHERE id=?", OffsetDateTime::class.java, f.caseId)!!
                .toInstant(),
        ).isEqualTo(preceding.toInstant())

        val token = token(f.reviewer.accountId)
        assertThat(clock.instant())
            .describedAs("before removal: application clock precedes stored joinedAt")
            .isBefore(member.joinedAt.toInstant())
        val removal = request("remove", token, member, f.targetPosition)
        assertThat(clock.instant())
            .describedAs("after removal: application clock precedes stored joinedAt")
            .isBefore(member.joinedAt.toInstant())
        removal.andExpect(status().isOk)

        val removed = current(member.id)
        assertThat(removed.status).isEqualTo(CompanyMembershipStatus.REMOVED)
        assertThat(removed.endedAt!!.toInstant()).isEqualTo(preceding.toInstant())
        assertThat(removed.updatedAt.toInstant()).isEqualTo(preceding.toInstant())
        assertThat(removed.joinedAt.toInstant()).isEqualTo(member.joinedAt.toInstant())
        assertThat(removed.createdAt.toInstant()).isEqualTo(member.createdAt.toInstant())
        assertThat(removed.version).isEqualTo(member.version + 1)
        assertThat(removed.endedByAccountId).isEqualTo(f.reviewer.accountId)
        assertThat(removed.accountId).isEqualTo(member.accountId)
        assertThat(removed.companyId).isEqualTo(member.companyId)
        assertThat(memberships.countActiveAdmins(f.target)).isEqualTo(1)
        f.sources.forEach { assertThat(current(it.id).status).isEqualTo(CompanyMembershipStatus.LEFT) }
        val beforeReplay = fixtures.snapshot()
        request("remove", token, removed, f.targetPosition).andExpect(status().isOk)
        review.finalize(command)
        assertThat(fixtures.snapshot() == beforeReplay).describedAs("replays preserve persisted state and timestamps").isTrue()
    }

    private fun fixture(): AdminRetentionFixture =
        fixtures.create(cross = true).also { f ->
            // 현재 인증 회사 경계를 사용한다. 문서 상세가 파기되어도 인증 이력이 유지되는 유효 상태다.
            jdbc.update(
                "UPDATE companies SET verification_status='VERIFIED',opening_date=DATE '2020-01-01'," +
                    "verified_at=created_at,verification_evidence_purged_at=created_at WHERE id=?",
                f.target,
            )
            jdbc.update(
                "UPDATE business_identities SET verified_at=created_at,verification_evidence_purged_at=created_at " +
                    "WHERE verified_company_id=?",
                f.target,
            )
            // 검토 시작 시 VIEWER였던 초기 상태만 구성한다. 열린 사건의 원본 변경은 실제 서비스에서 잠긴다.
            jdbc.update(
                "DELETE FROM company_membership_permissions WHERE membership_id=? AND permission_code NOT IN (?,?)",
                f.sources.first().id,
                "COMPANY_INFORMATION_VIEW",
                "COMPANY_MEMBER_LIST_VIEW",
            )
        }

    private fun request(
        operation: String,
        token: String,
        member: CompanyMembershipRecord,
        positionId: Long,
    ): ResultActions {
        val base = "/api/v1/company-memberships/${member.id}"
        val request =
            when (operation) {
                "permissions" ->
                    patch("$base/permissions").content(
                        """{"expectedVersion":${member.version},"permissionCodes":["COMPANY_INFORMATION_VIEW","COMPANY_MEMBER_LIST_VIEW","COMPANY_MEMBER_PROFILE_EDIT"]}""",
                    )
                "position" -> patch("$base/position").content("""{"expectedVersion":${member.version},"positionId":$positionId}""")
                else -> delete(base).queryParam("expectedVersion", member.version.toString())
            }
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer $token").contentType(MediaType.APPLICATION_JSON))
    }

    private fun token(accountId: Long): String {
        val now = OffsetDateTime.now(clock)
        val id = UUID.randomUUID()
        sessions.insert(
            AccountLoginSessionInsertCommand(
                id,
                accountId,
                AuthClientType.WEB,
                "synthetic-session-digest-$id",
                now.plusHours(1),
                now,
                null,
                null,
                null,
                now,
            ),
        )
        return issuer.issue(AccessTokenIssueCommand(accountId, id, now)).value
    }

    private fun backendPid(): Int {
        jdbc.execute("SET LOCAL lock_timeout='15s'")
        jdbc.execute("SET LOCAL statement_timeout='15s'")
        return requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java))
    }

    private fun current(id: Long): CompanyMembershipRecord = requireNotNull(memberships.findById(id))

    private fun joined(f: AdminRetentionFixture): CompanyMembershipRecord =
        current(
            requireNotNull(
                jdbc.queryForObject(
                    "SELECT id FROM company_memberships WHERE company_id=? AND account_id=?",
                    Long::class.java,
                    f.target,
                    f.sources.first().accountId,
                ),
            ),
        )

    private fun assertFinalizedMemberships(f: AdminRetentionFixture) {
        f.sources.forEach { assertThat(current(it.id).status).isEqualTo(CompanyMembershipStatus.LEFT) }
        assertThat(joined(f).status).isEqualTo(CompanyMembershipStatus.ACTIVE)
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_memberships WHERE company_id=? AND account_id IN (?,?)",
                Int::class.java,
                f.target,
                f.sources.first().accountId,
                f.sources.last().accountId,
            ),
        ).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT status FROM company_merge_cases WHERE id=?", String::class.java, f.caseId))
            .isEqualTo("FINALIZED")
    }
}
