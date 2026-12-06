package kr.co.mate.mate_api.domain.companyprofile.query

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** 회사 정보 화면의 묶음 옆에 붙이는 자료 최신 상태다. NONE은 표시할 것이 없다는 뜻이다. */
enum class CompanyProfileDataStatus {
    NONE,
    NO_DATA_THIS_YEAR,
    COLLECTING,
    FETCH_FAILED,
    NEW_DATA_PENDING,
}

/**
 * 상태를 따로 판단하는 회사 정보 묶음과 그 묶음에 자료를 채우는 수집 단계·변경 제안 종류다.
 *
 * 시공능력평가와 공공 인증은 같은 조달 보고서 단계(G2B_CAPABILITY_REPORT)가 함께 반영한다.
 * 공사실적은 변경 제안 없이 바로 저장되므로 제안 종류가 없다(null).
 */
enum class CompanyProfileDataSection(
    val stepType: CompanyProfileEnrichmentStepType,
    val proposalFieldType: CompanyProfileProposalFieldType?,
) {
    CONSTRUCTION_CAPABILITY(CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT, CompanyProfileProposalFieldType.CAPABILITY_AMOUNT),
    PUBLIC_CERTIFICATION(CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT, CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION),
    PUBLIC_PROCUREMENT_PERFORMANCE(CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE, null),
}

/**
 * 한 묶음의 상태를 정하는 데 쓰는 사실이다.
 *
 * @property latestCollectionStepStatus 취소되지 않은 가장 최근 수집 실행(재조회 또는 이 회사 등록에 쓴 가입 수집)에서 이 묶음 단계의 상태. 수집 기록이 없으면 null
 * @property hasPendingProposalItem 결정을 기다리는 변경 제안 항목이 있는지
 * @property dataYears 화면에 보이는 저장 항목마다의 자료 연도(한국 시간). 연도를 알 수 없는 항목은 null, 저장 항목이 없으면 빈 목록
 */
data class CompanyProfileDataSectionFacts(
    val latestCollectionStepStatus: CompanyProfileEnrichmentStepStatus?,
    val hasPendingProposalItem: Boolean,
    val dataYears: List<Int?>,
)

/**
 * 회사 정보 묶음의 자료 최신 상태를 하나로 정하는 정책이다. "올해"는 주입된 Clock의 한국 시간 연도다.
 *
 * 위에서부터 처음 맞는 상태 하나를 고른다.
 * 1. COLLECTING: 최근 수집 단계가 아직 끝나지 않음(대기, 처리 중, 자동 재시도 예정). 곧 다른 판단이 바뀌므로 가장 먼저 본다.
 * 2. NEW_DATA_PENDING: 결정 대기 변경 제안 항목이 있음. 사용자가 할 일이 있고 새 자료가 왔다는 최신 사실이라 실패·오래됨보다 앞선다.
 * 3. FETCH_FAILED: 최근 수집 단계가 영구 실패 또는 사업자 정보 불일치로 끝남. 자료가 오래된 이유를 설명하므로 연도 판단보다 앞선다.
 * 4. NO_DATA_THIS_YEAR: 올해 자료 연도를 가진 저장 항목이 하나도 없음(저장 항목 없음 포함).
 * 5. NONE: 그 밖.
 *
 * 단계의 NO_DATA는 따로 보지 않는다. NO_DATA면 저장값이 바뀌지 않아 4번 연도 판단으로 드러나고,
 * 조달 보고서 반영은 재조회 실행 없이도 저장값을 갱신하므로 오래된 NO_DATA가 새 자료를 가릴 수 있기 때문이다.
 */
class CompanyProfileDataStatusPolicy(
    private val clock: Clock,
) {
    /** @return 한국 시간 기준 올해 연도 */
    fun currentYear(): Int = LocalDate.ofInstant(clock.instant(), SEOUL).year

    /**
     * @param facts 한 묶음의 최근 수집 단계 상태, 대기 제안 여부, 저장 항목 자료 연도
     * @return 판단표에서 처음 맞는 상태. 맞는 것이 없으면 NONE
     */
    fun decide(facts: CompanyProfileDataSectionFacts): CompanyProfileDataStatus {
        val step = facts.latestCollectionStepStatus
        val currentYear = currentYear()
        return when {
            step != null && !step.terminal -> CompanyProfileDataStatus.COLLECTING
            facts.hasPendingProposalItem -> CompanyProfileDataStatus.NEW_DATA_PENDING
            step in FAILED_STEP_STATUSES -> CompanyProfileDataStatus.FETCH_FAILED
            facts.dataYears.none { it == currentYear } -> CompanyProfileDataStatus.NO_DATA_THIS_YEAR
            else -> CompanyProfileDataStatus.NONE
        }
    }

    companion object {
        private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        private val FAILED_STEP_STATUSES =
            setOf(CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE, CompanyProfileEnrichmentStepStatus.IDENTITY_MISMATCH)

        /**
         * 시공능력평가 항목의 자료 연도다. 평가연도보다 관측일을 먼저 쓴다.
         * 평가는 매년 7월 말 공시라서 평가연도를 쓰면 1~7월에는 모든 회사가 올해 자료 없음이 되기 때문이다.
         *
         * @param snapshotDate 외부 조달 보고서 관측일. 수기 입력이면 null
         * @param assessmentYear 평가연도. 보고서 관측에는 없을 수 있음
         * @return 관측일 연도, 없으면 평가연도, 둘 다 없으면 null(연도 모름)
         */
        fun capabilityDataYear(
            snapshotDate: LocalDate?,
            assessmentYear: Int?,
        ): Int? = snapshotDate?.year ?: assessmentYear

        /**
         * 공공 인증 항목의 자료 연도다.
         *
         * @param snapshotDate 외부 조달 보고서 관측일. 수기 입력이면 null
         * @param confirmedAt 값이 확정된 시각
         * @return 관측일 연도, 없으면 확정 시각의 한국 시간 연도
         */
        fun certificationDataYear(
            snapshotDate: LocalDate?,
            confirmedAt: OffsetDateTime,
        ): Int = snapshotDate?.year ?: confirmedAt.atZoneSameInstant(SEOUL).year
    }
}
