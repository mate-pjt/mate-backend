-- 회사 capability 이력을 entry별 시점 역순으로 읽는 ADMIN profile 조회를 지원한다.
CREATE INDEX idx_capability_history_company_entry_valid_from
    ON company_construction_capability_entry_history(
        company_id,
        capability_entry_id,
        valid_from DESC,
        resulting_version DESC
    );

-- PROCESSED G2B report 중 조회 시점에 사용 가능했던 최신 snapshot을 결정적으로 찾는다.
CREATE INDEX idx_procurement_report_snapshots_source_authoritative
    ON procurement_company_report_snapshots(
        source,
        snapshot_date DESC,
        processed_at DESC,
        id DESC
    )
    WHERE status = 'PROCESSED';
