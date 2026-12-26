package com.moon.catchup.service.guid;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.guid.dto.CoverLetterDraftRequest;
import com.moon.catchup.controller.guid.dto.CoverLetterGuidBodiesUpdateRequest;
import com.moon.catchup.controller.guid.dto.CoverLetterGuidCreateRequest;
import com.moon.catchup.controller.guid.dto.CoverLetterGuidUpdateRequest;
import com.moon.catchup.controller.guid.dto.CoverLetterPageRequest;
import com.moon.catchup.controller.guid.dto.CoverLetterParagraphRequest;
import com.moon.catchup.controller.guid.dto.DocumentDraftRequest;
import com.moon.catchup.controller.guid.dto.GridDraftRequest;
import com.moon.catchup.controller.guid.dto.GridGuidBodiesUpdateRequest;
import com.moon.catchup.controller.guid.dto.GridGuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GridGuidPageRequest;
import com.moon.catchup.controller.guid.dto.GridGuidUpdateRequest;
import com.moon.catchup.controller.guid.dto.GuidBlockRequest;
import com.moon.catchup.controller.guid.dto.GuidBodiesUpdateRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidMaterialsRequest;
import com.moon.catchup.controller.guid.dto.GuidUpdateRequest;
import com.moon.catchup.controller.guid.dto.GuidWritingStyleRequest;
import com.moon.catchup.domain.generation.GenerationSourceInputVo;
import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.CoverLetterPageVo;
import com.moon.catchup.domain.guid.CoverLetterParagraphVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidPageVo;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidBodyVo;
import com.moon.catchup.domain.guid.GuidContentVo;
import com.moon.catchup.domain.guid.GuidDesignVo;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidImageVo;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidSummaryVo;
import com.moon.catchup.domain.guid.GuidType;
import com.moon.catchup.domain.guid.GuidUpdateVo;
import com.moon.catchup.domain.guid.GuidVersionReason;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.guid.GuidWritingStyleVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.ReferenceTemplateVo;
import com.moon.catchup.domain.template.TemplateBlockType;
import com.moon.catchup.domain.template.TemplateEntity;
import com.moon.catchup.domain.template.TemplateLayoutType;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.GuidVersionRepository;
import com.moon.catchup.repository.guid.PortfolioReferenceRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import com.moon.catchup.service.preference.WritingPreferenceService;
import com.moon.catchup.service.source.SourceAttachmentCleanup;
import com.moon.catchup.service.template.WritingSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가이드 등록과 수정 요청을 검증해 저장하고 가이드 조회와 삭제를 처리한다.
 *
 * <p>등록은 원본 템플릿 구조를 복사하고, 수정은 저장된 복사본의 순서에 따라 작성 설정을 저장한다.
 */
@Service
@RequiredArgsConstructor
public class GuidServiceImpl implements GuidService {
    private final GuidRepository guidRepository;
    private final PortfolioReferenceRepository portfolioReferenceRepository;
    private final TemplateRepository templateRepository;
    private final SourceRepository sourceRepository;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final GuidVersionRecorder guidVersionRecorder;
    private final GuidVersionRepository guidVersionRepository;
    private final WritingPreferenceService writingPreferenceService;

    /** {@inheritDoc} */
    @Override
    @Transactional
    public long createDraft(DocumentDraftRequest req, List<String> headingList, List<Long> matchIdList,
                            ReferenceTemplateVo proposal, UUID preferenceRevision) {
        Map<String, Object> personal = this.writingPreferenceService.get(preferenceRevision).getPersonal();
        GuidMaterialsVo materials = this.createMaterials(req.getMaterials());
        GuidContentVo content;
        boolean customLayout = req instanceof GridDraftRequest grid && (grid.isTwoColumns() || grid.isRepeatProjects());
        if (req instanceof CoverLetterDraftRequest letter) {
            List<List<String>> questionList = proposal == null ? List.of(headingList) : proposal.getPages().stream()
                    .map(page -> page.getBlocks().stream().map(GridTemplateBlockVo::getTitle).toList()).toList();
            List<ParagraphTemplatePageVo> pageList = new ArrayList<>();
            List<CoverLetterPageVo> answerList = new ArrayList<>();
            for (List<String> topics : questionList) {
                int number = pageList.size() + 1;
                List<Integer> paragraphIds = IntStream.rangeClosed(1, topics.size()).boxed().toList();
                pageList.add(ParagraphTemplatePageVo.of(number, paragraphIds));
                List<CoverLetterParagraphVo> paragraphList = paragraphIds.stream().map(id ->
                        CoverLetterParagraphVo.of(id, number == 1 && id == 1 && letter.getParagraph() != null
                                ? letter.getParagraph() : personal.containsKey("rules") ? "" : topics.get(id - 1))).toList();
                String question = number == 1 && letter.getQuestion() != null && !letter.getQuestion().isBlank()
                        ? letter.getQuestion() : String.join(" · ", topics);
                answerList.add(CoverLetterPageVo.of(number, question, materials, letter.getGuidelines(), paragraphList));
            }
            content = CoverLetterGuidContentVo.of(ParagraphTemplateStructureVo.of(pageList), answerList);
        } else {
            GridDraftRequest grid = (GridDraftRequest) req;
            GuidWritingStyleVo style = this.createWritingStyle(grid.getWritingStyle());
            List<GridTemplatePageVo> pageList = new ArrayList<>();
            List<GridGuidPageVo> settingList = new ArrayList<>();
            if (proposal == null || customLayout) {
                List<GridTemplateBlockVo> blockList = IntStream.rangeClosed(1, headingList.size()).mapToObj(id ->
                        GridTemplateBlockVo.of(id, TemplateBlockType.TEXT, headingList.get(id - 1),
                                GridTemplateBlockPlacementVo.of(1 + (id - 1) * 3, 1, 12, 3))).toList();
                pageList.add(GridTemplatePageVo.of(null, blockList));
            } else {
                for (GridTemplatePageVo page : proposal.getPages()) {
                    Map<String, Object> design = new LinkedHashMap<>(page.getDesign());
                    if (grid.getDesignBrief() != null && !grid.getDesignBrief().isBlank()) {
                        design.put("designBrief", grid.getDesignBrief());
                    }
                    pageList.add(page.withDesign(design));
                }
            }
            for (GridTemplatePageVo page : pageList) {
                settingList.add(GridGuidPageVo.of(settingList.size() + 1, page.getBlocks().stream().map(block ->
                        GuidBlockVo.of(block.getId(), materials, style, grid.getExample())).toList()));
            }
            content = GridGuidContentVo.of(GridTemplateStructureVo.of(pageList), settingList);
        }
        if (!req.isManual() && req.isAutoMaterials()) {
            content = new DocumentMaterials(this.sourceRepository, req.getGuidType(), matchIdList).assign(content);
        }
        if (!req.isManual() && req instanceof GridDraftRequest grid && (proposal == null || customLayout)) {
            content = new DraftLayout(this.sourceRepository).prepare((GridGuidContentVo) content, grid);
        }
        String title = req.getTitle() == null || req.getTitle().isBlank() ? switch (req.getGuidType()) {
            case RESUME -> "이력서";
            case PORTFOLIO -> "포트폴리오";
            case CAREER_DESCRIPTION -> "경력기술서";
            case COVER_LETTER -> "자기소개서";
        } : req.getTitle().strip();
        GuidEntity entity = GuidVo.of(req.getGuidType(), title, content).convertToGuidEntity();
        Map<String, Object> defaults = Map.of();
        if (proposal != null) {
            Map<String, Object> global = new LinkedHashMap<>(proposal.getGlobal());
            // 참조는 원래 선택한 위치에만 유지한다.
            global.remove("references");
            // 자동 제안은 사용자가 저장한 지침보다 낮은 우선순위다.
            personal.keySet().forEach(global::remove);
            defaults = Map.of("global", global);
        } else if (personal.containsKey("references") || req.isManual() && req.getWritingSettings() != null
                && req.getWritingSettings().values().stream()
                .anyMatch(scope -> scope != null && scope.getReferences() != null && !scope.getReferences().isEmpty())) {
            // 설계 실패 후 직접 작성으로 전환해도 레퍼런스 원문을 문서에 복사하지 않는다.
            defaults = Map.of("global", Map.of("linkOnly", true));
        }
        Map<String, Object> settings = WritingSettings.resolve(this.sourceRepository,
                (Map<?, ?>) entity.getContent().get("templateStructure"), Map.of("defaults", defaults, "personal", personal),
                req.getWritingSettings(), true, null);
        return this.saveInitial(entity, settings);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public GuidVo get(long guidId) {
        GuidEntity guid = this.getGuide(guidId);
        Map<String, Object> fields = Boolean.TRUE.equals(guid.getContent().get("documentCopy"))
                ? CopyMaterials.resolve(guid.getContent(), this.sourceRepository, null) : guid.getContent();
        GuidContentVo content = guid.getGuidType() == GuidType.COVER_LETTER
                ? CoverLetterGuidContentVo.from(fields) : GridGuidContentVo.from(fields);
        return GuidVo.from(guid, content, WritingSettings.resolve(this.sourceRepository,
                (Map<?, ?>) guid.getContent().get("templateStructure"), guid.getContent().get("writingSettings"),
                null, true, null), fields.get("writingPlan"),
                Boolean.TRUE.equals(fields.get("documentCopy")) ? CopyMaterials.factVersions(fields, this.sourceRepository) : Map.of());
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public List<GuidBodyVo> getBodyList(long guidId) {
        return GuidBodyVo.restoreList(this.getGuide(guidId).getContent());
    }

    /**
     * {@inheritDoc}
     *
     * <p>목록과 전체 건수를 같은 읽기 트랜잭션에서 조회한다.
     * JPA가 지원하는 오프셋을 넘으면 전체 건수와 빈 항목을 반환한다.
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<GuidSummaryVo> list(int pageNumber, int pageSize) {
        if (pageNumber < 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("page_number", "페이지 번호는 1 이상이어야 합니다."));
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("page_size", "페이지 크기는 1~100이어야 합니다."));
        }

        PageRequest pageRequest = PageRequest.of(pageNumber - 1, pageSize,
                Sort.by(Sort.Direction.DESC, "createdAt", "guidId"));
        if (pageRequest.getOffset() > Integer.MAX_VALUE) {
            return new PageImpl<>(List.of(), pageRequest, this.guidRepository.count());
        }
        return this.guidRepository.findAll(pageRequest).map(GuidSummaryVo::from);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public long create(GuidCreateRequest req) {
        TemplateEntity template = this.getTemplate(req.getTemplateId(), req.getGuidType());

        GuidContentVo content = switch (req) {
            case GridGuidCreateRequest gridRequest -> this.createGridContent(
                    gridRequest.getPageList(), GuidDesignVo.of(gridRequest.getDesigns())
                            .apply(GridTemplateStructureVo.from(template.getStructure())));
            case CoverLetterGuidCreateRequest coverLetterRequest -> this.createCoverLetterContent(
                    coverLetterRequest.getPageList(), ParagraphTemplateStructureVo.from(template.getStructure()));
        };
        if (req.isAutoMaterials()) {
            content = new DocumentMaterials(this.sourceRepository, req.getGuidType(), null).assign(content);
        }
        GuidVo guid = GuidVo.of(req.getGuidType(), req.getTitle().strip(), content);
        GuidEntity entity = guid.convertToGuidEntity();
        Map<String, Object> defaults = WritingSettings.resolve(this.sourceRepository, template.getStructure(),
                template.getStructure().get("writingSettings"), null, false, null);
        Map<String, Object> inherited = new LinkedHashMap<>(defaults);
        inherited.put("personal", this.writingPreferenceService.get(req.getPreferenceRevision()).getPersonal());
        Map<String, Object> settings = WritingSettings.resolve(this.sourceRepository, template.getStructure(),
                inherited, req.getWritingSettings(), true, null);
        return this.saveInitial(entity, settings);
    }

    /**
     * 문서와 최초 버전을 같은 트랜잭션에 저장한다.
     * @param entity 새 문서
     * @param settings 검증한 작성 조건
     * @return 새 문서 식별자
     */
    private long saveInitial(GuidEntity entity, Map<String, Object> settings) {
        if (!settings.isEmpty()) {
            Map<String, Object> fields = new HashMap<>(entity.getContent());
            fields.put("writingSettings", WritingSettings.stored(settings));
            entity.update(entity.getTitle(), fields);
        }
        GuidEntity created = this.guidRepository.save(entity);
        this.guidVersionRecorder.createInitial(created);
        return created.getGuidId();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void update(long guidId, GuidUpdateRequest req) {
        GuidEntity guid = this.getGuide(guidId);
        if (guid.getGuidType() != req.getGuidType()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("guidType", "저장된 가이드와 요청한 가이드 유형이 일치해야 합니다."));
        }

        Map<?, ?> templateStructure = (Map<?, ?>) guid.getContent().get("templateStructure");
        GuidContentVo updatedContent = switch (req) {
            case GridGuidUpdateRequest gridRequest -> this.createGridContent(
                    gridRequest.getPageList(), GridTemplateStructureVo.from(templateStructure));
            case CoverLetterGuidUpdateRequest coverLetterRequest -> this.createCoverLetterContent(
                    coverLetterRequest.getPageList(), ParagraphTemplateStructureVo.from(templateStructure));
        };
        GuidUpdateVo update = GuidUpdateVo.of(req.getTitle(), updatedContent);
        Object updatedPages = update.getContent().toStoredFields().get("pages");
        Map<String, Object> storedFields = new HashMap<>(guid.getContent());
        Map<String, Object> settings = WritingSettings.resolve(this.sourceRepository, templateStructure,
                storedFields.get("writingSettings"), req.getWritingSettings(), true, req.getRefreshReferences());
        if (settings.isEmpty()) storedFields.remove("writingSettings");
        else storedFields.put("writingSettings", WritingSettings.stored(settings));
        if (restoreContent(guid).toStoredFields().get("pages").equals(updatedPages)) {
            this.guidVersionRecorder.edit(guid, () -> guid.update(update.getTitle(), storedFields));
            return;
        }

        Map<String, Object> updatedFields = new HashMap<>(storedFields);
        updatedFields.put("pages", updatedPages);
        this.guidVersionRecorder.edit(guid, () -> guid.update(update.getTitle(), updatedFields));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void updateBody(long guidId, GuidBodyVo body) {
        this.updateBody(guidId, body, null);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void updateBody(long guidId, GuidBodyVo body, TemplateLayoutType targetLayout) {
        GuidEntity guid = this.getGuide(guidId);
        TemplateLayoutType storedLayout = guid.getGuidType() == GuidType.COVER_LETTER
                ? TemplateLayoutType.PARAGRAPH : TemplateLayoutType.GRID;
        if (targetLayout != null && targetLayout != storedLayout) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("targetId", "저장된 가이드 유형에 맞는 본문 대상을 지정해 주세요."));
        }
        if (body == null || body.getText() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("body", "본문 값이 필요합니다."));
        }
        validateBodyTarget(guid, body);
        this.guidVersionRecorder.edit(guid, () -> applyBodyUpdates(guid, Map.of(BodyTarget.from(body), body)));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public Instant updateDesign(long guidId, Instant expectedUpdatedAt, GuidDesignVo design, List<GuidBodyVo> bodyList) {
        GuidEntity guid = this.guidRepository.findForUpdateByGuidId(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        if (guid.getGuidType() == GuidType.COVER_LETTER) throw new ApiException(ErrorCode.INVALID_REQUEST);
        if (!guid.getUpdatedAt().equals(expectedUpdatedAt)) throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        return this.guidVersionRecorder.edit(guid, () -> applyDesign(guid, design, bodyList));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public Instant updateBodies(long guidId, GuidBodiesUpdateRequest req) {
        GuidEntity guid = this.getGuide(guidId);
        boolean coverLetter = guid.getGuidType() == GuidType.COVER_LETTER;
        if (guid.getGuidType() != req.getGuidType()
                || coverLetter != (req instanceof CoverLetterGuidBodiesUpdateRequest)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("guid_type", "저장된 가이드와 요청한 가이드 유형이 일치해야 합니다."));
        }
        if (!guid.getUpdatedAt().equals(req.getExpectedUpdatedAt())) {
            throw new ApiException(ErrorCode.GUID_BODY_CONFLICT);
        }

        List<GuidBodyVo> requestedBodyList = switch (req) {
            case GridGuidBodiesUpdateRequest gridRequest -> gridRequest.getBodyList().stream()
                    .map(item -> GuidBodyVo.of(item.getPageNumber(), item.getBlockId(), item.getContent()))
                    .toList();
            case CoverLetterGuidBodiesUpdateRequest coverLetterRequest -> coverLetterRequest.getBodyList().stream()
                    .map(item -> GuidBodyVo.of(item.getPageNumber(), item.getParagraphId(), item.getContent()))
                    .toList();
        };

        return this.guidVersionRecorder.edit(guid, () -> validateAndApplyBodies(guid, requestedBodyList));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public boolean updateGeneratedBodies(long guidId, GuidType guidType, Instant expectedUpdatedAt,
                                          List<GuidBodyVo> bodyList) {
        return this.updateGeneratedBodies(guidId, guidType, expectedUpdatedAt, bodyList, false);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public boolean updateGeneratedBodies(long guidId, GuidType guidType, Instant expectedUpdatedAt,
                                          List<GuidBodyVo> bodyList, boolean regeneration) {
        GuidEntity guid = this.guidRepository.findForUpdateByGuidId(guidId).orElse(null);
        if (guid == null || guid.getGuidType() != guidType || !guid.getUpdatedAt().equals(expectedUpdatedAt)) {
            return false;
        }
        this.guidVersionRecorder.record(guid,
                regeneration ? GuidVersionReason.REGENERATION : GuidVersionReason.GENERATION, null,
                () -> validateAndApplyBodies(guid, bodyList));
        return true;
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public boolean updateGeneratedPortfolio(long guidId, Instant expectedUpdatedAt, List<UUID> referenceIdList,
                                             GuidDesignVo design, List<GuidBodyVo> bodyList) {
        return this.updateGeneratedPortfolio(guidId, expectedUpdatedAt, referenceIdList, design, bodyList, false);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public boolean updateGeneratedPortfolio(long guidId, Instant expectedUpdatedAt, List<UUID> referenceIdList,
                                             GuidDesignVo design, List<GuidBodyVo> bodyList, boolean regeneration) {
        GuidEntity guid = this.guidRepository.findForUpdateByGuidId(guidId).orElse(null);
        if (guid == null || guid.getGuidType() == GuidType.COVER_LETTER || !guid.getUpdatedAt().equals(expectedUpdatedAt)
                || !this.portfolioReferenceRepository.getReferenceIds(guidId).equals(referenceIdList)) {
            return false;
        }
        this.guidVersionRecorder.record(guid,
                regeneration ? GuidVersionReason.REGENERATION : GuidVersionReason.GENERATION, null,
                () -> applyDesign(guid, design, bodyList));
        return true;
    }

    /**
     * 잠근 가이드의 복사본만 변경하고 편집과 생성에 같은 디자인 검증을 적용한다.
     * @param guid 변경할 가이드
     * @param design 페이지별 변경 사항
     * @param bodyList 변경할 본문
     */
    private static void applyDesign(GuidEntity guid, GuidDesignVo design, List<GuidBodyVo> bodyList) {
        Map<String, Object> content = new HashMap<>(guid.getContent());
        GridTemplateStructureVo structure = GridTemplateStructureVo.from((Map<?, ?>) content.get("templateStructure"));
        content.put("templateStructure", design.apply(structure).toStoredFields());
        guid.update(guid.getTitle(), content);
        if (!bodyList.isEmpty()) {
            validateAndApplyBodies(guid, bodyList);
            guid.update(guid.getTitle(), design.relocate(guid.getContent()));
        }
    }

    /**
     * 편집과 생성에서 동일한 위치 및 중복 검증을 마친 뒤 가이드 본문을 한 번에 교체한다.
     * @param guid 수정할 가이드
     * @param requestedBodyList 요청한 전체 본문
     * @throws ApiException 위치가 유효하지 않거나 중복된 경우
     */
    private static void validateAndApplyBodies(GuidEntity guid, List<GuidBodyVo> requestedBodyList) {
        Map<BodyTarget, GuidBodyVo> requestedBodiesByTarget = new LinkedHashMap<>();
        for (GuidBodyVo body : requestedBodyList) {
            validateBodyTarget(guid, body);
            if (requestedBodiesByTarget.putIfAbsent(BodyTarget.from(body), body) != null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("bodies", "같은 페이지의 같은 본문 대상은 한 번만 지정해 주세요."));
            }
        }

        applyBodyUpdates(guid, requestedBodiesByTarget);
    }

    /**
     * 저장된 템플릿 복사본에서 본문을 기록할 수 있는 위치인지 확인한다.
     *
     * @param guid 저장된 가이드
     * @param body 검증할 본문
     * @throws ApiException 페이지 또는 대상 위치가 유효하지 않은 경우
     */
    private static void validateBodyTarget(GuidEntity guid, GuidBodyVo body) {
        if (body.getPageNumber() < 1 || !containsBodyTarget(guid, body)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("targetId", "저장된 페이지에 본문을 작성할 대상이 없습니다."));
        }
    }

    /**
     * 검증한 본문을 기존 위치에 교체하거나 새 대상이면 요청 순서대로 뒤에 추가한다.
     *
     * @param guid 수정할 가이드
     * @param requestedBodiesByTarget 대상별 검증된 본문
     */
    private static void applyBodyUpdates(GuidEntity guid, Map<BodyTarget, GuidBodyVo> requestedBodiesByTarget) {
        Map<BodyTarget, GuidBodyVo> remainingBodiesByTarget = new LinkedHashMap<>(requestedBodiesByTarget);
        List<GuidBodyVo> updatedBodyList = new ArrayList<>();
        for (GuidBodyVo existingBody : GuidBodyVo.restoreList(guid.getContent())) {
            GuidBodyVo replacement = remainingBodiesByTarget.remove(BodyTarget.from(existingBody));
            updatedBodyList.add(replacement == null ? existingBody : replacement);
        }
        updatedBodyList.addAll(remainingBodiesByTarget.values());

        Map<String, Object> storedFields = new HashMap<>(guid.getContent());
        storedFields.put(GuidBodyVo.STORED_LIST_KEY, updatedBodyList.stream().map(GuidBodyVo::toStoredFields).toList());
        guid.update(guid.getTitle(), storedFields);
    }

    /** 페이지 번호와 대상 식별자로 가이드 내 본문 위치를 구분한다. */
    private record BodyTarget(int pageNumber, int targetId) {
        /**
         * 본문에서 위치를 가져온다.
         *
         * @param body 위치를 가져올 본문
         * @return 가이드 내 본문 위치
         */
        private static BodyTarget from(GuidBodyVo body) {
            return new BodyTarget(body.getPageNumber(), body.getTargetId());
        }
    }

    /**
     * 저장된 복사본에서 텍스트 블록 또는 자기소개서 문단을 찾는다.
     *
     * @param guid 저장된 가이드
     * @param body 양수 페이지 번호를 가진 본문
     * @return 대상이 해당 페이지에서 본문을 지원하는지 여부
     */
    private static boolean containsBodyTarget(GuidEntity guid, GuidBodyVo body) {
        Map<?, ?> templateStructure = (Map<?, ?>) guid.getContent().get("templateStructure");
        int pageIndex = body.getPageNumber() - 1;
        return switch (guid.getGuidType()) {
            case RESUME, CAREER_DESCRIPTION, PORTFOLIO -> {
                List<GridTemplatePageVo> pageList = GridTemplateStructureVo.from(templateStructure).getPages();
                yield pageIndex < pageList.size() && pageList.get(pageIndex).getBlocks().stream()
                        .anyMatch(block -> block.getId() == body.getTargetId()
                                && block.getType() == TemplateBlockType.TEXT);
            }
            case COVER_LETTER -> {
                List<ParagraphTemplatePageVo> pageList = ParagraphTemplateStructureVo.from(templateStructure).getPages();
                yield pageIndex < pageList.size() && pageList.get(pageIndex).getParagraphIds().contains(body.getTargetId());
            }
        };
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void delete(long guidId) {
        GuidEntity guid = this.guidRepository.findForUpdateByGuidId(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
        if (this.guidRepository.hasActiveGeneration(guidId)) {
            throw new ApiException(ErrorCode.GUID_GENERATION_ACTIVE);
        }
        this.guidRepository.preserveGenerationTitle(guidId, guid.getTitle());
        List<UUID> imageIdList = new ArrayList<>(this.guidVersionRepository.getImageIds(guidId));
        GuidImageVo.restoreList(guid.getContent()).forEach(image -> imageIdList.add(image.getImageId()));
        List<String> keyList = imageIdList.stream().distinct().map(id -> GuidImageStorage.key(guidId, id)).toList();
        if (!keyList.isEmpty()) {
            this.applicationEventPublisher.publishEvent(new SourceAttachmentCleanup.Removed(keyList));
        }
        this.guidRepository.delete(guid);
    }

    /**
     * 원본 템플릿을 조회하고 가이드 유형과 일치하는지 확인한다.
     *
     * @param templateId 원본 템플릿 식별자
     * @param guidType 가이드 유형
     * @return 검증한 원본 템플릿
     * @throws ApiException 원본 템플릿이 없거나 가이드와 유형이 다른 경우
     */
    private TemplateEntity getTemplate(long templateId, GuidType guidType) {
        TemplateEntity template = this.templateRepository.findById(templateId)
                .orElseThrow(() -> new ApiException(ErrorCode.TEMPLATE_NOT_FOUND));
        if (!template.getDocumentType().name().equals(guidType.name())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("guidType", "선택한 템플릿과 가이드 유형이 일치해야 합니다."));
        }
        return template;
    }

    /**
     * 저장된 가이드를 조회한다.
     *
     * @param guidId 가이드 식별자
     * @return 저장된 가이드
     * @throws ApiException 가이드가 없는 경우
     */
    private GuidEntity getGuide(long guidId) {
        return this.guidRepository.findById(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));
    }

    /**
     * 저장된 템플릿 복사본과 작성 설정을 가이드 유형에 맞게 복원한다.
     *
     * @param guid 저장된 가이드
     * @return 기존 소스 객체를 식별자로 정규화한 콘텐츠
     */
    private static GuidContentVo restoreContent(GuidEntity guid) {
        return switch (guid.getGuidType()) {
            case RESUME, CAREER_DESCRIPTION, PORTFOLIO -> GridGuidContentVo.from(guid.getContent());
            case COVER_LETTER -> CoverLetterGuidContentVo.from(guid.getContent());
        };
    }

    /**
     * 페이지와 그리드 블록을 템플릿 순서대로 연결한다.
     *
     * @param requestedPageList 그리드형 페이지 작성 설정 요청 목록
     * @param templateStructure 작성 위치를 검증할 템플릿 구조
     * @return 검증한 그리드형 콘텐츠
     */
    private GridGuidContentVo createGridContent(List<GridGuidPageRequest> requestedPageList,
                                               GridTemplateStructureVo templateStructure) {
        List<GridTemplatePageVo> templatePageList = templateStructure.getPages();
        List<GridGuidPageRequest> pageRequestList = inTemplateOrder(requestedPageList,
                pageNumbers(templatePageList.size()), GridGuidPageRequest::getPageNumber, "pageList");
        List<GridGuidPageVo> pageList = pageRequestList.stream()
                .map(page -> this.createGridPage(page, templatePageList.get(page.getPageNumber() - 1)))
                .toList();
        return GridGuidContentVo.of(templateStructure, pageList);
    }

    /**
     * 한 페이지에 속한 블록의 작성 설정을 조립한다.
     *
     * @param pageRequest 페이지 작성 설정
     * @param templatePage 페이지의 템플릿 블록
     * @return 검증한 페이지 설정
     */
    private GridGuidPageVo createGridPage(GridGuidPageRequest pageRequest, GridTemplatePageVo templatePage) {
        List<Integer> blockIdList = templatePage.getBlocks().stream().map(GridTemplateBlockVo::getId).toList();
        List<GuidBlockVo> blockList = inTemplateOrder(pageRequest.getBlockList(), blockIdList,
                GuidBlockRequest::getBlockId, "blockList").stream()
                .map(block -> GuidBlockVo.of(block.getBlockId(), this.createMaterials(block.getMaterials()),
                        this.createWritingStyle(block.getWritingStyle()), block.getExample()))
                .toList();
        return GridGuidPageVo.of(pageRequest.getPageNumber(), blockList);
    }

    /**
     * 페이지와 자기소개서 문단을 템플릿 순서대로 연결한다.
     *
     * @param requestedPageList 자기소개서 페이지 작성 설정 요청 목록
     * @param templateStructure 작성 위치를 검증할 템플릿 구조
     * @return 검증한 자기소개서 콘텐츠
     */
    private CoverLetterGuidContentVo createCoverLetterContent(List<CoverLetterPageRequest> requestedPageList,
                                                               ParagraphTemplateStructureVo templateStructure) {
        List<ParagraphTemplatePageVo> templatePageList = templateStructure.getPages();
        List<CoverLetterPageRequest> pageRequestList = inTemplateOrder(requestedPageList,
                pageNumbers(templatePageList.size()), CoverLetterPageRequest::getPageNumber, "pageList");
        List<CoverLetterPageVo> pageList = pageRequestList.stream()
                .map(page -> this.createCoverLetterPage(page, templatePageList.get(page.getPageNumber() - 1)))
                .toList();
        return CoverLetterGuidContentVo.of(templateStructure, pageList);
    }

    /**
     * 한 문항의 문단 작성 설정과 소재를 조립한다.
     *
     * @param pageRequest 문항별 작성 설정
     * @param templatePage 페이지의 템플릿 문단
     * @return 검증한 문항 설정
     */
    private CoverLetterPageVo createCoverLetterPage(CoverLetterPageRequest pageRequest,
                                                   ParagraphTemplatePageVo templatePage) {
        List<CoverLetterParagraphVo> paragraphList = inTemplateOrder(pageRequest.getParagraphList(),
                templatePage.getParagraphIds(), CoverLetterParagraphRequest::getParagraphId, "paragraphList").stream()
                .map(paragraph -> CoverLetterParagraphVo.of(paragraph.getParagraphId(), paragraph.getGuidelines()))
                .toList();
        return CoverLetterPageVo.of(pageRequest.getPageNumber(), pageRequest.getQuestion(),
                this.createMaterials(pageRequest.getMaterials()), pageRequest.getGuidelines(), paragraphList);
    }

    /**
     * 요청에서 선택한 소재를 순서대로 읽고 직접 입력값과 결합한다.
     *
     * @param request 선택한 소재와 직접 입력값
     * @return 소재 작성 설정 또는 요청에 소재 항목이 없으면 null
     * @throws ApiException 소스가 없거나 회사·추천 유형 또는 선택과 제외가 잘못된 경우
     */
    private GuidMaterialsVo createMaterials(GuidMaterialsRequest request) {
        if (request == null) {
            return null;
        }
        List<Long> sourceIdList = request.getSourceIds() == null ? List.of() : request.getSourceIds();
        Long companyId = request.getCompanyId();
        List<Long> recommendedIds = request.getRecommendedIds() == null ? List.of() : request.getRecommendedIds();
        List<Long> excludedIds = request.getExcludedIds() == null ? List.of() : request.getExcludedIds();
        if (companyId != null && this.getSource(companyId).getType() != SourceType.TARGET_COMPANY) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        for (Long sourceId : sourceIdList) {
            SourceEntity source = this.getSource(sourceId);
            if (source.getType() == SourceType.GUIDE
                    || (companyId != null && source.getType() == SourceType.TARGET_COMPANY)
                    || (recommendedIds.contains(sourceId) && !GenerationSourceInputVo.from(source).isFactSource())) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
        }
        for (Long sourceId : excludedIds) {
            if (!GenerationSourceInputVo.from(this.getSource(sourceId)).isFactSource()) {
                throw new ApiException(ErrorCode.INVALID_REQUEST);
            }
        }
        return GuidMaterialsVo.of(sourceIdList, request.getDirectInput(), companyId, recommendedIds, excludedIds);
    }

    /**
     * 선택한 레퍼런스의 문체 범위을 확인하고 직접 입력값과 결합한다.
     *
     * @param request 선택한 문체 소스와 직접 입력값
     * @return 문체 작성 설정 또는 요청에 문체 항목이 없으면 null
     * @throws ApiException 선택한 소스가 없거나 문체 범위가 없는 경우
     */
    private GuidWritingStyleVo createWritingStyle(GuidWritingStyleRequest request) {
        if (request == null) {
            return null;
        }
        Long sourceId = request.getSourceId();
        if (sourceId != null) {
            SourceEntity source = this.getSource(sourceId);
            if (!source.supportsWritingStyle()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("sourceId", "문체 및 어투 범위를 지정한 레퍼런스를 선택해 주세요."));
            }
        }
        return GuidWritingStyleVo.of(sourceId, request.getDirectInput());
    }

    /**
     * 선택한 소스를 DB에서 조회한다.
     *
     * @param sourceId 선택한 소스 식별자
     * @return 조회한 소스
     * @throws ApiException 소스가 없는 경우
     */
    private SourceEntity getSource(long sourceId) {
        return this.sourceRepository.findById(sourceId)
                .orElseThrow(() -> new ApiException(ErrorCode.SOURCE_NOT_FOUND));
    }

    /**
     * 템플릿의 페이지 번호를 1부터 반환한다.
     *
     * @param pageCount 템플릿 페이지 수
     * @return 템플릿 순서의 페이지 번호 목록
     */
    private static List<Integer> pageNumbers(int pageCount) {
        return IntStream.rangeClosed(1, pageCount).boxed().toList();
    }

    /**
     * 요청 항목 식별자의 중복, 소속과 누락을 검사한 뒤 템플릿 순서로 정렬한다.
     *
     * @param requestList 사용자 요청 항목 목록
     * @param templateIdList 해당 범위에서 허용하는 식별자의 순서
     * @param getId 요청 항목에서 식별자를 읽는 함수
     * @param field 검증 오류에 표시할 요청 필드
     * @param <T> 작성 설정 요청의 타입
     * @return 템플릿 순서의 요청 항목 목록
     * @throws ApiException 식별자가 중복되거나 템플릿의 식별자 집합과 다른 경우
     */
    private static <T> List<T> inTemplateOrder(List<T> requestList, List<Integer> templateIdList,
                                              Function<T, Integer> getId, String field) {
        Map<Integer, T> requestsById = new HashMap<>();
        for (T request : requestList) {
            if (requestsById.putIfAbsent(getId.apply(request), request) != null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of(field, "같은 작성 위치를 중복 지정할 수 없습니다."));
            }
        }
        if (requestsById.size() != templateIdList.size() || !requestsById.keySet().containsAll(templateIdList)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of(field, "템플릿의 작성 위치를 빠짐없이 지정해 주세요."));
        }
        return templateIdList.stream().map(requestsById::get).toList();
    }
}
