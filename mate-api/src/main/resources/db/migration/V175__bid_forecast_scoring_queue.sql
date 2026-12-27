-- AI 투찰가를 넣어 볼 차례인 개찰만 담는다. 채점할 개찰을 찾을 때마다 이미 채점한 개찰까지 모두 견주지 않게 한다.
-- 개찰 계산 표에 칸을 더하면, 칸 하나가 바뀔 때마다 업체 배열의 색인까지 다시 쓰므로 표를 따로 둔다.
CREATE TABLE bid_forecast_scoring_queue (
    bid_result_id BIGINT PRIMARY KEY REFERENCES bid_opening_analyses(bid_result_id) ON DELETE CASCADE,
    queued_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE bid_forecast_scoring_queue IS 'AI 투찰가를 넣어 볼 차례인 개찰. 개찰 계산이나 예측이 저장되면 트리거가 넣고, 채점했거나 채점할 수 없는 개찰은 한 시간 뒤 채점 작업이 뺀다.';

-- 이미 있는 줄도 고쳐 잠근다. 그래야 채점 작업이 뺄지 판단하는 사이에 바뀐 개찰을 놓치지 않는다.
CREATE FUNCTION queue_bid_forecast_scoring() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO bid_forecast_scoring_queue (bid_result_id)
    SELECT analysis.bid_result_id
    FROM bid_opening_analyses analysis
    WHERE analysis.bid_notice_id = NEW.bid_notice_id AND analysis.status = 'AVAILABLE'
    ORDER BY analysis.bid_result_id
    ON CONFLICT (bid_result_id) DO UPDATE SET queued_at = CURRENT_TIMESTAMP;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_bid_opening_analyses_queue_scoring
    AFTER INSERT OR UPDATE ON bid_opening_analyses
    FOR EACH ROW EXECUTE FUNCTION queue_bid_forecast_scoring();
CREATE TRIGGER trg_bid_notice_rate_forecasts_queue_scoring
    AFTER INSERT OR UPDATE ON bid_notice_rate_forecasts
    FOR EACH ROW EXECUTE FUNCTION queue_bid_forecast_scoring();
-- 참조 검사를 끄고 자료를 옮겨 넣을 때도 채점할 개찰이 빠지지 않게 한다.
ALTER TABLE bid_opening_analyses ENABLE ALWAYS TRIGGER trg_bid_opening_analyses_queue_scoring;
ALTER TABLE bid_notice_rate_forecasts ENABLE ALWAYS TRIGGER trg_bid_notice_rate_forecasts_queue_scoring;

-- 예측이 있는데 아직 지금 계산으로 채점하지 않은 개찰을 처음 한 번 넣는다. 채점할 수 없는 개찰은 한 시간 뒤 채점 작업이 뺀다.
INSERT INTO bid_forecast_scoring_queue (bid_result_id)
SELECT analysis.bid_result_id
FROM bid_opening_analyses analysis
JOIN bid_notice_rate_forecasts forecast ON forecast.bid_notice_id = analysis.bid_notice_id
LEFT JOIN bid_opening_forecast_outcomes outcome
    ON outcome.bid_result_id = analysis.bid_result_id AND outcome.evaluated_at = analysis.analyzed_at
WHERE analysis.status = 'AVAILABLE' AND outcome.bid_result_id IS NULL;
