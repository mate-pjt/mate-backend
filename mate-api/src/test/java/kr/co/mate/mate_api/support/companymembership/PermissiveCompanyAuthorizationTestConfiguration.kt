package kr.co.mate.mate_api.support.companymembership

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

@TestConfiguration(proxyBeanMethods = false)
class PermissiveCompanyAuthorizationTestConfiguration {
    @Bean
    @Primary
    fun permissiveCompanyAuthorization(): CompanyAuthorizationUseCase =
        object : CompanyAuthorizationUseCase {
            override fun requirePermission(
                accountId: Long,
                companyId: Long,
                permission: CompanyPermission,
            ): CompanyAuthorizationContext = CompanyAuthorizationContext(1L, accountId, companyId)
        }
}
