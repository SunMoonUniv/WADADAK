package com.wadadak.run.internal.recording;

import com.wadadak.common.entity.BaseEntity;
import com.wadadak.run.internal.judging.RunSuspicion;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(schema = "run", name = "records")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class RunRecord extends BaseEntity<UUID> {
    @Id
    private UUID id;
    private Instant registeredAt;
    @Column(columnDefinition = "text")
    private String resultJson;
    @Column(columnDefinition = "text")
    private String summaryJson;
    private boolean registrationPublished;
    /** 이상 기록 의심 사유. 결과 JSON에 넣지 않는다(본인 결과 화면에 노출하지 않음) */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.ARRAY)
    private List<RunSuspicion.Reason> suspicionReasons = List.of();

    RunRecord(UUID id, Instant registeredAt, String resultJson, String summaryJson, List<RunSuspicion.Reason> suspicionReasons) {
        this.id = id;
        this.registeredAt = registeredAt;
        this.resultJson = resultJson;
        this.summaryJson = summaryJson;
        this.suspicionReasons = suspicionReasons;
    }

    /** 저장 뒤 더한 값(GPS 코스 등록 기준 등)을 채운다 */
    void replaceJson(String resultJson, String summaryJson) {
        this.resultJson = resultJson;
        this.summaryJson = summaryJson;
    }

    void markRegistrationPublished() {
        this.registrationPublished = true;
    }
}
