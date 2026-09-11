package kr.co.mate.mate_api.application.service.adminnotification

import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationRecipientPageQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.AdminNotificationSearchQuery
import kr.co.mate.mate_api.application.port.input.adminnotification.ConfirmAdminNotificationCommand
import kr.co.mate.mate_api.application.port.input.adminnotification.RetryAdminNotificationCommand
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTargetType
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplateReference
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.UUID

class AdminNotificationRequestContractTest {
    private val actor = AdminNotificationActor("internal-api", null)
    private val key = UUID.fromString("00000000-0000-0000-0000-000000000000")
    private val base =
        ConfirmAdminNotificationCommand(
            key,
            AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 1),
            AdminNotificationContent("제목", "본문"),
            null,
            actor,
        )

    @Test
    fun search_codePointsAndOffset_acceptsInclusiveLimits() {
        assertThat(AdminNotificationSearchQuery(" 😀한 ", AdminNotificationPageQuery()).value).isEqualTo("😀한")
        assertThat(AdminNotificationSearchQuery("😀".repeat(320), AdminNotificationPageQuery(2000, 50)).value).isEqualTo("😀".repeat(320))
        assertThat(AdminNotificationPageQuery(Int.MAX_VALUE, 50).offset).isEqualTo(107374182350L)
        invalid { AdminNotificationSearchQuery("찾기", AdminNotificationPageQuery(100001, 1)) }
        invalid { AdminNotificationSearchQuery("찾기", AdminNotificationPageQuery(Int.MAX_VALUE, 50)) }
        for (value in listOf("", " ", "한", "😀", "한".repeat(321), "x\u0000", "x\uD800", "x\uDC00")) {
            invalid { AdminNotificationSearchQuery(value, AdminNotificationPageQuery()) }
        }
    }

    @Test
    fun pages_invalidBounds_rejectsWithoutIntegerOverflow() {
        invalid { AdminNotificationPageQuery(-1, 20) }
        invalid { AdminNotificationPageQuery(0, 0) }
        invalid { AdminNotificationPageQuery(0, 51) }
        assertThat(AdminNotificationRecipientPageQuery(1, size = 100).size).isEqualTo(100)
        assertThat(AdminNotificationRecipientPageQuery(1, afterAccountId = Long.MAX_VALUE).afterAccountId).isEqualTo(Long.MAX_VALUE)
        invalid { AdminNotificationRecipientPageQuery(0) }
        invalid { AdminNotificationRecipientPageQuery(1, afterAccountId = 0) }
        invalid { AdminNotificationRecipientPageQuery(1, size = 101) }
        invalid { AdminNotificationRecipientPageQuery(1, size = 0) }
        invalid { RetryAdminNotificationCommand(0, key, 1, actor) }
        invalid { RetryAdminNotificationCommand(1, key, 0, actor) }
    }

    @Test
    fun fingerprint_normalizedContentAndChangedIdentity_keepsBusinessEquality() {
        val equivalent =
            base.copy(
                requestKey = UUID.randomUUID(),
                actor = AdminNotificationActor("another-trusted-actor", 9),
                content = AdminNotificationContent(" 제목 ", " 본문 "),
            )
        assertThat(AdminNotificationRequestFingerprint.confirm(equivalent)).isEqualTo(AdminNotificationRequestFingerprint.confirm(base))
        val multiline = base.copy(content = AdminNotificationContent("제목", "첫째\n둘째"))
        assertThat(AdminNotificationRequestFingerprint.confirm(multiline.copy(content = AdminNotificationContent("제목", " 첫째\r\n둘째 "))))
            .isEqualTo(AdminNotificationRequestFingerprint.confirm(multiline))
    }

    @Test
    fun fingerprint_eachSemanticFieldChange_isDistinct() {
        val source = base.copy(templateReference = AdminNotificationTemplateReference(10, 1))
        val variants =
            listOf(
                base,
                base.copy(content = AdminNotificationContent("다른제목", "본문")),
                base.copy(content = AdminNotificationContent("제목", "다른본문")),
                base.copy(content = AdminNotificationContent("제목", "본문", "/")),
                base.copy(target = AdminNotificationTarget(AdminNotificationTargetType.ACCOUNT, accountId = 2)),
                base.copy(target = AdminNotificationTarget(AdminNotificationTargetType.COMPANY_ACTIVE_MEMBERS, companyId = 1)),
                base.copy(target = AdminNotificationTarget(AdminNotificationTargetType.ALL_ACTIVE_ACCOUNTS)),
                source,
                source.copy(templateReference = AdminNotificationTemplateReference(11, 1)),
                source.copy(templateReference = AdminNotificationTemplateReference(10, 2)),
            )
        assertThat(variants.map(AdminNotificationRequestFingerprint::confirm)).doesNotHaveDuplicates()
        assertThat(AdminNotificationRequestFingerprint.confirm(base.copy(content = AdminNotificationContent("ab", "c")))).isNotEqualTo(
            AdminNotificationRequestFingerprint.confirm(base.copy(content = AdminNotificationContent("a", "bc"))),
        )
    }

    @Test
    fun fingerprint_retry_comparesDispatchAndRevisionOnly() {
        val retry = RetryAdminNotificationCommand(1, key, 2, actor)
        assertThat(
            AdminNotificationRequestFingerprint.retry(
                retry.copy(requestKey = UUID.randomUUID(), actor = AdminNotificationActor("other", null)),
            ),
        ).isEqualTo(AdminNotificationRequestFingerprint.retry(retry))
        assertThat(
            AdminNotificationRequestFingerprint.retry(retry.copy(dispatchId = 2)),
        ).isNotEqualTo(AdminNotificationRequestFingerprint.retry(retry))
        assertThat(
            AdminNotificationRequestFingerprint.retry(retry.copy(expectedRevision = 3)),
        ).isNotEqualTo(AdminNotificationRequestFingerprint.retry(retry))
    }

    private fun invalid(action: () -> Unit) {
        assertThatThrownBy(action).isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AdminNotificationErrorCode.INVALID_INPUT)
        }
    }
}
