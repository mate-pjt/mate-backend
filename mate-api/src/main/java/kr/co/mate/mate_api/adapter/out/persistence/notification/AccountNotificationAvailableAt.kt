package kr.co.mate.mate_api.adapter.out.persistence.notification

import kr.co.mate.mate_api.domain.notification.NightAlertHoldPolicy
import org.jooq.Field
import org.jooq.impl.DSL
import java.time.OffsetDateTime

/**
 * 알림을 저장하는 SQL 안에서 수신 계정의 야간 수신 동의 여부를 읽어 공개 시각(available_at)을 정한다.
 *
 * 야간 구간 판단은 [NightAlertHoldPolicy]가 소유하고, 여기서는 그 결과와 계정 설정을 같은 INSERT 문장에서 합친다.
 * 설정 행이 없으면 기본값(야간 미동의)이므로 보류한다. 설정 조회와 저장을 한 문장에 묶어 저장 직전 설정 변경과의 차이를 줄인다.
 */
internal object AccountNotificationAvailableAt {
    /**
     * 계정 ID SQL 식과 두 시각 SQL 식으로 공개 시각 식을 만든다.
     *
     * @param accountId 수신 계정 ID를 가리키는 SQL 식
     * @param createdAt 동의 계정에 쓸 생성 시각 SQL 식
     * @param heldUntil 미동의 계정에 쓸 보류 해제 시각 SQL 식
     * @return 동의 계정이면 createdAt, 아니면 heldUntil을 고르는 SQL 식
     */
    fun sql(
        accountId: String,
        createdAt: String,
        heldUntil: String,
    ): String =
        "CASE WHEN EXISTS (SELECT 1 FROM account_notification_settings s WHERE s.account_id = $accountId " +
            "AND s.night_alerts_enabled) THEN $createdAt ELSE $heldUntil END"

    /**
     * 생성 시각이 낮이면 보류가 없으므로 생성 시각을, 야간이면 다음 09:00 KST를 돌려준다.
     *
     * @param createdAt 알림 생성 서버 시각
     * @return 미동의 계정에게 적용할 공개 시각
     */
    fun heldUntil(createdAt: OffsetDateTime): OffsetDateTime = NightAlertHoldPolicy.holdUntil(createdAt) ?: createdAt

    /**
     * jOOQ INSERT에 쓸 한 계정의 공개 시각 식이다.
     *
     * @param accountId 수신 계정 ID
     * @param createdAt 알림 생성 서버 시각
     * @return 낮에 생긴 알림이면 생성 시각 값, 야간이면 계정 설정에 따라 고르는 SQL 식
     */
    fun field(
        accountId: Long,
        createdAt: OffsetDateTime,
    ): Field<OffsetDateTime?> {
        val held = NightAlertHoldPolicy.holdUntil(createdAt) ?: return DSL.`val`(createdAt)
        return DSL.field(
            sql("{0}", "CAST({1} AS timestamptz)", "CAST({2} AS timestamptz)"),
            OffsetDateTime::class.java,
            DSL.`val`(accountId),
            DSL.`val`(createdAt),
            DSL.`val`(held),
        )
    }
}
