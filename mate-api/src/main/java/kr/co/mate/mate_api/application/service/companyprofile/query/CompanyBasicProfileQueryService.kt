package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfileAddressResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfilePrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfileResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfilePhotoViewUrlPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.CompanyErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 회사 기본 정보 조회 권한과 저장값의 공개 결과 조합을 소유한다. */
@Service
class CompanyBasicProfileQueryService(
    private val authorization: CompanyAuthorizationUseCase,
    private val readPort: CompanyBasicProfileReadPort,
    private val viewUrls: CompanyProfilePhotoViewUrlPort,
) : GetCompanyBasicProfileUseCase {
    /** 다른 회사의 존재를 노출하지 않도록 권한 확인 뒤 현재 저장 profile을 반환한다. */
    @Transactional(readOnly = true)
    override fun get(command: GetCompanyBasicProfileCommand): CompanyBasicProfileResult {
        // 요청 계정이 대상 회사의 기본 정보를 볼 수 있는지 먼저 확인한다.
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_VIEW)

        // 외부 재수집 없이 회사와 현재 대표 업종의 저장값을 한 번에 읽는다.
        val profile = readPort.findActive(command.companyId) ?: throw MateException(CompanyErrorCode.COMPANY_NOT_FOUND)

        // 주소가 전혀 없으면 null로 접고, 사진 key는 짧은 수명 URL로 바꿔 공개 결과를 만든다.
        return profile.toBasicProfileResult(viewUrls)
    }
}

/**
 * 저장 계층이 읽은 회사 기본 정보를 공개 조회 결과로 바꾼다. 조회와 저장 뒤 재조회가 같은 응답 모양을 쓰도록 함께 사용한다.
 *
 * @receiver 삭제되지 않은 회사 한 건의 저장값
 * @param viewUrls 저장된 사진 key를 화면에 보여 줄 짧은 수명 URL로 바꾸는 저장소 경계
 * @return 주소 세 값이 모두 없으면 주소를 null로 접고, 사진이 없으면 사진 URL이 null인 공개 결과
 */
internal fun CompanyBasicProfileReadModel.toBasicProfileResult(viewUrls: CompanyProfilePhotoViewUrlPort): CompanyBasicProfileResult =
    CompanyBasicProfileResult(
        companyId = companyId,
        companyName = companyName,
        businessNumber = businessNumber,
        representativeName = representativeName,
        verificationStatus = verificationStatus,
        address = addressResult(),
        telephoneNumber = telephoneNumber,
        establishedYear = establishedYear,
        openingDate = openingDate,
        profilePhotoUrl = profilePhotoKey?.let { photoViewUrl(viewUrls, companyId, it) },
        primaryIndustry = primaryIndustry?.let { CompanyBasicProfilePrimaryIndustryResult(it.code, it.name) },
        primaryIndustries = primaryIndustries.map { CompanyBasicProfilePrimaryIndustryResult(it.code, it.name) },
        updatedAt = updatedAt,
        registrationRepresentativeLicense = registrationRepresentativeLicense,
    )

/** 주소 세 값이 모두 없으면 주소 자체가 없다는 공개 의미로 변환한다. */
private fun CompanyBasicProfileReadModel.addressResult(): CompanyBasicProfileAddressResult? =
    if (zipCode == null && baseAddress == null && detailAddress == null) {
        null
    } else {
        CompanyBasicProfileAddressResult(zipCode, baseAddress, detailAddress)
    }

private val photoLog = LoggerFactory.getLogger(CompanyBasicProfileQueryService::class.java)

/**
 * 사진 URL 서명이 실패해도 기본 정보 조회·저장 응답은 그대로 돌려주도록 사진만 비운다.
 * 사진 서명 오류로 업종·주소 저장 transaction이 rollback되지 않게 하기 위해서다.
 */
private fun photoViewUrl(
    viewUrls: CompanyProfilePhotoViewUrlPort,
    companyId: Long,
    storageKey: String,
): String? =
    try {
        viewUrls.createViewUrl(companyId, storageKey)
    } catch (failure: MateException) {
        AppLog.warn(photoLog, "COMPANY_PROFILE_PHOTO_VIEW_URL_FAILED", "companyId=$companyId")
        null
    }
