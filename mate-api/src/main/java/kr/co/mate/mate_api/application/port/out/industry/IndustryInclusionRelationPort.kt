package kr.co.mate.mate_api.application.port.out.industry

import kr.co.mate.mate_api.application.port.out.industry.command.IndustryInclusionRelationSyncCommand
import kr.co.mate.mate_api.application.port.out.industry.result.IndustryInclusionRelationSyncResult
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

/** 제한 업종별로 관측한 허용 관계와 원문 근거를 보존하는 저장 경계다. */
interface IndustryInclusionRelationPort {
    /**
     * 마스터 쓰기 전에 정규화에 참여하는 업종을 일관된 순서로 잠근다.
     * @param industryCodes 바깥 item과 실제 제한 코드의 합집합. 아직 없는 마스터는 잠그지 않는다.
     * @throws MateException 호출자 transaction이 없거나 공통 잠금 근거가 없을 때
     */
    fun lockForNormalization(industryCodes: Collection<String>)

    /**
     * 관측한 쌍만 반영한다. 빈 관계 목록은 0건 marker를 남기며 다른 활성 관계를 제거하지 않는다.
     * 같은 source+payload는 marker 수와 비활성 포함 원문별 전체 행이 일치할 때 관계·marker 무변경이다.
     * 과거 marker 없는 원문과 손상된 근거는 거절한다. 최신성·동률·복원 판단은 관측 정책을 따른다.
     *
     * @param sourcePayloadId 저장된 원문 ID
     * @param sourceFetchedAt 그 원문의 실제 수집 시각. 저장된 값과 동일한 순간이어야 한다.
     * @param commands 실제 제한 코드별 관측 목록. empty이면 처리 대상이 없다.
     * @param synchronizedAt 비활성화·기록에 사용하는 처리 시각이며 최신성 판단 기준은 아니다.
     * @return 고유 제한 업종 수, 반영 후 실제 활성 쌍 수, 기존 활성 행의 비활성화 수
     * @throws MateException 호출자 transaction 누락, 원문/시각/제한 마스터 불일치, replay 손상 또는 관측 정책 거절 시
     */
    fun synchronize(
        sourcePayloadId: Long,
        sourceFetchedAt: OffsetDateTime,
        commands: List<IndustryInclusionRelationSyncCommand>,
        synchronizedAt: OffsetDateTime,
    ): IndustryInclusionRelationSyncResult
}
