package com.moon.catchup.service.template;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** 자료 원본과 이름, 계정 식별자를 제외하고 분석 범위별로 제안을 요청한다. */
@Service
@RequiredArgsConstructor
public class ReferenceTemplateServiceImpl implements ReferenceTemplateService {
    private static final Map<String, List<String>> FIELDS = Map.of("LAYOUT", List.of("layout"),
            "STRUCTURE", List.of("sequence"), "WRITING_STYLE", List.of("style"),
            "VISUAL_STYLE", List.of("size", "color"));
    private final SourceRepository sourceRepository;
    private final AiParagraphGenerationProvider provider;

    /** {@inheritDoc} */
    @Override
    public ReferenceTemplateVo suggest(List<Long> referenceList, TemplateDocumentType type, String rules) {
        if (referenceList == null || referenceList.isEmpty() || referenceList.stream().anyMatch(id -> id == null || id < 1)
                || new HashSet<>(referenceList).size() != referenceList.size()) throw invalid();
        Map<Long, SourceEntity> sources = new HashMap<>();
        for (SourceEntity source : this.sourceRepository.findOwnedSources(new HashSet<>(referenceList))) {
            if (source.getType() == SourceType.REFERENCE) sources.put(source.getId(), source);
        }
        if (sources.size() != referenceList.size()) throw invalid();
        List<Map<String, String>> analysisList = new ArrayList<>();
        List<Map<String, String>> automaticList = new ArrayList<>();
        for (Long id : referenceList) {
            SourceEntity source = sources.get(id);
            Map<String, String> analysis = source.getAnalysisEdit() == null
                    ? source.getAnalysisResult() : source.getAnalysisEdit();
            if (analysis == null) throw invalid();
            List<?> scopes = source.getDetails().get("referenceScopes") instanceof List<?> values ? values : List.of("AUTO");
            Map<String, String> selected = new HashMap<>();
            FIELDS.forEach((scope, keys) -> {
                if (scopes.contains("AUTO") || scopes.contains(scope)) {
                    for (String key : keys) {
                        String value = analysis.get(key);
                        if (value != null && !value.isBlank()) selected.put(key, value);
                    }
                }
            });
            if (selected.isEmpty()) throw invalid();
            if (scopes.contains("AUTO")) automaticList.add(selected);
            else analysisList.add(selected);
        }
        // 명시한 범위와 AUTO가 겹치면 명시한 자료에서만 해당 항목을 가져온다.
        for (Map<String, String> automatic : automaticList) {
            for (Map<String, String> selected : analysisList) automatic.keySet().removeAll(selected.keySet());
        }
        automaticList.stream().filter(analysis -> !analysis.isEmpty()).forEach(analysisList::add);
        String input = JsonMapper.shared().writeValueAsString(Map.of("references", analysisList,
                "type", Objects.toString(type, "AUTO"), "rules", Objects.toString(rules, "")));
        String output = this.provider.designTemplate(input, ReferenceLayout.schema());
        return ReferenceLayout.read(output, referenceList, type);
    }

    /** @return 접근 불가와 분석 미완료를 구별하지 않는 오류 */
    private static ApiException invalid() {
        return new ApiException(ErrorCode.VALIDATION_FAILED,
                Map.of("references", "본인 레퍼런스와 분석 완료 여부를 확인해 주세요."));
    }
}
