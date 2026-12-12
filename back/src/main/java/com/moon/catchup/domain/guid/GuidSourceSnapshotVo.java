package com.moon.catchup.domain.guid;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.moon.catchup.domain.source.SourceType;
import lombok.Getter;

/** 가이드 작성에 사용할 소스의 저장 당시 값을 담는다. */
@Getter
public final class GuidSourceSnapshotVo {
    private final Long sourceId;
    private final SourceType sourceType;
    private final String name;
    private final Map<String, Object> details;
    private final List<UUID> attachmentReferences;

    /**
     * 선택한 소스의 복사본을 초기화한다.
     *
     * @param sourceId 원본 소스 식별자
     * @param sourceType 원본 소스 유형
     * @param name 소스 표시 이름
     * @param details 복사한 소스 상세값
     * @param attachmentReferences 저장한 첨부 식별자 목록
     */
    private GuidSourceSnapshotVo(Long sourceId,
                                 SourceType sourceType,
                                 String name,
                                 Map<String, Object> details,
                                 List<UUID> attachmentReferences) {
        this.sourceId = sourceId;
        this.sourceType = sourceType;
        this.name = name;
        this.details = details;
        this.attachmentReferences = attachmentReferences;
    }

    /**
     * 선택한 소스의 복사본을 담는 값 객체를 만든다.
     *
     * @param sourceId 원본 소스 식별자
     * @param sourceType 원본 소스 유형
     * @param name 소스 표시 이름
     * @param details 복사한 소스 상세값
     * @param attachmentReferences 저장한 첨부 식별자 목록
     * @return 초기화한 값 객체
     */
    public static GuidSourceSnapshotVo of(Long sourceId,
                                          SourceType sourceType,
                                          String name,
                                          Map<String, Object> details,
                                          List<UUID> attachmentReferences) {
        return new GuidSourceSnapshotVo(Objects.requireNonNull(sourceId, "sourceId"),
                Objects.requireNonNull(sourceType, "sourceType"),
                Objects.requireNonNull(name, "name"),
                immutableObject(details),
                List.copyOf(attachmentReferences));
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private GuidSourceSnapshotVo(Map<?, ?> fields) {
        this.sourceId = switch (fields.get("sourceId")) {
            case Integer sourceId -> sourceId.longValue();
            case Long sourceId -> sourceId;
            case null, default -> throw new IllegalArgumentException("Invalid stored guid integer field: sourceId");
        };
        this.sourceType = SourceType.valueOf((String) fields.get("sourceType"));
        this.name = Objects.requireNonNull((String) fields.get("name"), "name");
        this.details = immutableObject((Map<?, ?>) fields.get("details"));
        List<?> storedAttachmentList = (List<?>) fields.get("attachmentReferences");
        this.attachmentReferences = storedAttachmentList.stream()
                .map(reference -> UUID.fromString((String) reference))
                .toList();
    }

    /**
     * 저장 필드에서 선택한 소스의 복사본을 복원한다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static GuidSourceSnapshotVo from(Map<?, ?> fields) {
        return new GuidSourceSnapshotVo(fields);
    }

    /**
     * 선택한 소스의 복사본을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        return Map.of("sourceId", this.sourceId,
                "sourceType", this.sourceType.name(),
                "name", this.name,
                "details", this.details,
                "attachmentReferences", this.attachmentReferences.stream().map(UUID::toString).toList());
    }

    /**
     * 소스 상세값에 포함된 모든 객체와 배열을 불변 복사한다.
     *
     * @param fields JSON으로 저장할 상세값
     * @return 중첩 값과 null을 보존한 불변 맵
     */
    private static Map<String, Object> immutableObject(Map<?, ?> fields) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        fields.forEach((key, value) -> {
            if (!(key instanceof String field)) {
                throw new IllegalArgumentException("Stored guid object keys must be strings");
            }
            snapshot.put(field, immutableValue(value));
        });
        return Collections.unmodifiableMap(snapshot);
    }

    /**
     * 저장값을 불변 JSON 값으로 복사한다.
     *
     * @param value 복사할 값
     * @return 불변 JSON 값
     */
    private static Object immutableValue(Object value) {
        return switch (value) {
            case null -> null;
            case Map<?, ?> object -> immutableObject(object);
            case List<?> list -> list.stream().map(GuidSourceSnapshotVo::immutableValue).toList();
            case String text -> text;
            case Boolean flag -> flag;
            case Byte number -> number;
            case Short number -> number;
            case Integer number -> number;
            case Long number -> number;
            case BigInteger number -> number;
            case Float number -> number;
            case Double number -> number;
            case BigDecimal number -> number;
            default -> throw new IllegalArgumentException("Source details must contain JSON values");
        };
    }
}
