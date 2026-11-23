package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.SharedPostgresTestServers
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import java.time.OffsetDateTime
import java.util.UUID

class CompanyMergeProposalMigrationTest {
    private lateinit var jdbc: JdbcTemplate
    private val now = OffsetDateTime.parse("2026-09-01T00:00:00Z")

    @BeforeEach
    fun setUp() {
        SharedPostgresTestServers.migration.resetMigrationDatabase(104)
        jdbc = JdbcTemplate(DriverManagerDataSource(server.jdbcUrl, server.username, server.password))
    }

    @Test
    fun `V105는 실제 source 신청과 기존 IN_PLACE만 backfill하고 구버전 writer를 허용한다`() {
        val requested = fixture("7100000001", requested = true)
        val unrequested = fixture("7100000002")
        val inPlace = fixture("7100000003", requested = true, inPlace = true)
        migrate()
        assertThat(row(requested)).containsEntry("review_open_origin", "SOURCE_REQUEST")
        assertThat(row(inPlace)).containsEntry("review_open_origin", "IN_PLACE_REGISTRATION")
        assertThat(row(unrequested)).containsEntry("review_open_origin", null).containsEntry("review_opened_at", null)
        assertThat(
            jdbc.queryForObject(
                "SELECT review_opened_at=review_requested_at FROM company_merge_cases WHERE id=?",
                Boolean::class.java,
                requested,
            ),
        ).isTrue()
        val legacyWrite = fixture("7100000004", requested = true)
        assertThat(row(legacyWrite)).containsEntry("review_open_origin", null)
        assertThat(
            jdbc.queryForObject(
                "SELECT review_requested_at IS NOT NULL FROM company_merge_cases WHERE id=?",
                Boolean::class.java,
                legacyWrite,
            ),
        ).isTrue()
    }

    @Test
    fun `V105는 제안 nullable 묶음 회사 소속 FK 잘못된 기한과 허위 timeout 응답을 거부한다`() {
        val id = fixture("7100000011")
        migrate()
        fails("UPDATE company_merge_cases SET proposed_at=? WHERE id=?", now, id)
        proposal(id)
        fails("UPDATE company_merge_cases SET proposal_response_due_at=proposed_at WHERE id=?", id)
        fails(
            "UPDATE company_merge_cases SET proposed_by_membership_id=(SELECT id FROM company_memberships WHERE company_id=source_company_id) WHERE id=?",
            id,
        )
        fails("UPDATE company_merge_cases SET review_open_origin='TARGET_PROPOSAL_TIMEOUT',review_opened_at=proposed_at WHERE id=?", id)
        fails("UPDATE company_merge_cases SET proposal_response_decision='ACCEPT' WHERE id=?", id)
        fails(
            "UPDATE company_merge_cases SET proposal_response_decision='ACCEPT',proposal_responded_by_account_id=initiated_by_account_id,proposal_responded_by_membership_id=initiator_membership_id,proposal_responded_at=proposed_at WHERE id=?",
            id,
        )
        jdbc.update(
            "UPDATE company_merge_cases SET review_open_origin='TARGET_PROPOSAL_TIMEOUT',review_opened_at=proposal_response_due_at WHERE id=?",
            id,
        )
        assertThat(row(id)).containsEntry("review_open_origin", "TARGET_PROPOSAL_TIMEOUT")
        assertThat(
            jdbc.queryForObject(
                "SELECT review_requested_at IS NULL AND proposal_responded_by_account_id IS NULL FROM company_merge_cases WHERE id=?",
                Boolean::class.java,
                id,
            ),
        ).isTrue()
    }

    @Test
    fun `V105는 응답 마감 정각과 빈 거절 사유를 거부하고 유효한 과거 응답을 보존한다`() {
        val id = fixture("7100000021")
        migrate()
        proposal(id)
        val source =
            jdbc.queryForMap(
                "SELECT m.id,m.account_id FROM company_memberships m JOIN company_merge_cases c ON c.source_company_id=m.company_id WHERE c.id=?",
                id,
            )
        fails(
            "UPDATE company_merge_cases SET proposal_response_decision='DECLINE',proposal_responded_by_account_id=?,proposal_responded_by_membership_id=?,proposal_responded_at=proposal_response_due_at,proposal_decline_reason='거절' WHERE id=?",
            source["account_id"]!!,
            source["id"]!!,
            id,
        )
        fails(
            "UPDATE company_merge_cases SET proposal_response_decision='DECLINE',proposal_responded_by_account_id=?,proposal_responded_by_membership_id=?,proposal_responded_at=proposed_at,proposal_decline_reason=' ' WHERE id=?",
            source["account_id"]!!,
            source["id"]!!,
            id,
        )
        jdbc.update(
            "UPDATE company_merge_cases SET proposal_response_decision='DECLINE',proposal_responded_by_account_id=?,proposal_responded_by_membership_id=?,proposal_responded_at=proposed_at,proposal_decline_reason='거절',review_opened_at=proposed_at,review_open_origin='ADMIN_REVIEW_REQUIRED' WHERE id=?",
            source["account_id"],
            source["id"],
            id,
        )
        assertThat(
            jdbc.queryForMap(
                "SELECT status,proposal_response_decision,proposal_decline_reason,review_open_origin FROM company_merge_cases WHERE id=?",
                id,
            ),
        ).containsEntry("status", "REVIEW_PENDING")
            .containsEntry("proposal_response_decision", "DECLINE")
            .containsEntry("proposal_decline_reason", "거절")
            .containsEntry("review_open_origin", "ADMIN_REVIEW_REQUIRED")
    }

    @Test
    fun `V137 기존 신청과 제안의 회차를 복원하면서 기한과 기존 검토를 보존한다`() {
        migrate("136")
        val request = fixture("7100000137", requested = true)
        val activeProposal = fixture("7100000138")
        val supersededProposal = fixture("7100000139", requested = true)
        val inPlace = fixture("7100000140", requested = true, inPlace = true)
        val noAttempt = fixture("7100000141")
        proposal(activeProposal)
        proposal(supersededProposal)
        jdbc.update(
            """
            UPDATE company_merge_cases
            SET review_opened_at=review_requested_at, review_open_origin='SOURCE_REQUEST'
            WHERE id IN (?, ?)
            """.trimIndent(),
            request,
            supersededProposal,
        )
        val cases = listOf(request, activeProposal, supersededProposal, inPlace, noAttempt)
        val before = cases.associateWith(::preRoundCase)
        val notifications = jdbc.queryForObject("SELECT count(*) FROM account_notifications", Long::class.java)

        migrate("137")

        assertThat(cases.associateWith(::preRoundCase)).isEqualTo(before)
        assertThat(attachedRound(request, "REQUEST"))
            .containsEntry("state", "ACTIVE")
            .containsEntry("sent_by_account_id", before.getValue(request)["review_requested_by_account_id"])
            .containsEntry("sent_by_membership_id", before.getValue(request)["review_requested_by_membership_id"])
        assertThat(attachedRound(activeProposal, "PROPOSAL"))
            .containsEntry("state", "ACTIVE")
            .containsEntry("sent_by_account_id", before.getValue(activeProposal)["proposed_by_account_id"])
            .containsEntry("sent_by_membership_id", before.getValue(activeProposal)["proposed_by_membership_id"])
        assertThat(attachedRound(supersededProposal, "REQUEST")).containsEntry("state", "ACTIVE")
        assertThat(attachedRound(supersededProposal, "PROPOSAL"))
            .containsEntry("state", "SUPERSEDED")
            .containsEntry("closed_at", before.getValue(supersededProposal)["review_opened_at"])
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM company_merge_send_rounds WHERE case_id IN (?, ?)",
                Long::class.java,
                inPlace,
                noAttempt,
            ),
        ).isZero()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM company_merge_send_rounds", Long::class.java)).isEqualTo(4L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account_notifications", Long::class.java)).isEqualTo(notifications)
    }

    private fun preRoundCase(id: Long) =
        jdbc.queryForMap(
            """
            SELECT id, revision, status, decision_due_at, proposal_response_due_at, review_opened_at, review_open_origin,
                   review_requested_at, review_requested_by_account_id, review_requested_by_membership_id,
                   proposed_at, proposed_by_account_id, proposed_by_membership_id
            FROM company_merge_cases WHERE id=?
            """.trimIndent(),
            id,
        )

    private fun attachedRound(
        caseId: Long,
        kind: String,
    ) = jdbc.queryForMap(
        """
        SELECT r.state, r.sent_by_account_id, r.sent_by_membership_id, r.closed_at
        FROM company_merge_send_rounds r JOIN company_merge_cases c ON c.id=r.case_id
        WHERE c.id=? AND r.kind=? AND
          ((r.kind='REQUEST' AND r.id=c.request_round_id AND r.state=c.request_round_state) OR
           (r.kind='PROPOSAL' AND r.id=c.proposal_round_id AND r.state=c.proposal_round_state))
        """.trimIndent(),
        caseId,
        kind,
    )

    @Test
    fun `V137은 다른 사건이나 종류의 회차 연결과 부분 종료 기록을 거절한다`() {
        migrate("136")
        val first = fixture("7100000035", requested = true)
        val second = fixture("7100000036", requested = true)
        proposal(first)
        migrate("137")
        val firstRound =
            requireNotNull(
                jdbc.queryForObject("SELECT request_round_id FROM company_merge_cases WHERE id=?", Long::class.java, first),
            )
        val proposalRound =
            requireNotNull(
                jdbc.queryForObject("SELECT proposal_round_id FROM company_merge_cases WHERE id=?", Long::class.java, first),
            )
        fails("UPDATE company_merge_cases SET request_round_id=? WHERE id=?", firstRound, second)
        fails("UPDATE company_merge_cases SET request_round_state=NULL WHERE id=?", first)
        fails("UPDATE company_merge_send_rounds SET state='EXPIRED' WHERE id=?", firstRound)
        fails(
            "UPDATE company_merge_send_rounds SET withdrawn_by_account_id=sent_by_account_id WHERE id=?",
            firstRound,
        )
        val setPrior =
            "UPDATE company_merge_send_rounds SET previous_round_id=?, command_id=?, command_revision=? WHERE id=?"
        fails(setPrior, proposalRound, UUID.randomUUID(), 1L, firstRound)
        fails(
            "UPDATE company_merge_send_rounds SET previous_round_id=?, command_id=? WHERE id=?",
            firstRound,
            UUID.randomUUID(),
            firstRound,
        )
    }

    private fun fails(
        sql: String,
        vararg args: Any,
    ) {
        assertThatThrownBy { jdbc.update(sql, *args) }.isInstanceOf(DataAccessException::class.java)
    }

    private fun row(id: Long) = jdbc.queryForMap("SELECT review_open_origin,review_opened_at FROM company_merge_cases WHERE id=?", id)

    private fun proposal(id: Long) {
        jdbc.update(
            "UPDATE company_merge_cases SET proposed_by_account_id=initiated_by_account_id,proposed_by_membership_id=initiator_membership_id,proposed_at=?,proposal_response_due_at=? WHERE id=?",
            now,
            now.plusDays(7),
            id,
        )
    }

    private fun fixture(
        number: String,
        requested: Boolean = false,
        inPlace: Boolean = false,
    ): Long {
        fun company(status: String): Long =
            requireNotNull(
                jdbc.queryForObject(
                    "INSERT INTO companies(type,company_name,business_number,verification_status,representative_name) VALUES ('CONSTRUCTION','migration',?,?,'대표자') RETURNING id",
                    Long::class.java,
                    number,
                    status,
                ),
            )

        fun member(companyId: Long): Pair<Long, Long> {
            val accountId =
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO accounts(email,name,status) VALUES (?,'migration','ACTIVE') RETURNING id",
                        Long::class.java,
                        "${UUID.randomUUID()}@example.com",
                    ),
                )
            val positionId =
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM','사원') RETURNING id",
                        Long::class.java,
                        companyId,
                    ),
                )
            val memberId =
                requireNotNull(
                    jdbc.queryForObject(
                        "INSERT INTO company_memberships(account_id,company_id,position_id,status,joined_at,created_at,updated_at) VALUES (?,?,?,'ACTIVE',?,?,?) RETURNING id",
                        Long::class.java,
                        accountId,
                        companyId,
                        positionId,
                        now,
                        now,
                        now,
                    ),
                )
            return accountId to memberId
        }
        val target = company("LEGACY")
        val source = if (inPlace) target else company("UNVERIFIED")
        val actor = member(target)
        val sourceActor = if (inPlace) actor else member(source)
        jdbc
            .update(
                "INSERT INTO business_identities(business_number,status,verified_company_id,unverified_company_id,created_at,updated_at) VALUES (?,'VERIFIED',?,?,?,?)",
                number,
                target,
                source
                    .takeUnless {
                        inPlace
                    },
                now,
                now,
            )
        return requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO company_merge_cases(business_number,type,status,verified_company_id,source_company_id,initiated_by_account_id,initiator_membership_id,revision,decision_due_at,manual_settings_decision,review_requested_by_account_id,review_requested_by_membership_id,review_requested_at,created_at,updated_at)
                VALUES (?,?,'REVIEW_PENDING',?,?,?,?,1,?,?,?,?,?,?,?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                number,
                if (inPlace) "IN_PLACE_MEMBER_REVIEW" else "CROSS_COMPANY",
                target,
                source,
                actor.first,
                actor.second,
                now.plusDays(7).takeUnless { inPlace },
                if (inPlace) "NOT_APPLICABLE" else "SKIP",
                sourceActor.first.takeIf {
                    requested
                },
                sourceActor.second.takeIf { requested },
                now.takeIf { requested },
                now,
                now,
            ),
        )
    }

    private fun migrate(version: String = "107") {
        Flyway
            .configure()
            .dataSource(server.jdbcUrl, server.username, server.password)
            .locations("classpath:db/migration")
            .target(MigrationVersion.fromVersion(version))
            .load()
            .migrate()
    }

    private companion object {
        val server = SharedPostgresTestServers.migration.container
    }
}
