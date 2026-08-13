package kr.co.mate.mate_api.application.port.out.companydocument

/** exact known key 아래의 모든 object version과 delete marker를 제거하는 저장소 경계다. */
fun interface CompanyDocumentPurgeStoragePort {
    fun purgeAllObjectVersions(location: CompanyDocumentStorageLocation): Boolean
}
