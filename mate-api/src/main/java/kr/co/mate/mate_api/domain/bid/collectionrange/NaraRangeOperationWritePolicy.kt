package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/** 서버 진입점이 정한 쓰기 종류이며 HTTP에서 선택할 수 없다. 종료 자기전이는 원문 쓰기 허가가 아니다. */
enum class NaraRangeRunWriteMode { SOURCE, OPERATION_END, ATTEMPT_END }

/** 목록 완료 뒤 상세를 수행하고 종료 자기전이와 신규 원문 쓰기를 구분하는 업무 정책이다. */
object NaraRangeOperationWritePolicy {
    /**
     * 요청에 고정한 단계와 현재 장부 상태로 해당 종류의 쓰기 가능 여부만 판단한다.
     * @param binding 불변 요청 목적·업무·처리권의 연결이다. 시간/예약은 별도 owner 정책에서 검산한다.
     * @param operation 실제 쓰기가 속한 등록 단계다.
     * @param mode 서버 호출 경계다. 상세 완료 중복/최종 영수증은 원문 접수와 분리한다.
     * @param status 해당 단계의 현재 저장 상태다.
     * @param listStatus 목록의 현재 상태이며 상세 쓰기는 목록 COMPLETED 이후만 가능하다.
     * @param runStatus 실행 전체 상태다. 신규 원문은 RUNNING에서만 허용한다.
     * @return true는 단계 조건만 만족한다. 처리권·전체 완료 근거 검산을 대체하지 않는다.
     */
    fun permits(
        binding: NaraRangeAttemptBinding,
        operation: NaraCollectionRunOperation,
        mode: NaraRangeRunWriteMode,
        status: NaraCollectionRunOperationStatus,
        listStatus: NaraCollectionRunOperationStatus,
        runStatus: NaraCollectionRunStatus,
    ): Boolean {
        val profile = binding.targetIdentity.collectionProfile
        val expected =
            profile.expectedOperations(
                binding.targetIdentity.coveragePlan.expectedGroups
                    .map { it.sourceOperation.bidType }
                    .toSet(),
            )
        if (operation !in expected) return false
        if (profile == NaraRangeCollectionProfile.LIST_ONLY) {
            return mode != NaraRangeRunWriteMode.OPERATION_END &&
                status == NaraCollectionRunOperationStatus.PENDING &&
                runStatus == NaraCollectionRunStatus.RUNNING
        }
        if (mode == NaraRangeRunWriteMode.ATTEMPT_END) return true
        if (operation != NaraCollectionRunOperation.BID_NOTICE_LIST &&
            listStatus != NaraCollectionRunOperationStatus.COMPLETED
        ) {
            return false
        }
        return mode == NaraRangeRunWriteMode.OPERATION_END ||
            (
                runStatus == NaraCollectionRunStatus.RUNNING &&
                    status in setOf(NaraCollectionRunOperationStatus.PENDING, NaraCollectionRunOperationStatus.RUNNING)
            )
    }
}
