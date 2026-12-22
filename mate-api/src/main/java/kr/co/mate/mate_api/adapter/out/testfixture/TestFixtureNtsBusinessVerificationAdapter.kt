package kr.co.mate.mate_api.adapter.out.testfixture

import kr.co.mate.mate_api.adapter.out.http.nts.NtsBusinessVerificationHttpAdapter
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessStatusResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationResult
import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessVerificationPort
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCompany
import kr.co.mate.mate_api.domain.testfixture.TestFixtureCompanyCatalog
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * 테스트 서버에서 테스트 사업자번호의 국세청 진위확인·상태조회만 정해 둔 결과로 바꾸는 adapter다.
 *
 * 국세청 조회 경계를 쓰는 모든 곳이 이 bean을 받도록 우선 bean으로 등록한다.
 * 테스트 회사 목록에 없는 번호는 실제 국세청 HTTP adapter에 그대로 넘긴다.
 */
@Primary
@Component
@TestFixtureEnabled
class TestFixtureNtsBusinessVerificationAdapter(
    private val delegate: NtsBusinessVerificationHttpAdapter,
    private val clock: Clock,
) : NtsBusinessVerificationPort {
    /**
     * 테스트 회사에 등록해 둔 대표자명·개업일과 증명서에서 읽은 값이 모두 같으면 일치(01), 하나라도 다르면 불일치(02)로 답한다.
     * 국세청 장애 시나리오는 실제 장애처럼 분류된 예외를 던진다.
     */
    override fun validate(command: NtsBusinessValidationCommand): NtsBusinessValidationResult {
        val fixture = TestFixtureCompanyCatalog.find(command.businessNumber) ?: return delegate.validate(command)
        fixture.failIfNtsUnavailable()
        val matches =
            command.representativeName.trim() == fixture.representativeName &&
                command.openingDate == fixture.openingDate.format(DateTimeFormatter.BASIC_ISO_DATE)
        return NtsBusinessValidationResult(if (matches) VALID else INVALID, OffsetDateTime.now(clock))
    }

    override fun findStatus(businessNumber: String): NtsBusinessStatusResult {
        val fixture = TestFixtureCompanyCatalog.find(businessNumber) ?: return delegate.findStatus(businessNumber)
        fixture.failIfNtsUnavailable()
        return NtsBusinessStatusResult(requireNotNull(fixture.businessStatus.ntsStatusCode), OffsetDateTime.now(clock))
    }

    /** 국세청 장애 시나리오(상태 코드가 없는 회사)면 실제 일시 장애와 같은 분류로 실패시킨다. */
    private fun TestFixtureCompany.failIfNtsUnavailable() {
        if (businessStatus.ntsStatusCode == null) {
            throw OfficialBusinessVerificationException(BusinessVerificationFailureCategory.NTS_UNAVAILABLE)
        }
    }

    private companion object {
        /** 국세청 진위확인 응답의 일치 코드 */
        const val VALID = "01"

        /** 국세청 진위확인 응답의 불일치 코드 */
        const val INVALID = "02"
    }
}
