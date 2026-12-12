package kr.co.mate.mate_api.application.service.bid.personalfilter

import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ImportCompanyPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.PersonalBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.ResetPersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.input.bid.personalfilter.SavePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.account.AccountPort
import kr.co.mate.mate_api.application.port.out.account.result.AccountRecord
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSource
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.CurrentCompanyBidNoticeFilterSourceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterPersistencePort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterReferenceQueryPort
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.PersonalBidNoticeFilterSnapshot
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.command.ReplacePersonalBidNoticeFilterCommand
import kr.co.mate.mate_api.application.port.out.bid.personalfilter.result.PersonalBidNoticeFilterReplaceResult
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.domain.account.enums.AccountStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeAmountType
import kr.co.mate.mate_api.domain.bid.personalfilter.PersonalBidNoticeFilter
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

class PersonalBidNoticeFilterServiceTest {
    @Test
    fun `GET은 SAVED를 회사 기본값보다 우선하고 저장이나 자동 정리를 하지 않는다`() {
        val saved = PersonalBidNoticeFilter(industryCodes = setOf("OLD"))
        val fixture = fixture(saved = PersonalBidNoticeFilterSnapshot(4L, saved), company = companySource())

        val first = fixture.service.get(ACCOUNT_ID)
        fixture.companySource.source = companySource(industryCodes = setOf("NEW"))
        val second = fixture.service.get(ACCOUNT_ID)

        assertThat(first.source).isEqualTo(PersonalBidNoticeFilterSource.SAVED)
        assertThat(first.version).isEqualTo(4L)
        assertThat(first.filter).isEqualTo(saved)
        assertThat(second.filter).isEqualTo(saved)
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    @Test
    fun `저장값이 없으면 현재 회사 기본값을 계산하고 회사가 없으면 빈 기본값을 반환한다`() {
        val companyFixture =
            fixture(
                company =
                    companySource(
                        regionCode = "11",
                        industryCodes = setOf("B", "A"),
                        amountRange = PreferredBidNoticeAmountRange.FROM_100_MILLION_TO_500_MILLION,
                    ),
            )

        val companyDefault = companyFixture.service.get(ACCOUNT_ID)
        val emptyDefault = fixture().service.get(ACCOUNT_ID)

        assertThat(companyDefault.source).isEqualTo(PersonalBidNoticeFilterSource.COMPANY_DEFAULT)
        assertThat(companyDefault.version).isNull()
        assertThat(companyDefault.canImportCompany).isTrue()
        assertThat(companyDefault.filter.regionCodes).containsExactly("11")
        assertThat(companyDefault.filter.industryCodes).containsExactlyInAnyOrder("A", "B")
        assertThat(companyDefault.filter.bidTypes).isEmpty()
        assertThat(companyDefault.filter.amountType).isEqualTo(PersonalBidNoticeAmountType.ESTIMATED_PRICE)
        assertThat(companyDefault.filter.amountMin).isEqualTo(100_000_000L)
        assertThat(companyDefault.filter.amountMax).isEqualTo(499_999_999L)
        assertThat(emptyDefault.source).isEqualTo(PersonalBidNoticeFilterSource.EMPTY_DEFAULT)
        assertThat(emptyDefault.canImportCompany).isFalse()
        assertThat(emptyDefault.filter).isEqualTo(PersonalBidNoticeFilter.empty())
    }

    @Test
    fun `회사 금액 ANY와 미설정은 금액 필터를 비우고 업종 이름이나 분류에서 공고 유형을 추론하지 않는다`() {
        listOf(null, PreferredBidNoticeAmountRange.ANY).forEach { range ->
            val projected = CompanyBidNoticeFilterProjector().project(companySource(amountRange = range))

            assertThat(projected.amountType).isNull()
            assertThat(projected.amountMin).isNull()
            assertThat(projected.amountMax).isNull()
            assertThat(projected.bidTypes).isEmpty()
        }
    }

    @Test
    fun `일반 저장은 회사 보유 여부와 무관하게 active master 업종을 허용한다`() {
        val fixture = fixture(activeIndustries = setOf("OTHER"))
        val filter = PersonalBidNoticeFilter(industryCodes = setOf("OTHER"), bidTypes = setOf(BidType.GOODS))

        val result = fixture.service.save(SavePersonalBidNoticeFilterCommand(ACCOUNT_ID, null, filter))

        assertThat(result.source).isEqualTo(PersonalBidNoticeFilterSource.SAVED)
        assertThat(result.filter).isEqualTo(filter)
        assertThat(fixture.snapshots.current?.version).isEqualTo(1L)
    }

    @Test
    fun `일반 저장은 inactive region 또는 industry master code를 거절한다`() {
        val fixture = fixture(activeRegions = setOf("11"), activeIndustries = setOf("A"))

        listOf(
            PersonalBidNoticeFilter(regionCodes = setOf("26")),
            PersonalBidNoticeFilter(industryCodes = setOf("B")),
        ).forEach { filter ->
            val error =
                assertThrows<MateException> {
                    fixture.service.save(SavePersonalBidNoticeFilterCommand(ACCOUNT_ID, null, filter))
                }
            assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    @Test
    fun `reset은 row 삭제 대신 빈 snapshot을 저장하고 import는 잠근 현재 회사 값만 복사한다`() {
        val fixture =
            fixture(
                saved = PersonalBidNoticeFilterSnapshot(1L, PersonalBidNoticeFilter(regionCodes = setOf("11"))),
                company = companySource(regionCode = "26", industryCodes = setOf("OWN")),
            )

        val reset = fixture.service.reset(ResetPersonalBidNoticeFilterCommand(ACCOUNT_ID, 1L))
        val imported = fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 2L))

        assertThat(reset.filter).isEqualTo(PersonalBidNoticeFilter.empty())
        assertThat(imported.filter.regionCodes).containsExactly("26")
        assertThat(imported.filter.industryCodes).containsExactly("OWN")
        assertThat(fixture.lock.calls).isEqualTo(1)
    }

    @Test
    fun `가져올 조건이 전부 비면 저장한 지역과 버전을 그대로 돌려준다`() {
        val saved = PersonalBidNoticeFilterSnapshot(4L, PersonalBidNoticeFilter(regionCodes = setOf("11")))
        val fixture = fixture(saved = saved, company = companySource(industryCodes = emptySet()))

        val result = fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 4L))

        assertThat(result.source).isEqualTo(PersonalBidNoticeFilterSource.SAVED)
        assertThat(result.filter).isEqualTo(saved.filter)
        assertThat(result.version).isEqualTo(saved.version)
        assertThat(fixture.service.get(ACCOUNT_ID)).isEqualTo(result)
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    @Test
    fun `희망금액 전체만 있는 회사에서 처음 가져올 때 빈 저장 행을 만들지 않는다`() {
        val fixture = fixture(company = companySource(industryCodes = emptySet(), amountRange = PreferredBidNoticeAmountRange.ANY))

        val result = fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, null))

        assertThat(result.source).isEqualTo(PersonalBidNoticeFilterSource.COMPANY_DEFAULT)
        assertThat(result.filter).isEqualTo(PersonalBidNoticeFilter.empty())
        assertThat(result.version).isNull()
        assertThat(fixture.snapshots.current).isNull()
        assertThat(fixture.service.get(ACCOUNT_ID)).isEqualTo(result)
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    @Test
    fun `빈 조건이라도 화면에서 본 버전이 달라지면 충돌을 반환하고 최신 필터를 보존한다`() {
        val saved = PersonalBidNoticeFilterSnapshot(4L, PersonalBidNoticeFilter(regionCodes = setOf("11")))
        val fixture = fixture(saved = saved, company = companySource(industryCodes = emptySet()))

        val error =
            assertThrows<MateException> {
                fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 3L))
            }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(fixture.snapshots.current).isEqualTo(saved)
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    @Test
    fun `회사 업종만 있으면 이전 개인 지역을 포함해 전체 필터를 교체한다`() {
        val saved = PersonalBidNoticeFilterSnapshot(4L, PersonalBidNoticeFilter(regionCodes = setOf("11")))
        val fixture = fixture(saved = saved, company = companySource(industryCodes = setOf("OWN")))

        val result = fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 4L))

        assertThat(result.filter).isEqualTo(PersonalBidNoticeFilter(industryCodes = setOf("OWN")))
        assertThat(result.version).isEqualTo(5L)
        assertThat(fixture.service.get(ACCOUNT_ID)).isEqualTo(result)
    }

    @Test
    fun `확인한 회사 ID가 현재 소속 회사와 같으면 가져오기에 성공한다`() {
        val fixture = fixture(company = companySource(industryCodes = setOf("OWN")))

        val result = fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, null, COMPANY_ID))

        assertThat(result.filter).isEqualTo(PersonalBidNoticeFilter(industryCodes = setOf("OWN")))
        assertThat(fixture.snapshots.replaceCalls).isEqualTo(1)
    }

    @Test
    fun `확인한 회사 ID가 현재 소속 회사와 다르면 충돌을 반환하고 기존 필터를 보존한다`() {
        val saved = PersonalBidNoticeFilterSnapshot(4L, PersonalBidNoticeFilter(regionCodes = setOf("11")))
        val fixture = fixture(saved = saved, company = companySource(industryCodes = setOf("OWN")))

        val error =
            assertThrows<MateException> {
                fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 4L, COMPANY_ID + 1))
            }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(fixture.snapshots.current).isEqualTo(saved)
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    @Test
    fun `확인한 회사가 다르면 가져올 조건이 비어 있어도 충돌을 반환하고 버전을 보존한다`() {
        val saved = PersonalBidNoticeFilterSnapshot(4L, PersonalBidNoticeFilter(regionCodes = setOf("11")))
        val fixture = fixture(saved = saved, company = companySource(industryCodes = emptySet()))

        val error =
            assertThrows<MateException> {
                fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, 4L, COMPANY_ID + 1))
            }

        assertThat(error.errorCode).isEqualTo(GlobalErrorCode.RESOURCE_CONFLICT)
        assertThat(fixture.snapshots.current).isEqualTo(saved)
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    @Test
    fun `확인한 회사 ID가 0 이하이면 회사를 잠그기 전에 잘못된 입력으로 거절한다`() {
        val fixture = fixture(company = companySource(industryCodes = setOf("OWN")))

        listOf(0L, -1L).forEach { confirmedCompanyId ->
            val error =
                assertThrows<MateException> {
                    fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, null, confirmedCompanyId))
                }
            assertThat(error.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(fixture.lock.calls).isZero()
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    @Test
    fun `회사 없는 import는 snapshot을 변경하지 않고 CO001을 반환한다`() {
        val fixture = fixture()

        val error =
            assertThrows<MateException> {
                fixture.service.importCompany(ImportCompanyPersonalBidNoticeFilterCommand(ACCOUNT_ID, null))
            }

        assertThat(error.errorCode).isEqualTo(CompanyErrorCode.COMPANY_NOT_FOUND)
        assertThat(fixture.snapshots.replaceCalls).isZero()
    }

    private fun fixture(
        saved: PersonalBidNoticeFilterSnapshot? = null,
        company: CurrentCompanyBidNoticeFilterSource? = null,
        activeRegions: Set<String> = setOf("11", "26"),
        activeIndustries: Set<String> = setOf("A", "B", "OLD", "NEW", "OWN", "OTHER"),
    ): Fixture {
        val snapshots = InMemorySnapshots(saved)
        val membership = InMemoryMembership(if (company == null) null else membership())
        val source = InMemoryCompanySource(company)
        val lock = RecordingCompanyLock()
        val accounts = mock(AccountPort::class.java)
        val account = mock(AccountRecord::class.java)
        `when`(account.status).thenReturn(AccountStatus.ACTIVE)
        `when`(accounts.findByIdForUpdate(ACCOUNT_ID)).thenReturn(account)
        val service =
            PersonalBidNoticeFilterService(
                snapshots,
                InMemoryReferences(activeRegions, activeIndustries),
                membership,
                lock,
                source,
                CLOCK,
                accounts,
            )
        return Fixture(service, snapshots, source, lock)
    }

    private data class Fixture(
        val service: PersonalBidNoticeFilterService,
        val snapshots: InMemorySnapshots,
        val companySource: InMemoryCompanySource,
        val lock: RecordingCompanyLock,
    )

    private class InMemorySnapshots(
        initial: PersonalBidNoticeFilterSnapshot?,
    ) : PersonalBidNoticeFilterPersistencePort {
        var current = initial
        var replaceCalls = 0

        override fun find(accountId: Long): PersonalBidNoticeFilterSnapshot? = current

        override fun replace(command: ReplacePersonalBidNoticeFilterCommand): PersonalBidNoticeFilterReplaceResult {
            replaceCalls += 1
            val existing = current
            if (existing != null && existing.filter == command.filter) return PersonalBidNoticeFilterReplaceResult.Saved(existing)
            if (existing?.version != command.expectedVersion) return PersonalBidNoticeFilterReplaceResult.Conflict
            current = PersonalBidNoticeFilterSnapshot((existing?.version ?: 0L) + 1L, command.filter)
            return PersonalBidNoticeFilterReplaceResult.Saved(requireNotNull(current))
        }
    }

    private class InMemoryReferences(
        private val regions: Set<String>,
        private val industries: Set<String>,
    ) : PersonalBidNoticeFilterReferenceQueryPort {
        override fun findActiveRegionCodes(codes: Set<String>): Set<String> = codes intersect regions

        override fun findActiveIndustryCodes(codes: Set<String>): Set<String> = codes intersect industries
    }

    private class InMemoryMembership(
        private val current: CompanyMembershipRecord?,
    ) : CompanyMembershipQueryPort {
        override fun findActiveByAccountId(accountId: Long): CompanyMembershipRecord? = current

        override fun findById(membershipId: Long): CompanyMembershipRecord? = current?.takeIf { it.id == membershipId }

        override fun countActiveRepresentatives(companyId: Long): Int =
            if (current?.companyId == companyId && current.positionType == CompanyPositionType.REPRESENTATIVE) 1 else 0
    }

    private class InMemoryCompanySource(
        var source: CurrentCompanyBidNoticeFilterSource?,
    ) : CurrentCompanyBidNoticeFilterSourceQueryPort {
        override fun findActive(companyId: Long): CurrentCompanyBidNoticeFilterSource? = source?.takeIf { it.companyId == companyId }
    }

    private class RecordingCompanyLock : CompanyMutationLockPort {
        var calls = 0

        override fun lockCompany(companyId: Long): Boolean {
            calls += 1
            return true
        }
    }

    private fun membership(): CompanyMembershipRecord =
        CompanyMembershipRecord(
            1L,
            ACCOUNT_ID,
            COMPANY_ID,
            1L,
            "사원",
            CompanyPositionType.CUSTOM,
            CompanyPermissionSet.of(CompanyPermission.entries),
            1L,
            CompanyMembershipStatus.ACTIVE,
            NOW,
            null,
            null,
            NOW,
            NOW,
        )

    private fun companySource(
        regionCode: String? = null,
        industryCodes: Set<String> = setOf("A"),
        amountRange: PreferredBidNoticeAmountRange? = null,
    ): CurrentCompanyBidNoticeFilterSource = CurrentCompanyBidNoticeFilterSource(COMPANY_ID, regionCode, industryCodes, amountRange)

    private companion object {
        const val ACCOUNT_ID = 42L
        const val COMPANY_ID = 77L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T12:00:00Z")
        val CLOCK: Clock = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC)
    }
}
