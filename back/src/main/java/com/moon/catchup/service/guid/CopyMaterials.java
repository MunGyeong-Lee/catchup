package com.moon.catchup.service.guid;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.guid.CompanyChangeVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidWritingStyleVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.repository.source.SourceRepository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 사본의 소재 연결만 갱신하고 본문, 이미지, 서식과 원본 JSON은 건드리지 않는다. */
public final class CopyMaterials {
    private static final TypeReference<Map<String, Object>> CONTENT = new TypeReference<>() {};

    private CopyMaterials() {}

    /**
     * 현재 선택한 소재 중 소유권을 확인한 사실 소스만 DB 수정 시각과 연결한다.
     * @param content 문서의 저장 필드
     * @param repository 사용자 범위 저장소
     * @return 사실 소스별 현재 수정 시각
     */
    @SuppressWarnings("unchecked")
    public static Map<Long, Instant> factVersions(Map<String, Object> content, SourceRepository repository) {
        Set<Long> ids = new HashSet<>();
        for (Map<String, Object> page : (List<Map<String, Object>>) content.get("pages")) {
            for (Map<String, Object> setting : settings(page)) ids.addAll(materials(setting).getSourceIdList());
        }
        Map<Long, Instant> versions = new HashMap<>();
        if (!ids.isEmpty()) {
            for (SourceEntity source : repository.findOwnedSources(ids)) {
                if (GenerationSourceInputVo.from(source).isFactSource()) {
                    versions.put(source.getId(), source.getUpdatedAt());
                }
            }
        }
        return versions;
    }

    /**
     * 기존 승인을 유지하면서 명시한 소스의 기준 시각만 변경한다. 원본이나 이전 이력은 수정하지 않는다.
     * @param content 사본의 독립된 저장 필드
     * @param versions 승인한 소스별 시각
     */
    public static void approve(Map<String, Object> content, Map<Long, Instant> versions) {
        Map<String, String> approved = new HashMap<>();
        if (content.get("approvedFacts") instanceof Map<?, ?> previous) {
            previous.forEach((id, time) -> approved.put(id.toString(), time.toString()));
        }
        versions.forEach((id, time) -> approved.put(id.toString(), time.toString()));
        content.put("approvedFacts", approved);
    }

    /**
     * 이전 저장 형식도 VO로 읽어 소유자가 더 이상 조회할 수 없는 연결을 제외한다.
     * @param original 현재 저장 필드
     * @param repository 소유자 범위 저장소
     * @param change 명시적인 회사 변경 또는 단순 복제·조회이면 null
     * @return 독립된 저장 필드
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> resolve(Map<String, Object> original, SourceRepository repository,
                                               CompanyChangeVo change) {
        Map<String, Object> content = JsonMapper.shared().convertValue(original, CONTENT);
        Set<Long> ids = new HashSet<>();
        List<Map<String, Object>> pageList = (List<Map<String, Object>>) content.get("pages");
        for (Map<String, Object> page : pageList) {
            for (Map<String, Object> setting : settings(page)) {
                GuidMaterialsVo materials = materials(setting);
                ids.addAll(materials.getSourceIdList());
                ids.addAll(materials.getExcludedIds());
                if (materials.getCompanyId() != null) ids.add(materials.getCompanyId());
                if (setting.get("writingStyle") instanceof Map<?, ?> style) {
                    Long id = GuidWritingStyleVo.from(style).getSourceId();
                    if (id != null) ids.add(id);
                }
            }
        }
        // 직접 작성으로 전환해 현재 소재 목록에서 빠진 위치도 기존 계획의 유효한 연결은 보존한다.
        if (content.get("writingPlan") instanceof Map<?, ?> storedPlan
                && storedPlan.get("sections") instanceof Map<?, ?> previousSections) {
            for (Object value : previousSections.values()) {
                if (value instanceof Map<?, ?> section && section.get("sourceIds") instanceof List<?> planned) {
                    planned.forEach(id -> ids.add(((Number) id).longValue()));
                }
            }
        }
        Set<Long> owned = new HashSet<>();
        if (!ids.isEmpty()) {
            for (SourceEntity source : repository.findOwnedSources(ids)) owned.add(source.getId());
        }
        if (change != null) content.putIfAbsent("writingPlan", new HashMap<String, Object>());
        Map<String, Object> plan = (Map<String, Object>) content.get("writingPlan");
        if (change != null) {
            plan.put("flow", "");
            plan.putIfAbsent("sections", new HashMap<String, Object>());
        }
        Map<String, Object> sections = plan == null ? null : (Map<String, Object>) plan.get("sections");
        if (sections != null) {
            for (Object value : sections.values()) {
                Map<String, Object> section = (Map<String, Object>) value;
                if (section.get("sourceIds") instanceof List<?> selected) {
                    section.put("sourceIds", selected.stream().filter(id -> owned.contains(((Number) id).longValue())).toList());
                }
            }
        }
        Set<String> requested = change == null ? Set.of() : new HashSet<>(change.getPositions());
        Set<String> remaining = new HashSet<>(requested);
        for (Map<String, Object> page : pageList) {
            String prefix = page.get("pageNumber") + ":";
            for (Map<String, Object> setting : settings(page)) {
                List<String> keyList = setting.get("paragraphs") instanceof List<?> paragraphs
                        ? paragraphs.stream().map(item -> prefix + "p" + ((Map<?, ?>) item).get("paragraphId")).toList()
                        : List.of(prefix + "b" + setting.get("blockId"));
                boolean selected = remaining.removeAll(keyList);
                GuidMaterialsVo previous = materials(setting);
                Long company = owned.contains(previous.getCompanyId()) ? previous.getCompanyId() : null;
                List<Long> recommended = company == null ? List.of() : previous.getRecommendedIds().stream()
                        .filter(owned::contains).toList();
                List<Long> excluded = company == null ? List.of() : previous.getExcludedIds().stream()
                        .filter(owned::contains).toList();
                Set<Long> sources = new LinkedHashSet<>(previous.getSourceIdList());
                sources.retainAll(owned);
                if (selected) {
                    if (!Objects.equals(change.getPreviousCompanyId(), company)) throw new ApiException(ErrorCode.INVALID_REQUEST);
                    sources.removeAll(previous.getRecommendedIds());
                    company = change.getCompanyId();
                    recommended = change.getAccepted();
                    excluded = change.getExcluded();
                    sources.addAll(recommended);
                    sources.removeAll(excluded);
                    // 소재 목록에는 직접 고른 자료를 유지하되 변경 위치의 계획에는 재승인한 근거만 넣는다.
                    for (String key : keyList) {
                        if (!requested.contains(key)) continue;
                        Map<?, ?> prior = sections.get(key) instanceof Map<?, ?> value ? value : Map.of();
                        sections.put(key, Map.of("sourceIds", recommended, "direction", "",
                                "tone", Objects.toString(prior.get("tone"), ""),
                                "length", Objects.toString(prior.get("length"), ""),
                                "missing", recommended.isEmpty() ? "새 공고에 맞는 소재를 선택해 주세요." : ""));
                    }
                }
                if (selected || setting.containsKey("materials")) {
                    setting.put("materials", GuidMaterialsVo.of(List.copyOf(sources), previous.getDirectInput(),
                            company, recommended, excluded).toStoredFields());
                }
                if (setting.get("writingStyle") instanceof Map<?, ?> fields) {
                    GuidWritingStyleVo style = GuidWritingStyleVo.from(fields);
                    if (style.getSourceId() != null && !owned.contains(style.getSourceId())) {
                        setting.put("writingStyle", GuidWritingStyleVo.of(null, style.getDirectInput()).toStoredFields());
                    }
                }
            }
        }
        if (!remaining.isEmpty()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        return content;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> settings(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.getOrDefault("blocks", List.of(page));
    }

    private static GuidMaterialsVo materials(Map<String, Object> setting) {
        return setting.get("materials") instanceof Map<?, ?> stored
                ? GuidMaterialsVo.from(stored) : GuidMaterialsVo.of(List.of(), null);
    }
}
