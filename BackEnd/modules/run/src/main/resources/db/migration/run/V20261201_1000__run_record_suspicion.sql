-- 이상 기록 의심 사유(RunSuspicion). 판정·랭킹에는 쓰지 않고 관리자 조회용으로 core에 이벤트로 넘긴다.
-- 이 마이그레이션 전 기록은 검사하지 않았으므로 빈 배열이다.
ALTER TABLE run.records
    ADD COLUMN suspicion_reasons VARCHAR(30)[] NOT NULL DEFAULT '{}'
        CHECK (suspicion_reasons <@ ARRAY ['PACE_TOO_FAST', 'STRIDE_IMPLAUSIBLE', 'NO_CADENCE']::VARCHAR(30)[]);
