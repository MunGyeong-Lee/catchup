package com.moon.catchup.service.preference;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.controller.preference.dto.WritingPreferenceRequest;
import com.moon.catchup.domain.preference.WritingPreferenceEntity;
import com.moon.catchup.domain.preference.WritingPreferenceVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.repository.auth.AccountRepository;
import com.moon.catchup.repository.preference.WritingPreferenceRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정별 기본값을 관리한다.
 * <p>원본 계정의 설정은 탈퇴와 통합 시 FK로 삭제한다. 이전된 문서의 사본과 대상 계정의 설정은 유지한다.
 * 레퍼런스 세대를 함께 대조해 유형을 되돌려도 과거 즐겨찾기를 복원하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class WritingPreferenceServiceImpl implements WritingPreferenceService {
    private final AccountRepository accountRepository;
    private final WritingPreferenceRepository writingPreferenceRepository;
    private final SourceRepository sourceRepository;
    private final TemplateRepository templateRepository;

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public WritingPreferenceVo get(UUID revision) {
        UUID owner = CurrentUser.id();
        if (owner == null && revision == null) return WritingPreferenceVo.of(null, Map.of(), Map.of());
        if (owner == null) throw new ApiException(ErrorCode.UNAUTHENTICATED);
        WritingPreferenceEntity saved = this.writingPreferenceRepository.findById(owner).orElse(null);
        UUID current = saved == null ? owner : saved.getRevision();
        if (saved == null) {
            if (revision != null && !current.equals(revision)) throw new ApiException(ErrorCode.PREFERENCES_CHANGED);
            return WritingPreferenceVo.of(current, Map.of(), Map.of());
        }
        Map<String, Object> personal = new HashMap<>(saved.getInstructions());
        Map<Long, String> available = this.generations(List.copyOf(saved.getFavorites().keySet()));
        List<Long> referenceList = saved.getFavorites().keySet().stream().sorted()
                .filter(id -> saved.getFavorites().get(id).equals(available.get(id))).toList();
        if (!referenceList.isEmpty()) personal.put("references", referenceList);
        Map<TemplateDocumentType, Long> templates = this.templates(saved.getTemplates());
        // 삭제와 유형 변경도 화면에서 본 설정을 무효화한다. 분리된 연결은 다시 저장하지 않는다.
        if (referenceList.size() != saved.getFavorites().size() || templates.size() != saved.getTemplates().size()) {
            String state = current + "/" + referenceList + "/" + templates.values().stream().sorted().toList();
            current = UUID.nameUUIDFromBytes(state.getBytes(StandardCharsets.UTF_8));
        }
        if (revision != null && !current.equals(revision)) throw new ApiException(ErrorCode.PREFERENCES_CHANGED);
        return WritingPreferenceVo.of(current, personal, templates);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public WritingPreferenceVo update(WritingPreferenceRequest req) {
        UUID owner = CurrentUser.id();
        if (owner == null) throw new ApiException(ErrorCode.UNAUTHENTICATED);
        this.accountRepository.findForUpdateByUserId(owner).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
        this.get(req.getRevision());
        List<Long> referenceList = Objects.requireNonNullElse(req.getReferences(), List.of());
        Map<Long, String> favorites = this.generations(referenceList);
        Map<TemplateDocumentType, Long> templates = Objects.requireNonNullElse(req.getTemplates(), Map.of());
        if (favorites.size() != referenceList.size() || !templates.equals(this.templates(templates))) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        Map<String, String> instructions = new HashMap<>();
        instructions.put("tone", req.getTone());
        instructions.put("design", req.getDesign());
        instructions.put("rules", req.getRules());
        instructions.put("exclusions", req.getExclusions());
        instructions.values().removeIf(value -> value == null || value.isBlank());
        WritingPreferenceEntity entity = WritingPreferenceEntity.builder().userId(owner).revision(UUID.randomUUID())
                .instructions(instructions).templates(templates).favorites(favorites).build();
        this.writingPreferenceRepository.save(entity);
        return this.get(entity.getRevision());
    }

    /** 본인 소유의 현재 레퍼런스만 읽는다.
     * @param referenceList 즐겨찾기 후보
     * @return ID별 세대, 최초 세대는 빈 문자열
     */
    private Map<Long, String> generations(List<Long> referenceList) {
        Map<Long, String> generations = new HashMap<>();
        if (!referenceList.isEmpty()) {
            for (SourceEntity source : this.sourceRepository.findOwnedSources(new HashSet<>(referenceList))) {
                if (source.getType() == SourceType.REFERENCE) {
                    generations.put(source.getId(), Objects.toString(source.getReferenceGeneration(), ""));
                }
            }
        }
        return generations;
    }

    /** 같은 유형의 본인 템플릿만 남긴다.
     * @param templates 유형별 후보
     * @return 현재 선택 가능한 기본 템플릿
     */
    private Map<TemplateDocumentType, Long> templates(Map<TemplateDocumentType, Long> templates) {
        Map<TemplateDocumentType, Long> available = new HashMap<>();
        templates.forEach((type, id) -> this.templateRepository.findById(id)
                .filter(template -> template.getDocumentType() == type).ifPresent(template -> available.put(type, id)));
        return available;
    }
}
