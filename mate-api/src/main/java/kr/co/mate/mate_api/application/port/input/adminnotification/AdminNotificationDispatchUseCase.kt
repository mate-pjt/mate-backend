package kr.co.mate.mate_api.application.port.input.adminnotification

import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationActor
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationContent
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationDispatchStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationRecipientStatus
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTarget
import kr.co.mate.mate_api.domain.adminnotification.AdminNotificationTemplateReference
import kr.co.mate.mate_api.global.exception.AdminNotificationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime
import java.util.UUID

/** 한 요청의 내용과 명단을 원자적으로 접수하는 업무 경계다. */
interface AdminNotificationDispatchUseCase {
    /**
     * 확정 내용을 원래 대상 명단과 함께 접수한다.
     * @param command UUID 키·검증된 최종 내용/대상·선택 출처·신뢰한 인증 주체
     * @return 새 거래를 commit한 접수 또는 같은 hash로 이미 접수한 발송의 현재 결과.
     * 전달 완료를 뜻하지 않는다. 재요청에는 이후 계정/템플릿 상태를 재평가하지 않는다.
     * @throws MateException 같은 키의 다른 입력 ADN007, 템플릿 부재/비활성/버전 ADN002/003/004,
     * 선택 대상 부적격 ADN005, 존재 대상의 명단 0명 ADN006. DB 실패는 일반 5xx이며 부분 접수하지 않는다.
     */
    fun confirm(command: ConfirmAdminNotificationCommand): AdminNotificationDispatchAcceptanceResult
}

/** 저장된 발송과 확정 명단을 읽는 업무 경계다. */
interface AdminNotificationDispatchQueryUseCase {
    /**
     * 생성 최신순으로 발송 이력을 읽는다.
     * @param query 상태 필터와 유한 page
     * @return 본문/명단 없는 요약 page. 일치 발송이 없으면 빈 목록
     */
    fun findPage(query: AdminNotificationDispatchPageQuery): AdminNotificationDispatchPageResult

    /**
     * 당시 확정 내용과 현재 처리 결과를 읽는다.
     * @param dispatchId 양수 발송 ID
     * @return 저장된 상세 결과. 현재 대상/템플릿으로 다시 구성하지 않는다.
     * @throws MateException 잘못된 ID ADN001 또는 발송 부재 ADN008
     */
    fun find(dispatchId: Long): AdminNotificationDispatchResult

    /**
     * 고정 명단의 처리 상태를 계정 ID 순으로 읽는다.
     * @param query 양수 발송 ID, 선택 cursor/상태 및 최대 100건
     * @return 개인 본문/이메일 없는 cursor page. 마지막 page이면 다음 cursor가 null이다.
     * @throws MateException 발송 부재 ADN008
     */
    fun recipients(query: AdminNotificationRecipientPageQuery): AdminNotificationRecipientPageResult
}

/** 실패 대상만 같은 발송 안에서 재개하는 업무 경계다. */
interface AdminNotificationRetryUseCase {
    /**
     * 종료된 발송의 실패 수신자만 재개한다.
     * @param command 발송 ID, 재처리 UUID, 기대 revision 및 신뢰 주체
     * @return 새 접수 또는 같은 hash의 기존 재처리 접수 결과. 기존 결과는 이후 revision/상태와 무관하게 불변이다.
     * @throws MateException 발송 부재 ADN008, 같은 키의 다른 입력 ADN007, 기대 버전 ADN004,
     * 진행 중이거나 실패 대상 없음 ADN009. 실제 전이 실패/DB 오류를 정상 중복으로 처리하지 않는다.
     */
    fun retry(command: RetryAdminNotificationCommand): AdminNotificationRetryAcceptanceResult
}

/** 같은 키 재전송 hash에는 actor와 시각을 섞지 않는 확정 입력이다. */
data class ConfirmAdminNotificationCommand(
    val requestKey: UUID,
    val target: AdminNotificationTarget,
    val content: AdminNotificationContent,
    val templateReference: AdminNotificationTemplateReference?,
    val actor: AdminNotificationActor,
)

/** 같은 발송의 실패 명단 재개 요청이다. 기대 버전도 요청 hash의 일부다. */
data class RetryAdminNotificationCommand(
    val dispatchId: Long,
    val requestKey: UUID,
    val expectedRevision: Long,
    val actor: AdminNotificationActor,
) {
    init {
        if (dispatchId <= 0 || expectedRevision <= 0) throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
    }
}

/** 상태별 발송 목록 입력이다. */
data class AdminNotificationDispatchPageQuery(
    val pagination: AdminNotificationPageQuery,
    val status: AdminNotificationDispatchStatus?,
)

/** 확정 명단을 커서로 조회하는 입력이다. 커서 부재는 첫 page를 뜻한다. */
data class AdminNotificationRecipientPageQuery(
    val dispatchId: Long,
    val afterAccountId: Long? = null,
    val status: AdminNotificationRecipientStatus? = null,
    val size: Int = 50,
) {
    init {
        if (dispatchId <= 0 || (afterAccountId != null && afterAccountId <= 0) || size !in 1..100) {
            throw MateException(AdminNotificationErrorCode.INVALID_INPUT)
        }
    }
}

/** 목록과 상세에서 공통으로 표시하는 당시 출처/대상과 현재 집계다. 총원은 확정 뒤 불변이다. */
data class AdminNotificationDispatchSummaryResult(
    val dispatchId: Long,
    val target: AdminNotificationTarget,
    val targetSummary: String,
    val title: String,
    val sourceTemplateId: Long?,
    val sourceTemplateName: String?,
    val sourceTemplateRevision: Long?,
    val actor: AdminNotificationActor,
    val confirmedAt: OffsetDateTime,
    val completedAt: OffsetDateTime?,
    val recipientCount: Long,
    val deliveredCount: Long,
    val failedCount: Long,
    val outstandingCount: Long,
    val status: AdminNotificationDispatchStatus,
    val revision: Long,
)

/** 상세에만 포함하는 저장 본문/경로/원래 요청 키다. */
data class AdminNotificationDispatchResult(
    val summary: AdminNotificationDispatchSummaryResult,
    val body: String,
    val actionPath: String?,
    val requestKey: UUID,
)

/** newAcceptance는 HTTP가 202/200을 선택하기 위한 접수 구분이며 전달 상태가 아니다. */
data class AdminNotificationDispatchAcceptanceResult(
    val dispatch: AdminNotificationDispatchResult,
    val newAcceptance: Boolean,
)

/** 발송 요약 목록과 전체 건수다. */
data class AdminNotificationDispatchPageResult(
    val content: List<AdminNotificationDispatchSummaryResult>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)

/** 한 확정 계정의 처리 결과다. 명단의 개인정보와 내용은 포함하지 않는다. */
data class AdminNotificationRecipientResult(
    val accountId: Long,
    val status: AdminNotificationRecipientStatus,
    val attemptCount: Int,
    val totalAttemptCount: Long,
    val failureCode: String?,
)

/** 계정 ID 오름차순의 유한 명단 page다. */
data class AdminNotificationRecipientPageResult(
    val content: List<AdminNotificationRecipientResult>,
    val nextAfterAccountId: Long?,
)

/** 재처리 당시 확정된 결과다. 이후 시도나 상태 변경으로 이 값을 다시 계산하지 않는다. */
data class AdminNotificationRetryResult(
    val dispatchId: Long,
    val requestKey: UUID,
    val acceptedRecipientCount: Long,
    val acceptedRevision: Long,
    val recoveryRound: Long,
    val actor: AdminNotificationActor,
    val acceptedAt: OffsetDateTime,
)

/** 새 재처리인지 기존 결과 재조회인지를 표현한다. */
data class AdminNotificationRetryAcceptanceResult(
    val retry: AdminNotificationRetryResult,
    val newAcceptance: Boolean,
)
