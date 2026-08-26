package kr.co.mate.mate_api.adapter.out.persistence.companyregistration

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyregistration.CompanyRegionLookupPort
import kr.co.mate.mate_api.domain.company.CompanyAddressRegionSelectionPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CompanyRegionLookupPersistenceAdapterTest {
    @Autowired
    private lateinit var lookupPort: CompanyRegionLookupPort

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    private val policy = CompanyAddressRegionSelectionPolicy()

    @Test
    fun `주소 앞부분의 현재 지역명 중 가장 구체적인 금산군을 선택한다`() {
        val address = requireNotNull(policy.normalizeAddress(" 충청남도  금산군 금산읍 중앙로 1 "))
        val candidates = lookupPort.findAddressPrefixCandidates(address, REFERENCE_DATE)

        assertThat(policy.select(candidates)).isEqualTo(regionId("44710"))
    }

    @Test
    fun `광역명 없는 중구 주소는 검증된 전체 이름이 아니므로 선택하지 않는다`() {
        val candidates = lookupPort.findAddressPrefixCandidates("중구 중앙로 1", REFERENCE_DATE)

        assertThat(candidates).isEmpty()
        assertThat(policy.select(candidates)).isNull()
    }

    @Test
    fun `세종 주소는 같은 전체 이름 중 더 구체적인 행정구역을 선택한다`() {
        val candidates = lookupPort.findAddressPrefixCandidates("세종특별자치시 나성로 1", REFERENCE_DATE)

        assertThat(policy.select(candidates)).isEqualTo(regionId("36110"))
    }

    private fun regionId(code: String): Long =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT id FROM regions WHERE code = ? AND deleted_at IS NULL",
                Long::class.java,
                code,
            ),
        )

    private companion object {
        val REFERENCE_DATE: LocalDate = LocalDate.of(2026, 8, 26)
    }
}
