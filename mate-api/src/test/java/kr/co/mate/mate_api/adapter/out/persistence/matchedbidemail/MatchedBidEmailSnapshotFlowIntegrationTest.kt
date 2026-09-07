package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterUseCase
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ResetPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.SavePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.DeliverMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailDeliveryLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailPreparationLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailProcessLimits
import kr.co.mate.mate_api.application.port.input.matchedbidemail.PrepareMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ProcessMatchedBidEmailUseCase
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailDatabaseLimits
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailPort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailMailResult
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailPayload
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailOrigin
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailSendOutcome
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailWindow
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** 필터 service와 회사·준비·전달 DB 흐름은 실제 bean이며, SMTP만 기록용 외부 경계로 대체한다. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, MatchedBidEmailSnapshotFlowIntegrationTest.Configuration::class)
@Timeout(30)
class MatchedBidEmailSnapshotFlowIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var filters: PersonalBidNoticeFilterUseCase

    @Autowired private lateinit var settings: ChangeMatchedBidEmailSettingUseCase

    @Autowired private lateinit var preparation: PrepareMatchedBidEmailUseCase

    @Autowired private lateinit var delivery: DeliverMatchedBidEmailUseCase

    @Autowired private lateinit var process: ProcessMatchedBidEmailUseCase

    @Autowired private lateinit var serializer: MatchedBidEmailSnapshotSerializer

    @Autowired private lateinit var clock: MutableClock

    @Autowired private lateinit var mail: RecordingMail
    private val window = MatchedBidEmailWindow(LocalDate.parse("2026-09-06"))
    private val database = MatchedBidEmailDatabaseLimits(Duration.ofSeconds(6), Duration.ofSeconds(2))
    private val origin = MatchedBidEmailOrigin("https://example.com")
    private val sender = Email.of("sender@example.com")

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE accounts,companies,bid_notices RESTART IDENTITY CASCADE")
        jdbc.execute("TRUNCATE matched_bid_email_campaigns RESTART IDENTITY CASCADE")
        clock.now.set(window.end.plusSeconds(60))
        mail.calls.clear()
        mail.outcome = MatchedBidEmailSendOutcome.ACCEPTED
    }

    @ParameterizedTest
    @ValueSource(strings = ["SAVED", "COMPANY_DEFAULT", "EMPTY_DEFAULT", "RESET"])
    fun prepare_realFilterPrecedence_persistsExplicitExpectedSet(mode: String) {
        val owner = account()
        if (mode != "EMPTY_DEFAULT") company(owner)
        val cheap = notice("하한 공고", BidType.CONSTRUCTION, 99999999)
        val expensive = notice("상한 공고", BidType.CONSTRUCTION, 100000000)
        val expectedFilter =
            when (mode) {
                "SAVED" -> PersonalBidNoticeFilter(amountType = PersonalBidNoticeAmountType.ESTIMATED_PRICE, amountMin = 100000000)
                "COMPANY_DEFAULT" -> PersonalBidNoticeFilter(amountType = PersonalBidNoticeAmountType.ESTIMATED_PRICE, amountMax = 99999999)
                else -> PersonalBidNoticeFilter.empty()
            }
        if (mode == "SAVED") filters.save(SavePersonalBidNoticeFilterCommand(owner, null, expectedFilter))
        if (mode == "RESET") filters.reset(ResetPersonalBidNoticeFilterCommand(owner, null))
        val expectedSource = if (mode == "RESET") PersonalBidNoticeFilterSource.SAVED else PersonalBidNoticeFilterSource.valueOf(mode)
        assertThat(filters.get(owner).filter).isEqualTo(expectedFilter)
        assertThat(filters.get(owner).source).isEqualTo(expectedSource)
        val result = preparation.prepare(preparationLimits())
        assertThat(result.failed).isZero()
        assertThat(result.prepared).isEqualTo(1)
        val job = job(owner, requireNotNull(result.campaignId))
        val snapshot = serializer.readFilter(filterJson(job))
        assertThat(snapshot.filter).isEqualTo(expectedFilter)
        assertThat(snapshot.source).isEqualTo(expectedSource)
        assertThat(snapshot.version).isEqualTo(if (mode == "SAVED" || mode == "RESET") 1L else null)
        val expected =
            when (mode) {
                "SAVED" -> listOf(expensive)
                "COMPANY_DEFAULT" -> listOf(cheap)
                else -> listOf(cheap, expensive)
            }
        assertThat(cards(job)).containsExactlyInAnyOrderElementsOf(expected)
        assertThat(status(job)).isEqualTo("READY")
        assertThat(delivery.deliver(deliveryLimits()).recorded).isEqualTo(1)
        assertThat(mail.calls.single().cards).containsExactlyInAnyOrderElementsOf(expected)
    }

    @Test
    fun deliver_changedFilterCompanyAndNotice_preservesSnapshotOnRetryAndUsesNewFilterNextWindow() {
        val owner = account()
        val company = company(owner)
        val original = notice("저장 당시 본문", BidType.CONSTRUCTION, 90000000)
        notice("원래 제외 공고", BidType.SERVICE, 90000000)
        filters.save(SavePersonalBidNoticeFilterCommand(owner, null, PersonalBidNoticeFilter(bidTypes = setOf(BidType.CONSTRUCTION))))
        val first = preparation.prepare(preparationLimits())
        assertThat(first.failed).isZero()
        val firstJob = job(owner, requireNotNull(first.campaignId))
        assertThat(cards(firstJob)).containsExactly(original)
        val frozenFilter = filterJson(firstJob)
        val frozenRows = itemRows(firstJob)
        val queriedAt =
            jdbc.queryForObject(
                "SELECT recommendation_queried_at FROM account_matched_bid_email_jobs WHERE id=?",
                java.time.OffsetDateTime::class.java,
                firstJob,
            )
        val nextFilter = PersonalBidNoticeFilter(bidTypes = setOf(BidType.SERVICE))
        filters.save(SavePersonalBidNoticeFilterCommand(owner, 1, nextFilter))
        jdbc.update("UPDATE companies SET preferred_bid_notice_amount_range='AT_LEAST_5_BILLION' WHERE id=?", company)
        jdbc.update(
            "UPDATE bid_notices SET notice_name='현재 수정 본문',estimated_price=1,demand_agency_name='현재 기관' WHERE id=?",
            original.bidNoticeId,
        )
        mail.outcome = MatchedBidEmailSendOutcome.TEMPORARY_NOT_ACCEPTED
        assertThat(delivery.deliver(deliveryLimits()).recorded).isEqualTo(1)
        assertThat(status(firstJob)).isEqualTo("RETRY_WAIT")
        clock.now.set(clock.instant().plusSeconds(30))
        mail.outcome = MatchedBidEmailSendOutcome.ACCEPTED
        assertThat(delivery.deliver(deliveryLimits()).recorded).isEqualTo(1)
        assertThat(mail.calls).hasSize(2)
        mail.calls.forEach { assertThat(it.cards).containsExactly(original) }
        assertThat(filterJson(firstJob)).isEqualTo(frozenFilter)
        assertThat(itemRows(firstJob)).isEqualTo(frozenRows)
        assertThat(
            jdbc.queryForObject(
                "SELECT recommendation_queried_at FROM account_matched_bid_email_jobs WHERE id=?",
                java.time.OffsetDateTime::class.java,
                firstJob,
            ),
        ).isEqualTo(queriedAt)
        assertThat(
            jdbc.queryForList(
                "SELECT status FROM matched_bid_email_attempts WHERE job_id=? ORDER BY attempt_no",
                String::class.java,
                firstJob,
            ),
        ).containsExactly("TEMPORARY_NOT_ACCEPTED", "ACCEPTED")
        val nextWindow = MatchedBidEmailWindow(window.deliveryDate.plusDays(1))
        clock.now.set(nextWindow.end.plusSeconds(60))
        val next = notice("다음 회차 서비스", BidType.SERVICE, 90000000, nextWindow.end.minusSeconds(60))
        notice("다음 회차 제외 공사", BidType.CONSTRUCTION, 90000000, nextWindow.end.minusSeconds(60))
        val result = process.process(command())
        assertThat(result.preparationFailed).isZero()
        assertThat(result.stageFailed).isZero()
        assertThat(result.started).isEqualTo(1)
        assertThat(mail.calls).hasSize(3)
        assertThat(mail.calls.last().cards).containsExactly(next)
        val nextJob =
            jdbc.queryForObject(
                "SELECT id FROM account_matched_bid_email_jobs WHERE account_id=? AND id<>?",
                Long::class.java,
                owner,
                firstJob,
            )!!
        assertThat(serializer.readFilter(filterJson(nextJob)).filter).isEqualTo(nextFilter)
        assertThat(serializer.readFilter(filterJson(nextJob)).version).isEqualTo(2L)
        assertThat(status(firstJob)).isEqualTo("SENT")
        assertThat(process.process(command()).started).isZero()
        assertThat(mail.calls).hasSize(3)
    }

    @Test
    fun process_existingReadyConsumesSharedDeliveryCount_beforeNewPreparation() {
        val firstOwner = account()
        val secondOwner = account()
        val expected = notice("공통 후보", BidType.CONSTRUCTION, 100)
        val prepared = preparation.prepare(preparationLimits(1))
        assertThat(prepared.prepared).isEqualTo(1)
        val campaign = requireNotNull(prepared.campaignId)
        val ready = job(firstOwner, campaign)
        val pending = job(secondOwner, campaign)
        assertThat(status(ready)).isEqualTo("READY")
        assertThat(status(pending)).isEqualTo("PENDING")
        val result = process.process(command(1))
        assertThat(result.started).isEqualTo(1)
        assertThat(result.prepared).isEqualTo(1)
        assertThat(result.stageFailed).isZero()
        assertThat(status(ready)).isEqualTo("SENT")
        assertThat(status(pending)).isEqualTo("READY")
        assertThat(
            mail.calls
                .single()
                .recipient.value,
        ).isEqualTo("owner$firstOwner@example.com")
        assertThat(mail.calls.single().cards).containsExactly(expected)
        assertThat(process.process(command(1)).started).isEqualTo(1)
        assertThat(
            mail.calls
                .last()
                .recipient.value,
        ).isEqualTo("owner$secondOwner@example.com")
        assertThat(process.process(command(1)).started).isZero()
        assertThat(mail.calls).hasSize(2)
    }

    private fun account(): Long {
        val id =
            jdbc.queryForObject(
                "INSERT INTO accounts(email,status) VALUES (?,'ACTIVE') RETURNING id",
                Long::class.java,
                "${UUID.randomUUID()}@example.com",
            )!!
        jdbc.update("UPDATE accounts SET email=? WHERE id=?", "owner$id@example.com", id)
        settings.change(ChangeMatchedBidEmailSettingCommand(id, true))
        return id
    }

    private fun company(owner: Long): Long {
        val id =
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,preferred_bid_notice_amount_range,region_id) VALUES ('CLIENT','격리 회사','1234567890','격리 대표','LEGACY','BELOW_100_MILLION',NULL) RETURNING id",
                Long::class.java,
            )!!
        val position =
            jdbc.queryForObject(
                "INSERT INTO company_positions(company_id,type,name) VALUES (?,'CUSTOM','격리 직원') RETURNING id",
                Long::class.java,
                id,
            )!!
        jdbc.update(
            "INSERT INTO company_memberships(account_id,company_id,position_id,status,joined_at) VALUES (?,?,?,'ACTIVE',?)",
            owner,
            id,
            position,
            clock.instant().atOffset(ZoneOffset.UTC),
        )
        CompanyPermissionPresetRegistry.viewerPermissions.forEach { permission ->
            jdbc.update(
                "INSERT INTO company_membership_permissions(membership_id,permission_code,created_at) SELECT id,?,? FROM company_memberships WHERE account_id=?",
                permission.name,
                clock.instant().atOffset(ZoneOffset.UTC),
                owner,
            )
        }
        return id
    }

    /** 명시 expected card도 fixture 입력만으로 구성하며 production 변환을 oracle로 사용하지 않는다. */
    private fun notice(
        title: String,
        type: BidType,
        estimate: Long,
        firstAvailable: Instant = window.end.minusSeconds(60),
    ): MatchedBidEmailCard {
        val closes = firstAvailable.plusSeconds(864000)
        val id =
            jdbc.queryForObject(
                "INSERT INTO bid_notices(bid_ntce_no,bid_ntce_ord,notice_name,bid_type,status,estimated_price,bid_end_date,notice_published_at) VALUES (?,'000',?,?,'NORMAL',?,?,'2020-01-01T00:00:00Z') RETURNING id",
                Long::class.java,
                UUID.randomUUID().toString().take(20),
                title,
                type.name,
                estimate,
                closes.atOffset(ZoneOffset.UTC),
            )!!
        jdbc.update(
            "INSERT INTO bid_notice_user_publications(bid_notice_id,published_at,first_available_at) VALUES (?,?,?)",
            id,
            firstAvailable.atOffset(ZoneOffset.UTC),
            firstAvailable.atOffset(ZoneOffset.UTC),
        )
        jdbc.update("INSERT INTO bid_notice_base_amount_collection_states(bid_notice_id,publication_status) VALUES (?,'UNCHECKED')", id)
        jdbc.update(
            "INSERT INTO bid_notice_a_values(bid_notice_id,acquisition_status,is_applicable,calculation_status) VALUES (?,'APPLICABILITY_UNKNOWN',NULL,'NOT_REQUESTED')",
            id,
        )
        return MatchedBidEmailCard(id, title, type, null, closes, estimate, listOf(MatchedBidEmailClassification(null, null)))
    }

    private fun preparationLimits(count: Int = 10) =
        MatchedBidEmailPreparationLimits(10, count, 1, clock.instant().plusSeconds(30), database)

    private fun deliveryLimits() =
        MatchedBidEmailDeliveryLimits(
            10,
            10,
            clock.instant().plusSeconds(30),
            database,
            Duration.ofSeconds(60),
            Duration.ofMinutes(2),
            origin,
            sender,
            5242880,
        )

    private fun command(count: Int = 10) =
        ProcessMatchedBidEmailCommand(MatchedBidEmailProcessLimits(deliveryCount = count, candidateChunkSize = 1), origin, sender)

    private fun job(
        owner: Long,
        campaign: Long,
    ) = jdbc.queryForObject(
        "SELECT id FROM account_matched_bid_email_jobs WHERE account_id=? AND campaign_id=?",
        Long::class.java,
        owner,
        campaign,
    )!!

    private fun status(job: Long) =
        jdbc.queryForObject("SELECT status FROM account_matched_bid_email_jobs WHERE id=?", String::class.java, job)

    private fun filterJson(job: Long) =
        jdbc.queryForObject("SELECT filter_snapshot::text FROM account_matched_bid_email_jobs WHERE id=?", String::class.java, job)!!

    private fun itemRows(job: Long) =
        jdbc.queryForList("SELECT * FROM account_matched_bid_email_items WHERE job_id=? ORDER BY bid_notice_id", job)

    private fun cards(job: Long) =
        jdbc
            .queryForList(
                "SELECT notice_snapshot::text FROM account_matched_bid_email_items WHERE job_id=? ORDER BY bid_notice_id",
                String::class.java,
                job,
            ).map(serializer::readCard)

    @TestConfiguration
    class Configuration {
        @Bean @Primary
        fun snapshotClock() = MutableClock()

        @Bean @Primary
        fun snapshotMail() = RecordingMail()
    }

    class MutableClock : Clock() {
        val now = AtomicReference(Instant.EPOCH)

        override fun instant(): Instant = now.get()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }

    class RecordingMail : MatchedBidEmailMailPort {
        val calls = mutableListOf<MatchedBidEmailPayload>()
        var outcome = MatchedBidEmailSendOutcome.ACCEPTED

        override fun send(
            payload: MatchedBidEmailPayload,
            maxMimeBytes: Long,
        ): MatchedBidEmailMailResult {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse()
            calls.add(payload)
            return MatchedBidEmailMailResult(outcome)
        }
    }
}
