package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.ProcessCompanyMergeExpiryUseCase
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeExpiryPersistencePort
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

@Service
class ProcessCompanyMergeExpiryService(
    private val persistence: CompanyMergeExpiryPersistencePort,
    private val clock: Clock,
) : ProcessCompanyMergeExpiryUseCase {
    override fun processNext(): Boolean = persistence.expireNext(OffsetDateTime.now(clock))
}
