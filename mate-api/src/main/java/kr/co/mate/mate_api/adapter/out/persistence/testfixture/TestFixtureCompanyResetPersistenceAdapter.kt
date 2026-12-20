package kr.co.mate.mate_api.adapter.out.persistence.testfixture

import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetCommand
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetOutcome
import kr.co.mate.mate_api.application.port.out.testfixture.TestFixtureCompanyResetPort
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import org.jooq.DSLContext
import org.springframework.stereotype.Component

/**
 * DB의 외래키 목록을 읽어 테스트 데이터에 딸린 행을 모두 찾고, 한 SQL 문장으로 함께 지우는 adapter다.
 *
 * 회사·소속·서류·사업자 식별 정보는 서로 순환해서 참조하고 외래키가 삭제를 막도록(RESTRICT) 되어 있다.
 * 테이블마다 지우는 순서를 손으로 관리하면 새 테이블이 생길 때마다 깨지므로, 대신 다음처럼 동작한다.
 *
 * 1. 동시에 들어온 초기화끼리는 트랜잭션 잠금(advisory lock)으로 한 번에 하나만 돈다.
 * 2. 출발점(가짜 증명서 서류, 테스트 번호의 회사·사업자 식별 정보) 행을 잠그며 찾는다.
 *    서류 교체 승인과 같은 순서(서류 → 회사 → 사업자)로 잠가 서로 기다리다 멈추지 않게 한다.
 *    가짜 증명서 판본이 있는 서류를 먼저 잠근 뒤, 잠근 상태에서 실제 판본이 섞였거나 실제 회사에 연결된 서류를 뺀다.
 *    판본을 더하려면 서류 행을 참조 잠금해야 하므로, 잠근 뒤에 본 판본 목록은 이 트랜잭션이 끝날 때까지 바뀌지 않는다.
 * 3. 외래키 목록을 따라 그 행을 참조하는 자식 행을 잠그며 찾고, 더 이상 새 행이 없을 때까지 반복한다.
 * 4. 찾은 회사·사업자 식별 정보가 모두 테스트 번호인지 확인한다. 하나라도 아니면 아무것도 지우지 않고 실패한다.
 * 5. 찾은 행을 테이블마다 삭제하는 여러 삭제 구문을 WITH로 묶어 한 문장으로 실행한다.
 *    PostgreSQL은 외래키 검사를 문장이 끝날 때 하므로 순환 참조여도 함께 지워진다.
 *
 * 행 위치(ctid)는 같은 트랜잭션에서 행을 잠근 뒤에는 바뀌지 않아 2·3단계에서 찾은 행을 5단계에서 그대로 지울 수 있다.
 * 반드시 호출자의 트랜잭션 안에서 실행해야 한다. 계정처럼 지우면 안 되는 테이블에 닿으면 아무것도 지우지 않고 실패한다.
 */
@Component
@TestFixtureEnabled
class TestFixtureCompanyResetPersistenceAdapter(
    private val dsl: DSLContext,
) : TestFixtureCompanyResetPort {
    override fun deleteAll(command: TestFixtureCompanyResetCommand): TestFixtureCompanyResetOutcome {
        dsl.fetch("SELECT pg_advisory_xact_lock(hashtext(?))", RESET_LOCK_KEY)
        val childrenByParent = loadForeignKeys().groupBy { it.parentTable }
        val targets = linkedMapOf<String, MutableSet<String>>()
        val pending = ArrayDeque<Pair<String, Set<String>>>()

        /** 처음 찾은 행만 대상에 더하고, 그 행의 자식을 찾도록 대기열에 넣는다. */
        fun addTargets(
            table: String,
            rowIds: Collection<String>,
        ) {
            val known = targets.getOrPut(table) { mutableSetOf() }
            val fresh = rowIds.filterTo(mutableSetOf()) { it !in known }
            if (fresh.isEmpty()) return
            check(table !in PROTECTED_TABLES) { "Test fixture reset must not delete rows of $table" }
            known += fresh
            pending += table to fresh
        }

        // 가짜 증명서만 올린 서류와 테스트 번호의 회사·사업자 식별 정보에서 출발한다.
        val numbers = command.businessNumbers.toTypedArray()
        val hashes = command.certificateSha256s.toTypedArray()
        addTargets("company_documents", keepFixtureOnlyDocuments(lockRowIds(DOCUMENT_CANDIDATES, hashes), hashes, numbers))
        addTargets("companies", lockRowIds(COMPANY_ROOTS, numbers))
        addTargets("business_identities", lockRowIds(BUSINESS_IDENTITY_ROOTS, numbers))

        // 외래키를 따라 새로 찾은 행을 참조하는 자식 행을 끝까지 찾는다.
        while (pending.isNotEmpty()) {
            val (parent, rowIds) = pending.removeFirst()
            for (foreignKey in childrenByParent[parent].orEmpty()) {
                addTargets(foreignKey.childTable, lockChildRowIds(foreignKey, rowIds))
            }
        }

        val deletable = targets.filterValues { it.isNotEmpty() }
        if (deletable.isEmpty()) return TestFixtureCompanyResetOutcome(emptyMap())
        requireOnlyFixtureBusinesses(deletable, numbers)
        return TestFixtureCompanyResetOutcome(deleteInOneStatement(deletable))
    }

    /** 현재 schema의 모든 외래키를 자식 테이블·컬럼과 부모 테이블·컬럼 짝으로 읽는다. 복합 외래키는 컬럼 순서를 지킨다. */
    private fun loadForeignKeys(): List<ForeignKey> =
        dsl
            .fetch(
                """
                SELECT child.relname AS child_table,
                       parent.relname AS parent_table,
                       (SELECT string_agg(a.attname, ',' ORDER BY k.ord)
                          FROM unnest(c.conkey) WITH ORDINALITY AS k(attnum, ord)
                          JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum) AS child_columns,
                       (SELECT string_agg(a.attname, ',' ORDER BY k.ord)
                          FROM unnest(c.confkey) WITH ORDINALITY AS k(attnum, ord)
                          JOIN pg_attribute a ON a.attrelid = c.confrelid AND a.attnum = k.attnum) AS parent_columns
                FROM pg_constraint c
                JOIN pg_class child ON child.oid = c.conrelid
                JOIN pg_class parent ON parent.oid = c.confrelid
                JOIN pg_namespace ns ON ns.oid = child.relnamespace
                WHERE c.contype = 'f' AND ns.nspname = current_schema()
                ORDER BY child.relname, c.conname
                """.trimIndent(),
            ).map {
                ForeignKey(
                    childTable = it.get("child_table", String::class.java).identifier(),
                    childColumns = it.get("child_columns", String::class.java).split(',').map(String::identifier),
                    parentTable = it.get("parent_table", String::class.java).identifier(),
                    parentColumns = it.get("parent_columns", String::class.java).split(',').map(String::identifier),
                )
            }

    /** 잠근 서류 중 모든 판본이 가짜 증명서이고, 회사가 없거나 테스트 회사에 연결된 서류만 남긴다. */
    private fun keepFixtureOnlyDocuments(
        lockedRowIds: List<String>,
        hashes: Array<String>,
        numbers: Array<String>,
    ): List<String> {
        if (lockedRowIds.isEmpty()) return emptyList()
        return dsl
            .fetch(
                """
                SELECT CAST(t.ctid AS text) FROM company_documents t
                WHERE t.ctid = ANY(CAST(? AS tid[]))
                  AND NOT EXISTS (SELECT 1 FROM company_document_versions v WHERE v.document_id = t.id AND v.sha256 <> ALL(?))
                  AND (t.company_id IS NULL OR t.company_id IN (SELECT c.id FROM companies c WHERE c.business_number = ANY(?)))
                """.trimIndent(),
                lockedRowIds.toTypedArray(),
                hashes,
                numbers,
            ).map { it.get(0, String::class.java) }
    }

    private fun lockRowIds(
        sql: String,
        vararg bindings: Array<String>,
    ): List<String> = dsl.fetch(sql, *bindings).map { it.get(0, String::class.java) }

    /** 외래키를 따라 테스트 번호가 아닌 회사·사업자에 닿았으면 실제 데이터가 섞인 것이므로 지우지 않고 멈춘다. */
    private fun requireOnlyFixtureBusinesses(
        targets: Map<String, Set<String>>,
        numbers: Array<String>,
    ) {
        for (table in BUSINESS_TABLES) {
            val rowIds = targets[table] ?: continue
            val foreign =
                dsl
                    .fetchOne(
                        """
                        SELECT count(*) FROM "$table"
                        WHERE ctid = ANY(CAST(? AS tid[])) AND (business_number IS NULL OR business_number <> ALL(?))
                        """.trimIndent(),
                        rowIds.toTypedArray(),
                        numbers,
                    )?.get(0, Long::class.java) ?: 0L
            check(foreign == 0L) { "Test fixture reset reached $foreign non-fixture rows of $table" }
        }
    }

    /** 부모 행 위치 목록을 참조하는 자식 행을 잠그고 위치를 돌려준다. 복합 외래키는 컬럼 묶음 전체로 비교한다. */
    private fun lockChildRowIds(
        foreignKey: ForeignKey,
        parentRowIds: Set<String>,
    ): List<String> {
        val childColumns = foreignKey.childColumns.joinToString(", ") { "c.\"$it\"" }
        val parentColumns = foreignKey.parentColumns.joinToString(", ") { "p.\"$it\"" }
        return lockRowIds(
            """
            SELECT CAST(c.ctid AS text) FROM "${foreignKey.childTable}" c
            WHERE ($childColumns) IN (SELECT $parentColumns FROM "${foreignKey.parentTable}" p WHERE p.ctid = ANY(CAST(? AS tid[])))
            ORDER BY c.ctid
            FOR UPDATE OF c
            """.trimIndent(),
            parentRowIds.toTypedArray(),
        )
    }

    /** 테이블마다 삭제 구문을 만들어 WITH로 묶고 한 문장으로 실행한 뒤 테이블별 삭제 건수를 돌려준다. */
    private fun deleteInOneStatement(targets: Map<String, Set<String>>): Map<String, Int> {
        val tables = targets.keys.toList()
        val deletes =
            tables.withIndex().joinToString(",\n") { (index, table) ->
                "d$index AS (DELETE FROM \"$table\" WHERE ctid = ANY(CAST(? AS tid[])) RETURNING 1)"
            }
        val counts = tables.indices.joinToString(", ") { "(SELECT count(*) FROM d$it) AS c$it" }
        val bindings = tables.map { targets.getValue(it).toTypedArray() }.toTypedArray()
        val record = requireNotNull(dsl.fetchOne("WITH $deletes\nSELECT $counts", *bindings))
        return tables
            .withIndex()
            .associate { (index, table) -> table to record.get(index, Long::class.java).toInt() }
            .filterValues { it > 0 }
    }

    /** 자식 테이블의 컬럼 묶음이 부모 테이블의 컬럼 묶음을 참조하는 외래키 하나다. */
    private data class ForeignKey(
        val childTable: String,
        val childColumns: List<String>,
        val parentTable: String,
        val parentColumns: List<String>,
    )
}

private val IDENTIFIER = Regex("^[a-z_][a-z0-9_]*$")

/** 외래키 목록에서 읽은 테이블·컬럼 이름을 SQL에 넣기 전에 소문자 밑줄 이름인지 확인한다. */
private fun String.identifier(): String = also { require(IDENTIFIER.matches(it)) { "Unexpected database identifier" } }

private const val RESET_LOCK_KEY = "mate-test-fixture-company-reset"

/** 가짜 증명서 판본이 하나라도 있는 서류. 잠근 뒤 [TestFixtureCompanyResetPersistenceAdapter]가 실제 데이터가 섞인 서류를 뺀다. */
private val DOCUMENT_CANDIDATES =
    """
    SELECT CAST(t.ctid AS text) FROM company_documents t
    WHERE EXISTS (SELECT 1 FROM company_document_versions v WHERE v.document_id = t.id AND v.sha256 = ANY(?))
    ORDER BY t.ctid
    FOR UPDATE OF t
    """.trimIndent()

private const val COMPANY_ROOTS =
    "SELECT CAST(t.ctid AS text) FROM companies t WHERE t.business_number = ANY(?) ORDER BY t.ctid FOR UPDATE"

private const val BUSINESS_IDENTITY_ROOTS =
    "SELECT CAST(t.ctid AS text) FROM business_identities t WHERE t.business_number = ANY(?) ORDER BY t.ctid FOR UPDATE"

/** 지우기 전에 사업자번호가 모두 테스트 번호인지 확인하는 테이블이다. */
private val BUSINESS_TABLES = listOf("companies", "business_identities")

/** 테스트 데이터와 함께 지워지면 안 되는 테이블. 여기에 닿으면 외래키 구조가 바뀐 것이므로 초기화를 멈춘다. */
private val PROTECTED_TABLES =
    setOf(
        "accounts",
        "admin_accounts",
        "industries",
        "regions",
        "bid_notices",
        "procurement_company_report_snapshots",
        "procurement_company_report_companies",
    )
