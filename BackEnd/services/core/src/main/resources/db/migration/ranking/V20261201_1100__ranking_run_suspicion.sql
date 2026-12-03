-- 이상 기록 의심 사유 복사본(run RunSuspicion → RunSessionEndedEvent). 관리자 조회 전용, 랭킹 계산에는 쓰지 않는다.
-- 이 마이그레이션 전 기록은 검사하지 않았으므로 빈 배열이다.
-- 버전은 run 마이그레이션(V20261201_1000)과 겹치지 않게 둔다: core 테스트가 run 마이그레이션도 함께 읽는다.
ALTER TABLE ranking.distance_run_records
    ADD COLUMN suspicion_reasons VARCHAR(30)[] NOT NULL DEFAULT '{}';
-- 관리자 목록: 의심 사유가 있는 삭제 안 된 기록을 최근 순으로
CREATE INDEX distance_run_records_suspicious_idx ON ranking.distance_run_records(registered_at DESC)
    WHERE cardinality(suspicion_reasons) > 0 AND NOT deleted;
