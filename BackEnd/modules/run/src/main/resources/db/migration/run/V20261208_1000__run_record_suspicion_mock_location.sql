-- 이상 기록 의심 사유에 MOCK_LOCATION(앱이 모의 위치를 감지해 그 구간을 GAP으로 보냄)을 더한다.
ALTER TABLE run.records DROP CONSTRAINT records_suspicion_reasons_check;
ALTER TABLE run.records
    ADD CONSTRAINT records_suspicion_reasons_check
        CHECK (suspicion_reasons <@ ARRAY ['PACE_TOO_FAST', 'STRIDE_IMPLAUSIBLE', 'NO_CADENCE', 'MOCK_LOCATION']::VARCHAR(30)[]);
