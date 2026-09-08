package kr.co.mate.mate_api.application.port.input.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeKind
import kr.co.mate.mate_api.domain.companymembership.membershipchange.CompanyMembershipChangeRequestStatus
import java.util.UUID

/** 기존 구성원에게 고정 변경안을 제출한다. 기존 직접 변경 API의 성공 의미는 바꾸지 않는다. */
fun interface CreateCompanyMembershipChangeRequestUseCase {
    /**
     * 최신 version의 유효한 동일 상태는 NO_CHANGE이며 소속·요청·알림을 쓰거나 key를 예약하지 않는다.
     * 현재 담당자 자격과 요청 조회 범위를 충족한 동일 CREATE key 재시도는 원 요청의 현재 결과를 REUSED로 반환한다.
     * 대상 상태가 달라져도 새 요청을 만들거나 알림을 다시 저장하지 않는다.
     * @param command 현재 담당자, 원 소속 version, 변경 종류별 payload와 재시도 key
     * @return 신규 요청, 동일 제안 재사용 또는 쓰기 없는 동일 상태 결과
     * @throws kr.co.mate.mate_api.global.exception.MateException 자격·version·유효 대기 요청·key가 충돌한 경우
     */
    fun create(command: CreateCompanyMembershipChangeRequestCommand): CreateCompanyMembershipChangeRequestResult
}

/** 현재 적격 담당자가 요청을 취소한다. 원 발행자의 과거 자격만으로 취소할 수 없다. */
fun interface CancelCompanyMembershipChangeRequestUseCase {
    /**
     * @param command 현재 담당자와 요청 version, 같은 취소 재시도 key
     * @return 취소 결과 또는 같은 key의 원래 결과 참조
     * @throws kr.co.mate.mate_api.global.exception.MateException 무효 확정은 commit 후 충돌로 알리고 자격·version 충돌도 구분한다
     */
    fun cancel(command: CancelCompanyMembershipChangeRequestCommand): CompanyMembershipChangeRequestResult
}

/** 대상 본인 또는 현재 적격 담당자의 범위 안에서 상세를 조회한다. */
fun interface GetCompanyMembershipChangeRequestUseCase {
    /**
     * @param query 활성 계정과 조회할 요청 ID
     * @return 고정 snapshot·실효 상태. 과거 소속 종료 뒤에도 대상 본인은 조회할 수 있다
     * @throws kr.co.mate.mate_api.global.exception.MateException 계정·요청 ID가 양수가 아니면 입력 오류,
     * 계정이 없거나 비활성·삭제 상태이면 계정 오류. 없는 요청과 조회 범위 밖은 동일한 not found
     */
    fun get(query: GetCompanyMembershipChangeRequestQuery): CompanyMembershipChangeRequestResult
}

/** 권한과 실효 상태를 적용한 뒤 정렬·페이지·전체 수를 계산한다. */
interface GetCompanyMembershipChangeRequestsUseCase {
    /**
     * @param query 현재 회사 담당자의 회사와 선택 필터, 0 기반 page 및 1..100 size
     * @return 볼 수 있는 요청만 포함한 페이지. 일치하는 항목이 없으면 content는 빈 목록
     * @throws kr.co.mate.mate_api.global.exception.MateException page가 음수, size가 1..100 밖, companyId 누락,
     * 계정·회사·지정한 membership ID가 양수가 아니면 입력 오류. 계정이 없거나 비활성·삭제 상태이면 계정 오류,
     * 현재 소속 회사가 companyId와 다르거나 소속이 없으면 회사 자격 오류
     */
    fun findCompanyPage(query: CompanyMembershipChangeRequestsQuery): CompanyMembershipChangeRequestPageResult

    /**
     * @param query 대상 본인의 status와 0 기반 page 및 1..100 size. companyId와 membershipId는 지정하지 않는다
     * @return 과거 소속을 포함한 본인 대상 요청 페이지. 일치하는 항목이 없으면 content는 빈 목록
     * @throws kr.co.mate.mate_api.global.exception.MateException page가 음수, size가 1..100 밖, 계정 ID가 양수가 아니거나
     * companyId 또는 membershipId를 지정하면 입력 오류. 계정이 없거나 비활성·삭제 상태이면 계정 오류
     */
    fun findMyPage(query: CompanyMembershipChangeRequestsQuery): CompanyMembershipChangeRequestPageResult
}

/** 생성 시 종류에 해당하는 필드만 전달하며 permissionCodes는 최종 전체 leaf 목록이다. */
data class CreateCompanyMembershipChangeRequestCommand(
    val actorAccountId: Long,
    val membershipId: Long,
    val expectedMembershipVersion: Long,
    val requestKey: UUID,
    val kind: CompanyMembershipChangeKind,
    val positionId: Long? = null,
    val permissionCodes: List<String>? = null,
)

/** 명시 취소를 수행하는 현재 담당자와 원 요청 version이다. */
data class CancelCompanyMembershipChangeRequestCommand(
    val actorAccountId: Long,
    val changeRequestId: Long,
    val expectedRequestVersion: Long,
    val requestKey: UUID,
)

/** 상세 조회자는 활성 계정이어야 하며 요청 ID만으로 권한을 얻지 않는다. */
data class GetCompanyMembershipChangeRequestQuery(
    val accountId: Long,
    val changeRequestId: Long,
)

/** 회사 목록과 본인 목록의 필터. status는 DB 원시 PENDING이 아닌 실효 상태다. */
data class CompanyMembershipChangeRequestsQuery(
    val accountId: Long,
    val companyId: Long? = null,
    val membershipId: Long? = null,
    val status: CompanyMembershipChangeRequestStatus? = null,
    val page: Int = 0,
    val size: Int = 20,
)
