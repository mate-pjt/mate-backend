package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.service.industry.sourcepayload.IndustrySourcePayloadIntegrationFixture
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

class IndustrySourcePayloadJobRegistryIntegrationTest : IndustrySourcePayloadIntegrationFixture() {
    @Autowired private lateinit var handlers: NaraSourcePayloadJobHandlerRegistry

    @Autowired private lateinit var policies: NaraSourcePayloadJobPolicyRegistry

    @Test
    fun allSevenTypes_haveTheirOwnHandlerAndPolicy() {
        assertThat(NaraSourcePayloadType.entries).hasSize(7)
        NaraSourcePayloadType.entries.forEach {
            assertThat(handlers.get(it).payloadType).isEqualTo(it)
            assertThat(policies.get(it).payloadType).isEqualTo(it)
        }
    }
}
