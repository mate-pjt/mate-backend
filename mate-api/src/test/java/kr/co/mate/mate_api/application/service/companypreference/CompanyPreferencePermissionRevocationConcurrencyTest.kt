package kr.co.mate.mate_api.application.service.companypreference

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.out.persistence.companymembership.CompanyMembershipPersistenceAdapter
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyFullPermissionCompatibilityUseCase
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceCommand
import kr.co.mate.mate_api.application.port.input.companypreference.UpdateCompanyBidNoticePreferenceUseCase
import kr.co.mate.mate_api.application.port.out.company.CompanyMutationLockPort
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipPort
import kr.co.mate.mate_api.application.port.out.companymembership.command.CompanyMembershipInsertCommand
import kr.co.mate.mate_api.domain.company.enums.PreferredBidNoticeAmountRange
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, CompanyPreferencePermissionRevocationConcurrencyTest.LockGateConfiguration::class)
class CompanyPreferencePermissionRevocationConcurrencyTest {
    @Autowired
    private lateinit var updatePreference: UpdateCompanyBidNoticePreferenceUseCase

    @Autowired
    private lateinit var authorization: CompanyFullPermissionCompatibilityUseCase

    @Autowired
    private lateinit var memberships: CompanyMembershipPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactions: TransactionTemplate

    @Autowired
    private lateinit var lockGate: GatedCompanyMutationLock

    @BeforeEach
    fun setUp() {
        lockGate.reset()
        jdbc.execute(
            "TRUNCATE TABLE company_membership_permissions, company_memberships, company_positions, accounts, companies " +
                "RESTART IDENTITY CASCADE",
        )
    }

    @Test
    fun `lock 진입 전에 commit된 permission 회수는 preference write를 금지한다`() {
        val companyId = insertCompany()
        val positionId = insertPosition(companyId)
        val accountId = insertAccount()
        val membership =
            memberships.insert(
                CompanyMembershipInsertCommand(
                    accountId,
                    companyId,
                    positionId,
                    CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN),
                    NOW,
                    NOW,
                ),
            )
        authorization.requireFullPermissionSet(accountId, companyId)
        lockGate.arm()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val mutation =
                executor.submit<Any> {
                    try {
                        updatePreference.update(
                            UpdateCompanyBidNoticePreferenceCommand(
                                accountId,
                                companyId,
                                PreferredBidNoticeAmountRange.ANY,
                            ),
                        )
                    } catch (exception: MateException) {
                        exception.errorCode
                    }
                }
            assertThat(lockGate.awaitEntry()).isTrue()

            transactions.executeWithoutResult {
                jdbc.queryForObject("SELECT id FROM companies WHERE id = ? FOR UPDATE", Long::class.java, companyId)
                jdbc.update(
                    "DELETE FROM company_membership_permissions WHERE membership_id = ? AND permission_code = ?",
                    membership.id,
                    CompanyPermission.COMPANY_INFORMATION_EDIT.name,
                )
            }
            lockGate.release()

            assertThat(mutation.get(20, TimeUnit.SECONDS)).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
            assertThat(
                jdbc.queryForObject(
                    "SELECT preferred_bid_notice_amount_range FROM companies WHERE id = ?",
                    String::class.java,
                    companyId,
                ),
            ).isNull()
        } finally {
            lockGate.release()
            executor.shutdownNow()
        }
    }

    private fun insertAccount(): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO accounts (email, status) VALUES ('preference-race@example.com', 'ACTIVE') RETURNING id",
                Long::class.java,
            ),
        )

    private fun insertCompany(): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO companies (type, company_name, business_number, representative_name, verification_status)
                VALUES ('CONSTRUCTION', '권한 회수 회사', '1000000099', '대표자', 'LEGACY') RETURNING id
                """.trimIndent(),
                Long::class.java,
            ),
        )

    private fun insertPosition(companyId: Long): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO company_positions (company_id, type, name) VALUES (?, ?, '사원') RETURNING id",
                Long::class.java,
                companyId,
                CompanyPositionType.CUSTOM.name,
            ),
        )

    @TestConfiguration(proxyBeanMethods = false)
    class LockGateConfiguration {
        @Bean
        @Primary
        fun gatedCompanyMutationLock(delegate: CompanyMembershipPersistenceAdapter): GatedCompanyMutationLock =
            GatedCompanyMutationLock(delegate)
    }

    class GatedCompanyMutationLock(
        private val delegate: CompanyMutationLockPort,
    ) : CompanyMutationLockPort {
        @Volatile
        private var armed: Boolean = false
        private var entered = CountDownLatch(1)
        private var released = CountDownLatch(1)

        fun reset() {
            armed = false
            entered = CountDownLatch(1)
            released = CountDownLatch(1)
        }

        fun arm() {
            armed = true
        }

        fun awaitEntry(): Boolean = entered.await(10, TimeUnit.SECONDS)

        fun release() {
            released.countDown()
        }

        override fun lockCompany(companyId: Long): Boolean {
            if (armed) {
                entered.countDown()
                check(released.await(10, TimeUnit.SECONDS)) { "company mutation lock gate timed out" }
                armed = false
            }
            return delegate.lockCompany(companyId)
        }
    }

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-25T00:00:00Z")
    }
}
