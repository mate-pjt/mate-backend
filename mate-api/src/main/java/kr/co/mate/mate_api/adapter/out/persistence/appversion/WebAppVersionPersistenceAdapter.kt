package kr.co.mate.mate_api.adapter.out.persistence.appversion

import kr.co.mate.mate_api.application.port.out.appversion.WebAppVersionPort
import kr.co.mate.mate_api.domain.appversion.WebAppVersions
import kr.co.mate.mate_api.generated.jooq.tables.references.APP_VERSIONS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** app_versions 테이블의 WEB 행 하나를 읽고 덮어쓴다. */
@Repository
class WebAppVersionPersistenceAdapter(
    private val dsl: DSLContext,
) : WebAppVersionPort {
    override fun find(): WebAppVersions? =
        dsl
            .select(APP_VERSIONS.LATEST_VERSION, APP_VERSIONS.MINIMUM_VERSION)
            .from(APP_VERSIONS)
            .where(APP_VERSIONS.PLATFORM.eq(WEB_PLATFORM))
            .fetchOne { WebAppVersions.of(it.value1(), it.value2()) }

    // platform 기본 키 충돌을 기준으로 INSERT ... ON CONFLICT DO UPDATE 한 문장에 저장해, 첫 저장과 동시 저장도 행 하나로 끝난다.
    override fun save(
        versions: WebAppVersions,
        updatedAt: OffsetDateTime,
    ) {
        dsl
            .insertInto(APP_VERSIONS)
            .set(APP_VERSIONS.PLATFORM, WEB_PLATFORM)
            .set(APP_VERSIONS.LATEST_VERSION, versions.latest?.value)
            .set(APP_VERSIONS.MINIMUM_VERSION, versions.minimum?.value)
            .set(APP_VERSIONS.UPDATED_AT, updatedAt)
            .onConflict(APP_VERSIONS.PLATFORM)
            .doUpdate()
            .set(APP_VERSIONS.LATEST_VERSION, versions.latest?.value)
            .set(APP_VERSIONS.MINIMUM_VERSION, versions.minimum?.value)
            .set(APP_VERSIONS.UPDATED_AT, updatedAt)
            .execute()
    }

    private companion object {
        const val WEB_PLATFORM = "WEB"
    }
}
