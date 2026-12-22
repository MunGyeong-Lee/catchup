package com.moon.catchup.service.source;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceExtractionVo;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import com.moon.catchup.service.guid.PortfolioReferenceImages;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 기존 소스는 AI에 전송하지 않고 추출이 끝난 뒤 요청자 범위에서만 비교 값을 읽는다. */
@Service
@RequiredArgsConstructor
public class SourceExtractionServiceImpl implements SourceExtractionService {
    private static final Map<SourceType, List<String>> FIELDS = Map.of(
            SourceType.CAREER_HISTORY, List.of("organization", "historyType", "role", "startMonth", "endMonth", "description"),
            SourceType.EXPERIENCE, List.of("title", "organization", "startMonth", "endMonth", "contribution", "outcome", "technologies"),
            SourceType.CERTIFICATION, List.of("name", "issuer", "issuedOn", "expiresOn"),
            SourceType.OTHER_TEXT, List.of("content"));
    private static final List<String> COMPARISON_FIELDS = List.of("organization", "role", "startMonth",
            "endMonth", "title", "name", "issuer", "issuedOn");
    private final SourceAttachmentValidator sourceAttachmentValidator;
    private final AiParagraphGenerationProvider aiParagraphGenerationProvider;
    private final SourceRepository sourceRepository;
    private static final JsonMapper RESPONSE_MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    /** {@inheritDoc} */
    @Override
    public SourceExtractionVo extract(MultipartFile file) {
        List<String> imageList;
        try {
            SourceAttachmentValidator.File checked = this.sourceAttachmentValidator.validate(List.of(file)).getFirst();
            imageList = PortfolioReferenceImages.convert(checked.getType(), file.getBytes());
        } catch (SourceAttachmentValidator.SizeLimitExceededException exception) {
            throw new ApiException(ErrorCode.PAYLOAD_TOO_LARGE);
        } catch (IllegalArgumentException | IOException | UncheckedIOException exception) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("file", "첨부 파일의 형식과 내용을 확인해 주세요."));
        }
        String output = this.aiParagraphGenerationProvider.extractSources(imageList, schema());
        List<Map<String, String>> candidateList = parse(output);
        List<Map<String, String>> existingList = this.sourceRepository.findAll(Pageable.unpaged()).stream()
                .filter(source -> FIELDS.containsKey(source.getType()))
                .map(SourceExtractionServiceImpl::comparison).toList();
        return SourceExtractionVo.of(candidateList, existingList);
    }

    /**
     * 유형별 허용 필드와 제공자 응답 규격을 일치시킨다.
     * @return 지원 유형마다 허용한 문자열 필드만 포함하는 구조화 응답 규격
     */
    private static Map<String, Object> schema() {
        List<Map<String, Object>> variantList = new ArrayList<>();
        FIELDS.forEach((type, fields) -> {
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sourceType", Map.of("type", "string", "enum", List.of(type.name())));
            properties.put("sourceName", Map.of("type", "string"));
            properties.put("evidence", Map.of("type", "string"));
            fields.forEach(field -> properties.put(field, Map.of("type", "string")));
            variantList.add(Map.of("type", "object", "additionalProperties", false,
                    "properties", properties, "required", properties.keySet()));
        });
        return Map.of("type", "object", "additionalProperties", false, "required", List.of("candidates"),
                "properties", Map.of("candidates", Map.of("type", "array", "items", Map.of("anyOf", variantList))));
    }

    /**
     * 후보 전체를 검증한다. 누락된 사실은 빈 문자열로 두고 등록 시 기존 검증을 적용한다.
     * @param output 제공자 원문
     * @return 허용된 유형과 근거를 포함한 목록
     * @throws ApiException 잘못된 응답이 하나라도 있는 경우
     */
    private List<Map<String, String>> parse(String output) {
        try {
            if (output == null || output.isBlank()) throw invalidResponse();
            JsonNode root = RESPONSE_MAPPER.readTree(output);
            JsonNode candidates = root.path("candidates");
            if (root.size() != 1 || !candidates.isArray() || candidates.size() > 50) throw invalidResponse();
            List<Map<String, String>> candidateList = new ArrayList<>();
            for (JsonNode candidate : candidates) {
                SourceType type = SourceType.fromRequest(candidate.path("sourceType").asString(""));
                if (type == null || !FIELDS.containsKey(type)) throw invalidResponse();
                List<String> fieldList = new ArrayList<>(FIELDS.get(type));
                fieldList.addAll(List.of("sourceType", "sourceName", "evidence"));
                if (candidate.size() != fieldList.size()) throw invalidResponse();
                Map<String, String> values = new LinkedHashMap<>();
                for (String field : fieldList) {
                    JsonNode value = candidate.path(field);
                    if (!value.isString() || value.asString().length() > 4000) throw invalidResponse();
                    values.put(field, value.asString().strip());
                }
                if (values.get("sourceName").isBlank() || values.get("evidence").isBlank()
                        || values.get("evidence").length() > 500
                        || FIELDS.get(type).stream().allMatch(field -> values.get(field).isBlank())) throw invalidResponse();
                candidateList.add(Map.copyOf(values));
            }
            return candidateList;
        } catch (JacksonException | IllegalArgumentException exception) {
            throw invalidResponse();
        }
    }

    /**
     * 중복 비교에 필요 없는 본문과 식별자를 제외한다.
     * @param source 현재 사용자의 사실 소스
     * @return 유형과 비교 필드
     */
    private static Map<String, String> comparison(SourceEntity source) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("sourceType", source.getType().name());
        values.put("sourceName", source.getName());
        for (String field : COMPARISON_FIELDS) {
            Object value = source.getDetails().get(field);
            if (value != null) values.put(field, value.toString());
        }
        return Map.copyOf(values);
    }

    /**
     * 제공자 응답이나 원문을 노출하지 않는 오류를 만든다.
     * @return 잘못된 응답 오류
     */
    private static ApiException invalidResponse() {
        return new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
    }
}
