package kr.co.mate.mate_api.application.service.auth.oauth

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InternalReturnToPolicyTest {
    private val policy = InternalReturnToPolicy()

    @Test
    fun `keeps an internal application path including its query`() {
        assertThat(policy.normalize("/bids?tab=overview&size=20"))
            .isEqualTo("/bids?tab=overview&size=20")
    }

    @Test
    fun `falls back for missing malformed or external targets`() {
        val unsafeTargets =
            listOf(
                null,
                "",
                "https://evil.example/bids",
                "//evil.example/bids",
                "/\\evil",
                "/bids\nnext",
                "/bids?bad=%ZZ",
                "/" + "a".repeat(2_049),
            )

        unsafeTargets.forEach { target ->
            assertThat(policy.normalize(target)).isEqualTo("/bids")
        }
    }

    @Test
    fun `uses the given default path when the target is missing or unsafe`() {
        assertThat(policy.normalize(null, "/admin")).isEqualTo("/admin")
        assertThat(policy.normalize("https://evil.example/admin", "/admin")).isEqualTo("/admin")
        assertThat(policy.normalize("/bid-notices", "/admin")).isEqualTo("/bid-notices")
    }
}
