package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentRunTargetPort
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
@Transactional
class CompanyProfileEnrichmentRunTargetPersistenceAdapterTest {
    @Autowired
    private lateinit var targetPort: CompanyProfileEnrichmentRunTargetPort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `삭제되지 않은 회사를 잠그며 그 시점의 사업자번호를 반환한다`() {
        val companyId = insertCompany(BUSINESS_NUMBER, deleted = false)

        assertThat(targetPort.lockBusinessNumber(companyId)?.value).isEqualTo(BUSINESS_NUMBER)
    }

    @Test
    fun `삭제된 회사는 새 조회 대상이 아니다`() {
        val companyId = insertCompany("1234500002", deleted = true)

        assertThat(targetPort.lockBusinessNumber(companyId)).isNull()
    }

    private fun insertCompany(
        businessNumber: String,
        deleted: Boolean,
    ): Long =
        requireNotNull(
            jdbc.queryForObject(
                "INSERT INTO companies(type,company_name,business_number,representative_name,verification_status,deleted_at) " +
                    "VALUES ('CONSTRUCTION',?,?,'대표','UNVERIFIED'," +
                    (if (deleted) "CURRENT_TIMESTAMP" else "NULL") + ") RETURNING id",
                Long::class.java,
                "run-target-${UUID.randomUUID()}",
                businessNumber,
            ),
        )

    private companion object {
        const val BUSINESS_NUMBER = "1234500001"
    }
}
