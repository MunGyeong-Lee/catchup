package com.moon.catchup.domain.guid;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/** 선택한 소재와 직접 입력한 소재를 담는다. */
@Getter
public final class GuidMaterialsVo {
    private final List<Long> sourceIdList;
    private final String directInput;
    private final Long companyId;
    private final List<Long> recommendedIds;
    private final List<Long> excludedIds;

    /**
     * 소재 선택과 직접 입력값을 초기화한다.
     *
     * @param sourceIdList 선택한 소스 식별자 목록
     * @param directInput 직접 입력한 소재
     * @param companyId 지원회사
     * @param recommendedIds 선택한 추천 소재
     * @param excludedIds 제외한 후보
     */
    private GuidMaterialsVo(List<Long> sourceIdList, String directInput, Long companyId,
                            List<Long> recommendedIds, List<Long> excludedIds) {
        this.companyId = companyId;
        this.recommendedIds = recommendedIds;
        this.excludedIds = excludedIds;
        this.sourceIdList = sourceIdList;
        this.directInput = directInput;
    }

    /**
     * 소재 선택과 직접 입력값을 담는 값 객체를 만든다.
     *
     * @param sourceIdList 선택한 소스 식별자 목록
     * @param directInput 직접 입력한 소재
     * @return 초기화한 값 객체
     */
    public static GuidMaterialsVo of(List<Long> sourceIdList, String directInput) {
        return of(sourceIdList, directInput, null, List.of(), List.of());
    }

    /**
     * 문서의 블록 또는 문항에 회사별 선택과 제외를 보관한다. 생성은 sourceIdList만 읽는다.
     * @param sourceIdList 추천에서 수락한 소재를 포함한 최종 선택
     * @param directInput 수동 입력
     * @param companyId 지원회사
     * @param recommendedIds 회사 교체 시 해제할 추천 소재
     * @param excludedIds 추천에서 제외한 후보
     * @return 독립적인 소재 사본
     * @throws ApiException 선택·제외가 충돌하거나 회사 없는 추천인 경우
     */
    public static GuidMaterialsVo of(List<Long> sourceIdList, String directInput, Long companyId,
                                     List<Long> recommendedIds, List<Long> excludedIds) {
        if ((companyId == null && (!recommendedIds.isEmpty() || !excludedIds.isEmpty()))
                || !sourceIdList.containsAll(recommendedIds) || !Collections.disjoint(sourceIdList, excludedIds)
                || (companyId != null && sourceIdList.contains(companyId))) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        return new GuidMaterialsVo(List.copyOf(sourceIdList), directInput, companyId,
                List.copyOf(recommendedIds), List.copyOf(excludedIds));
    }

    /**
     * 저장 필드로 값 객체를 초기화한다.
     *
     * @param fields JSONB에 저장한 필드
     */
    private GuidMaterialsVo(Map<?, ?> fields) {
        List<?> storedSourceIdList = (List<?>) fields.get("sourceIds");
        if (storedSourceIdList != null) {
            this.sourceIdList = storedSourceIdList.stream().map(GuidMaterialsVo::readSourceId).toList();
        } else {
            List<?> storedSourceList = (List<?>) fields.get("sources");
            this.sourceIdList = storedSourceList == null ? List.of() : storedSourceList.stream()
                    .map(source -> readSourceId(((Map<?, ?>) source).get("sourceId")))
                    .toList();
        }
        this.companyId = fields.get("companyId") == null ? null : readSourceId(fields.get("companyId"));
        this.recommendedIds = readIds(fields.get("recommendedIds"));
        this.excludedIds = readIds(fields.get("excludedIds"));
        this.directInput = (String) fields.get("directInput");
    }

    /**
     * 저장 필드에서 소재 식별자와 직접 입력값을 복원한다. 기존 소스 객체는 식별자만 읽는다.
     *
     * @param fields JSONB에 저장한 필드
     * @return 복원한 값 객체
     */
    public static GuidMaterialsVo from(Map<?, ?> fields) {
        return new GuidMaterialsVo(fields);
    }

    /**
     * 소재 선택과 직접 입력값을 JSONB 저장 필드로 변환한다.
     *
     * @return 작성 설정의 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (this.companyId != null) {
            fields.put("companyId", this.companyId);
            fields.put("recommendedIds", this.recommendedIds);
            fields.put("excludedIds", this.excludedIds);
        }
        fields.put("sourceIds", this.sourceIdList);
        if (this.directInput != null) {
            fields.put("directInput", this.directInput);
        }
        return Collections.unmodifiableMap(fields);
    }

    /**
     * 기존 가이드에 없는 추천 목록은 빈 값으로 복원한다.
     * @param stored 저장된 배열
     * @return 소스 식별자 목록
     */
    private static List<Long> readIds(Object stored) {
        return stored instanceof List<?> ids ? ids.stream().map(GuidMaterialsVo::readSourceId).toList() : List.of();
    }

    /**
     * 저장값의 정수 식별자를 읽는다.
     *
     * @param value JSONB에서 읽은 원본 값
     * @return 소재 소스 식별자
     * @throws IllegalArgumentException 정수 식별자가 아닌 경우
     */
    private static long readSourceId(Object value) {
        return switch (value) {
            case Integer sourceId -> sourceId.longValue();
            case Long sourceId -> sourceId;
            case null, default -> throw new IllegalArgumentException("Invalid material sourceId");
        };
    }
}
