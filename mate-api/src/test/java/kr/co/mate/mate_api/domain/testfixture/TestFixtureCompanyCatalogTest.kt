package kr.co.mate.mate_api.domain.testfixture

import kr.co.mate.mate_api.domain.common.vo.BusinessNumber
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class TestFixtureCompanyCatalogTest {
    @Test
    fun `모든 테스트 사업자번호는 실제 입력 검증을 통과하고 서로 겹치지 않는다`() {
        val numbers = TestFixtureCompanyCatalog.companies.map { it.businessNumber }

        numbers.forEach { assertThat(BusinessNumber.of(it).value).isEqualTo(it) }
        assertThat(numbers).doesNotHaveDuplicates()
        assertThat(numbers).allMatch { it.startsWith("000") }
    }

    @Test
    fun `순번으로 만든 번호는 000-00-00NN 뒤에 검증 숫자를 붙인다`() {
        assertThat(TestFixtureCompanyCatalog.businessNumberOf(1)).isEqualTo("0000000015")
        assertThat(TestFixtureCompanyCatalog.businessNumberOf(10)).isEqualTo("0000000107")
        assertThatThrownBy { TestFixtureCompanyCatalog.businessNumberOf(0) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `국세청 상태와 나라장터 결과의 모든 경우를 시나리오로 가진다`() {
        val companies = TestFixtureCompanyCatalog.companies

        assertThat(companies.map { it.businessStatus }.toSet()).containsExactlyInAnyOrder(*TestFixtureBusinessStatus.entries.toTypedArray())
        assertThat(companies.map { it.nara::class }.toSet())
            .containsExactlyInAnyOrder(
                TestFixtureNaraResponse.Registered::class,
                TestFixtureNaraResponse.NotRegistered::class,
                TestFixtureNaraResponse.Unavailable::class,
            )
        assertThat(companies.filter { it.constructionPerformance != null }).isNotEmpty()
    }

    @Test
    fun `목록에 없는 번호는 찾지 않는다`() {
        assertThat(TestFixtureCompanyCatalog.find("0000000015")?.title).startsWith("정상 회사 A")
        assertThat(TestFixtureCompanyCatalog.find("1234567891")).isNull()
    }
}
