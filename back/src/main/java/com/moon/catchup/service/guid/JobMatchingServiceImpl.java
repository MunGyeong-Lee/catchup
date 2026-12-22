package com.moon.catchup.service.guid;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.guid.JobAnalysisVo;
import com.moon.catchup.domain.guid.JobMatchVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.service.ai.AiParagraphGenerationProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 선택한 공고만 외부에서 분석하고 소유자별 사실 자료와 서버에서 대조한다.
 * <p>블록명과 후보 자료는 외부 요청에 넣지 않는다. 일치율은 공고 핵심어 중 확인한 비율이며
 * 경력 충족 여부를 단정하지 않는다. 블록 제목에 공고 핵심어가 있으면 해당 단어와 겹치는 소스만 남긴다.
 * 연결을 기다리는 동안 DB 트랜잭션을 유지하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class JobMatchingServiceImpl implements JobMatchingService {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern CONTACT = Pattern.compile(
            "(?i)https?://\\S+|\\S+@\\S+|\\+?\\d[\\d ()-]{7,}\\d|(?:담당자|연락처|주소|이메일|성명|전화번호|채용문의|생년월일|주민등록번호)\\s*[:：]?[^\\n,;]*");
    private static final Pattern KEYWORD = Pattern.compile("[\\p{L}\\d][\\p{L}\\d+#.]*");
    private static final Set<String> GENERIC = Set.of("필수", "우대", "경험", "경력", "관련", "업무", "담당", "이상",
            "가능", "기술", "보유", "활용", "있는", "개발", "지원", "자격", "경험자", "우대사항", "자격요건");
    private final SourceRepository sourceRepository;
    private final AiParagraphGenerationProvider provider;

    @Override
    public JobAnalysisVo analyze(long companyId, String blockTitle) {
        SourceEntity company = this.sourceRepository.findById(companyId)
                .orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
        if (company.getType() != SourceType.TARGET_COMPANY) throw new ApiException(ErrorCode.INVALID_REQUEST);
        Map<String, String> posting = new LinkedHashMap<>();
        for (String field : List.of("content", "jobTitle", "jobDescription", "idealCandidateProfile")) {
            if (company.getDetails().get(field) instanceof String text) {
                String value = CONTACT.matcher(text).replaceAll(" ").strip();
                if (!value.isEmpty()) posting.put(field, value);
            }
        }
        if (posting.isEmpty()) throw new ApiException(ErrorCode.INVALID_REQUEST);
        String output = this.provider.analyzePosting(JSON.writeValueAsString(posting));
        Map<String, List<String>> conditions = readConditions(output, posting);
        Set<String> terms = new LinkedHashSet<>();
        conditions.values().forEach(values -> values.forEach(value -> KEYWORD.matcher(value).results()
                .map(match -> match.group().replaceFirst("[.]$", ""))
                .filter(word -> word.length() > 1 && !word.matches("[0-9.]+") && !GENERIC.contains(word)).forEach(terms::add)));
        if (terms.isEmpty()) return JobAnalysisVo.of(conditions, List.of());
        List<String> blockTermList = terms.stream().filter(word -> contains(blockTitle, word)).toList();
        List<JobMatchVo> matchList = new ArrayList<>();
        for (SourceType type : List.of(SourceType.CAREER_HISTORY, SourceType.EXPERIENCE, SourceType.CERTIFICATION)) {
            if (blockTitle.contains("자격증") && type != SourceType.CERTIFICATION) continue;
            for (SourceEntity source : this.sourceRepository.findByType(type, Pageable.unpaged())) {
                String facts = factText(source);
                List<String> keywordList = terms.stream().filter(word -> contains(facts, word)).toList();
                if (!keywordList.isEmpty() && (blockTermList.isEmpty()
                        || keywordList.stream().anyMatch(blockTermList::contains))) {
                    matchList.add(JobMatchVo.of(source.getId(), source.getName(),
                            Math.round(100f * keywordList.size() / terms.size()), keywordList));
                }
            }
        }
        matchList.sort(Comparator.comparingInt(JobMatchVo::getScore).reversed()
                .thenComparingLong(JobMatchVo::getSourceId));
        return JobAnalysisVo.of(conditions, matchList);
    }

    /**
     * 영문 기술명은 단어 경계를 확인하고 한글은 조사와 붙어 있는 표현도 찾는다.
     * @param text 비교 대상
     * @param word 공고 핵심어
     * @return 일치 여부
     */
    private static boolean contains(String text, String word) {
        if (word.matches("[가-힣]+")) return text.contains(word);
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(word.toLowerCase(Locale.ROOT)) + "(?![a-z0-9])")
                .matcher(text.toLowerCase(Locale.ROOT)).find();
    }

    /**
     * 생성 근거 중 직무 대조에 필요한 필드만 읽는다.
     * @param source 현재 소유자의 후보
     * @return 비교용 문자열
     */
    private static String factText(SourceEntity source) {
        List<String> fieldList = switch (source.getType()) {
            case CAREER_HISTORY -> List.of("role", "description");
            case EXPERIENCE -> List.of("title", "contribution", "technologies", "outcome");
            case CERTIFICATION -> List.of("name");
            default -> List.of();
        };
        StringBuilder facts = new StringBuilder();
        for (String field : fieldList) facts.append(source.getDetails().getOrDefault(field, "")).append(' ');
        return facts.toString();
    }

    /**
     * 원문에 없는 조건, 잘못된 분류와 과도한 결과를 거부한다.
     * @param output 제공자 응답
     * @param posting 요청에 사용한 원문
     * @return 분류별 중복 없는 조건
     * @throws ApiException 형식 또는 근거가 잘못된 경우
     */
    private static Map<String, List<String>> readConditions(String output, Map<String, String> posting) {
        try {
            if (output == null || output.isBlank()) throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
            JsonNode root = JSON.readTree(output);
            if (!root.isObject() || root.size() != 4) throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
            Map<String, List<String>> conditions = new LinkedHashMap<>();
            for (String key : List.of("required", "preferred", "roles", "skills")) {
                JsonNode values = root.path(key);
                if (!values.isArray() || values.size() > 30) throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
                Set<String> phrases = new LinkedHashSet<>();
                for (JsonNode value : values) {
                    if (!value.isString() || value.asString().isBlank() || value.asString().length() > 100
                            || posting.values().stream().noneMatch(text -> text.contains(value.asString()))) {
                        throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
                    }
                    phrases.add(value.asString());
                }
                conditions.put(key, List.copyOf(phrases));
            }
            return conditions;
        } catch (JacksonException exception) {
            throw new ApiException(ErrorCode.AI_GENERATION_INVALID_RESPONSE);
        }
    }
}
