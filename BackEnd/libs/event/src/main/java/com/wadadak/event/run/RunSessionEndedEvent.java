package com.wadadak.event.run;

import com.wadadak.event.IntegrationEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Registered record. Key: runRecordId; free runs have no courseId.
 *
 * @param suspicionReasons 이상 기록 의심 사유(PACE_TOO_FAST · STRIDE_IMPLAUSIBLE · NO_CADENCE · MOCK_LOCATION). 관리자 조회용, 판정에 쓰지 않는다.
 *                         필드가 없던 이전 메시지는 빈 목록으로 받는다
 */
public record RunSessionEndedEvent(UUID eventId, Instant occurredAt,
        UUID runRecordId, UUID memberId, UUID courseId, boolean completed,
        double distanceMeters, int courseElapsedSeconds, int courseDistanceMeters,
        double recognizedDistanceMeters, double progress, boolean reviewEligible,
        Instant completedAt, Instant startedAt, Instant endedAt, Instant registeredAt,
        String policyVersion, List<String> suspicionReasons) implements IntegrationEvent {

    public RunSessionEndedEvent {
        suspicionReasons = suspicionReasons == null ? List.of() : List.copyOf(suspicionReasons);
    }

    /** 의심 사유 없음. 기존 호출(테스트·이벤트 재구성)용 */
    public RunSessionEndedEvent(UUID eventId, Instant occurredAt,
            UUID runRecordId, UUID memberId, UUID courseId, boolean completed,
            double distanceMeters, int courseElapsedSeconds, int courseDistanceMeters,
            double recognizedDistanceMeters, double progress, boolean reviewEligible,
            Instant completedAt, Instant startedAt, Instant endedAt, Instant registeredAt,
            String policyVersion) {
        this(eventId, occurredAt, runRecordId, memberId, courseId, completed, distanceMeters, courseElapsedSeconds,
                courseDistanceMeters, recognizedDistanceMeters, progress, reviewEligible, completedAt, startedAt, endedAt,
                registeredAt, policyVersion, List.of());
    }
}
