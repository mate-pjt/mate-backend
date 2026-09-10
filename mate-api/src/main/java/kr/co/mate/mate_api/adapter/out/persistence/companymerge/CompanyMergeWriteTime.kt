package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.generated.jooq.tables.records.CompanyMergeCasesRecord
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

/** 요청 시계가 뒤로 움직여도 이미 저장한 사건보다 이른 변경을 기록하지 않도록 시각만 계산한다. */
internal object CompanyMergeWriteTime {
    /**
     * 요청 시각과 실제로 발생한 선행 시각 중 가장 늦은 순간을 PostgreSQL 마이크로초 정밀도로 반환한다.
     * 미래의 마감·lease·재시도 예정 시각은 선행 사건이 아니므로 입력하지 않는다.
     * null은 아직 발생하지 않은 사건이며 하한에 포함하지 않는다. 입력 순서나 UTC offset은 결과의 순간을 바꾸지 않는다.
     * @param requestedAt 주입 Clock에서 얻은 이번 변경의 요청 시각
     * @param preceding 잠금으로 확인한 실제 선행 사건. 미래 기한은 전달하지 않는다
     * @return 마이크로초 미만을 버린 가장 늦은 시각. 저장된 선행 값은 이미 마이크로초 정밀도이므로 하한보다 이르지 않다
     */
    fun resolve(
        requestedAt: OffsetDateTime,
        vararg preceding: OffsetDateTime?,
    ): OffsetDateTime = (preceding.filterNotNull() + requestedAt).maxBy { it.toInstant() }.truncatedTo(ChronoUnit.MICROS)
}

/** 잠근 사건의 실제 발생 시각만 하한으로 사용한다. 저장된 기한을 이동하거나 하한으로 오인하지 않는다. */
internal fun CompanyMergeCasesRecord.writeTime(
    requestedAt: OffsetDateTime,
    vararg preceding: OffsetDateTime?,
): OffsetDateTime =
    CompanyMergeWriteTime.resolve(
        requestedAt,
        createdAt,
        updatedAt,
        reviewRequestedAt,
        proposedAt,
        proposalRespondedAt,
        reviewOpenedAt,
        rejectedAt,
        appealSubmittedAt,
        finalizedAt,
        cleanupStartedAt,
        cleanupCompletedAt,
        *preceding,
    )
