package com.moon.catchup.service.template;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.template.dto.WritingScopeRequest;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.source.SourceRepository;

/**
 * 템플릿과 가이드에 저장하는 작성 조건과 표현 분석 사본을 관리한다.
 * <p>원본이 사라진 과거 버전도 읽을 때마다 연결을 검사한다. 조회는 이력을 변경하지 않으며
 * 자동 설계와 템플릿 없는 직접 작성은 linkOnly로 자료명과 분석 대신 참조 번호와 변경 정보만 저장한다.
 * 다음 저장 시 해제 상태를 기록한다. 새 문서는 템플릿에 연결된 최신 자료로 시작한다.
 */
public final class WritingSettings {
    /** 인스턴스 생성을 제한한다. */
    private WritingSettings() {}

    /**
     * 기존 사본에 사용자 선택을 적용하고 삭제되거나 유형이 바뀐 연결을 제외한다.
     * @param repository 소유자 한정 소스 저장소
     * @param structure 위치 검증용 템플릿
     * @param stored 기존 설정
     * @param request 교체할 범위별 설정 또는 유지할 때 null
     * @param document 문서별 재정의 여부
     * @param refreshList 최신 분석을 적용할 ID
     * @return 현재 사용 가능한 설정과 변경 알림
     * @throws ApiException 잘못된 위치 또는 접근할 수 없는 새 연결
     */
    public static Map<String, Object> resolve(SourceRepository repository, Map<?, ?> structure, Object stored,
            Map<String, WritingScopeRequest> request, boolean document, List<Long> refreshList) {
        Map<String, Object> previous = fields(stored);
        if (previous.isEmpty() && (request == null || request.isEmpty())) return Map.of();
        Map<String, Object> personal = fields(previous.get("personal"));
        Map<String, Object> defaults = fields(previous.get("defaults"));
        Map<String, Object> overrides = fields(previous.get("overrides"));
        if (request != null) {
            Map<String, Object> replacement = document ? overrides : defaults;
            replacement.clear();
            Set<String> positions = positions(structure);
            request.forEach((key, value) -> {
                if (!positions.contains(key) || value == null) throw invalid();
                Map<String, Object> scope = new LinkedHashMap<>();
                if (value.isLinkOnly()) scope.put("linkOnly", true);
                if (value.getRules() != null) scope.put("rules", value.getRules());
                if (value.getTone() != null) scope.put("tone", value.getTone());
                if (value.getDesign() != null) scope.put("design", value.getDesign());
                if (value.getExclusions() != null) scope.put("exclusions", value.getExclusions());
                if (value.getLength() != null) scope.put("length", value.getLength());
                if (value.getAi() != null) scope.put("ai", value.getAi());
                List<Long> referenceList = value.getReferences();
                if (referenceList != null) {
                    if (referenceList.stream().anyMatch(id -> id == null || id < 1)
                            || new HashSet<>(referenceList).size() != referenceList.size()) throw invalid();
                    scope.put("references", referenceList);
                }
                if (!scope.isEmpty()) replacement.put(key, scope);
            });
        }
        Map<String, Object> oldCopies = fields(previous.get("copies"));
        Map<String, Object> copies = new LinkedHashMap<>();
        List<Long> changedList = new ArrayList<>();
        List<String> detachedList = new ArrayList<>();
        if (previous.get("detached") instanceof List<?> names) names.forEach(name -> detachedList.add(name.toString()));
        Set<Long> referenceIds = new LinkedHashSet<>(references(personal));
        for (Map<String, Object> scopes : List.of(defaults, overrides)) {
            scopes.values().forEach(scope -> referenceIds.addAll(references(fields(scope))));
        }
        Map<Long, SourceEntity> available = new HashMap<>();
        if (!referenceIds.isEmpty()) {
            for (SourceEntity source : repository.findOwnedSources(referenceIds)) {
                if (source.getType() == SourceType.REFERENCE) available.put(source.getId(), source);
            }
        }
        boolean linkOnly = Boolean.TRUE.equals(fields(defaults.get("global")).get("linkOnly"))
                || Boolean.TRUE.equals(fields(overrides.get("global")).get("linkOnly"));
        for (long id : referenceIds) {
            String copyKey = String.valueOf(id);
            SourceEntity source = available.get(id);
            Map<String, Object> old = fields(oldCopies.get(copyKey));
            if (source == null || !old.isEmpty() && !Objects.equals(old.get("generation"),
                    Objects.toString(source.getReferenceGeneration(), null))) {
                if (old.isEmpty()) throw invalid();
                String name = old.get("name").toString();
                if (!detachedList.contains(name)) detachedList.add(name);
                continue;
            }
            Map<String, Object> current = snapshot(source, linkOnly);
            if (document && !old.isEmpty() && (!linkOnly || old.containsKey("linkOnly")) && !current.equals(old)
                    && (refreshList == null || !refreshList.contains(id))) {
                changedList.add(id);
                copies.put(copyKey, old);
            } else {
                copies.put(copyKey, current);
            }
        }
        for (Map<String, Object> scopes : List.of(defaults, overrides)) {
            scopes.replaceAll((key, raw) -> {
                Map<String, Object> scope = fields(raw);
                if (scope.containsKey("references")) {
                    scope.put("references", references(scope).stream()
                            .filter(id -> copies.containsKey(id.toString())).toList());
                }
                return scope;
            });
        }
        if (defaults.isEmpty() && overrides.isEmpty() && detachedList.isEmpty() && personal.isEmpty()) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("defaults", defaults);
        result.put("overrides", overrides);
        result.put("copies", copies);
        result.put("changed", changedList);
        result.put("detached", detachedList);
        if (personal.containsKey("references")) {
            personal.put("references", references(personal).stream()
                    .filter(id -> copies.containsKey(id.toString())).toList());
        }
        if (!personal.isEmpty()) result.put("personal", personal);
        return result;
    }

    /**
     * JSONB가 작은 ID를 정수로 복원하는 경우도 같은 ID로 비교한다.
     * @param scope 범위별 작성 조건
     * @return 선택 순서를 유지한 식별자 목록
     */
    private static List<Long> references(Map<String, Object> scope) {
        if (!(scope.get("references") instanceof List<?> ids)) return List.of();
        return ids.stream().map(value -> ((Number) value).longValue()).toList();
    }

    /** 현재 계정을 다시 읽지 않고 최초 저장한 개인 설정을 적용한다.
     * @param settings 문서 사본
     * @param position 블록 또는 문단 키
     * @return 위치별 적용 결과
     */
    public static Map<String, Object> effective(Map<String, Object> settings, String position) {
        return effective(settings, position, fields(settings.get("personal")));
    }

    /**
     * 필드별로 개인 기본값, 템플릿 전체와 위치, 문서 전체와 위치 순으로 덮어쓴다.
     * @param settings 검증된 문서 사본
     * @param position 블록 또는 문단 키
     * @param personal 개인 설정이 없으면 빈 맵
     * @return 원본이나 사실 정보가 없는 표현 지침
     */
    public static Map<String, Object> effective(Map<String, Object> settings, String position,
                                                 Map<String, Object> personal) {
        Map<String, Object> result = new LinkedHashMap<>(personal);
        for (String level : List.of("defaults", "overrides")) {
            Map<String, Object> scopes = fields(settings.get(level));
            result.putAll(fields(scopes.get("global")));
            result.putAll(fields(scopes.get(position)));
        }
        result.remove("linkOnly");
        if (result.remove("references") instanceof List<?> ids) {
            Map<String, Object> copies = fields(settings.get("copies"));
            result.put("styleHints", ids.stream().map(id -> fields(copies.get(id.toString())).get("analysis"))
                    .filter(Objects::nonNull).toList());
        }
        return result;
    }

    /** @param source 소유자 검증을 마친 자료
     * @param linkOnly 이름과 분석을 보관하지 않는 자동 설계 여부
     * @return 원문을 제외한 분석과 변경 판별 정보 */
    private static Map<String, Object> snapshot(SourceEntity source, boolean linkOnly) {
        Map<String, Object> copy = new HashMap<>();
        copy.put("name", linkOnly ? "레퍼런스 #" + source.getId() : source.getName());
        if (source.getReferenceGeneration() != null) copy.put("generation", source.getReferenceGeneration().toString());
        copy.put("revision", Objects.toString(source.getUpdatedAt(), ""));
        if (linkOnly) {
            copy.put("linkOnly", true);
            return copy;
        }
        Map<String, String> analysis = source.getAnalysisEdit() == null
                ? source.getAnalysisResult() : source.getAnalysisEdit();
        if (analysis != null) copy.put("analysis", analysis);
        return copy;
    }

    /** @param structure 저장된 구조
     * @return 블록 또는 문항 내 문단의 고유 위치 */
    private static Set<String> positions(Map<?, ?> structure) {
        Set<String> positions = new HashSet<>();
        positions.add("global");
        for (Object item : (List<?>) structure.get("pages")) {
            Map<String, Object> page = fields(item);
            if (page.get("blocks") instanceof List<?> blocks) {
                blocks.forEach(block -> positions.add("b" + fields(block).get("id")));
            } else {
                for (Object id : (List<?>) page.get("paragraphIds")) {
                    positions.add("p" + page.get("headingId") + "_" + id);
                }
            }
        }
        return positions;
    }

    /**
     * 조회 시점에만 의미가 있는 변경 알림은 버전의 변경으로 기록하지 않는다.
     * @param settings 조회용 설정
     * @return 저장할 설정
     */
    public static Map<String, Object> stored(Map<String, Object> settings) {
        Map<String, Object> result = new LinkedHashMap<>(settings);
        result.remove("changed");
        return result;
    }

    /** @param value JSON 객체 또는 생략한 필드
     * @return 원본 변경 없이 편집할 수 있는 필드 */
    private static Map<String, Object> fields(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> map) map.forEach((key, field) -> result.put(key.toString(), field));
        return result;
    }

    /** @return 타 계정 자료의 존재를 노출하지 않는 입력 오류 */
    private static ApiException invalid() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("writing_settings", "작성 위치와 레퍼런스를 확인해 주세요."));
    }
}
