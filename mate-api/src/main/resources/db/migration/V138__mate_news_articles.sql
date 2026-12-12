-- 사용자에게 보여 줄 게시글(제목·한 줄 요약·마크다운 본문)과 관리자의 작성/변경 이력을 저장한다.
CREATE TABLE mate_news_articles (
    id BIGSERIAL PRIMARY KEY CHECK (id > 0),
    category TEXT NOT NULL CHECK (category IN ('UPDATE', 'NOTICE')),
    title TEXT NOT NULL CHECK (char_length(title) BETWEEN 1 AND 300),
    summary TEXT NOT NULL CHECK (char_length(summary) BETWEEN 1 AND 200),
    body TEXT NOT NULL CHECK (char_length(body) BETWEEN 1 AND 20000),
    status TEXT NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT', 'PUBLISHED', 'UNPUBLISHED')),
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision > 0),
    first_published_at TIMESTAMPTZ,
    published_at TIMESTAMPTZ,
    unpublished_at TIMESTAMPTZ,
    created_principal TEXT NOT NULL CHECK (btrim(created_principal) <> ''),
    updated_principal TEXT NOT NULL CHECK (btrim(updated_principal) <> ''),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_mate_news_state CHECK (
        (status = 'DRAFT' AND first_published_at IS NULL AND published_at IS NULL AND unpublished_at IS NULL)
        OR (status = 'PUBLISHED' AND first_published_at IS NOT NULL AND published_at IS NOT NULL AND published_at >= first_published_at AND unpublished_at IS NULL)
        OR (status = 'UNPUBLISHED' AND first_published_at IS NOT NULL AND published_at IS NOT NULL AND published_at >= first_published_at AND unpublished_at IS NOT NULL AND unpublished_at >= published_at)
    )
);
COMMENT ON COLUMN mate_news_articles.first_published_at IS '같은 글을 다시 올려도 바꾸지 않는 최초 발행 시각. 최초 발행 알림과 공개 목록 순서의 기준이다.';
COMMENT ON COLUMN mate_news_articles.published_at IS '현재 글이 가장 최근 발행된 시각. 관리자 이력으로 사용하며 공개 목록 순서에는 반영하지 않는다.';
CREATE INDEX idx_mate_news_published ON mate_news_articles (first_published_at DESC, id DESC) WHERE status = 'PUBLISHED';
CREATE INDEX idx_mate_news_category_published ON mate_news_articles (category, first_published_at DESC, id DESC) WHERE status = 'PUBLISHED';
