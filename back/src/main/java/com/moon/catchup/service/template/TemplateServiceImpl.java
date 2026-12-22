package com.moon.catchup.service.template;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.template.dto.GridTemplateCreateRequest;
import com.moon.catchup.controller.template.dto.GridTemplateStructureRequest;
import com.moon.catchup.controller.template.dto.GridTemplateStructureUpdateRequest;
import com.moon.catchup.controller.template.dto.GridTemplateUpdateRequest;
import com.moon.catchup.controller.template.dto.ParagraphTemplateCreateRequest;
import com.moon.catchup.controller.template.dto.ParagraphTemplateStructureRequest;
import com.moon.catchup.controller.template.dto.ParagraphTemplateStructureUpdateRequest;
import com.moon.catchup.controller.template.dto.ParagraphTemplateUpdateRequest;
import com.moon.catchup.controller.template.dto.TemplateCreateRequest;
import com.moon.catchup.controller.template.dto.TemplateUpdateRequest;
import com.moon.catchup.controller.template.dto.WritingScopeRequest;
import com.moon.catchup.domain.export.BlockCapacityVo;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementUpdateVo;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import com.moon.catchup.domain.template.GridTemplateBlockUpdateVo;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageUpdateVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureUpdateVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.ParagraphTemplatePageUpdateVo;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureUpdateVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateEntity;
import com.moon.catchup.domain.template.TemplateLayoutType;
import com.moon.catchup.domain.template.TemplateStructureUpdateVo;
import com.moon.catchup.domain.template.TemplateStructureVo;
import com.moon.catchup.domain.template.TemplateSummaryVo;
import com.moon.catchup.domain.template.TemplateUpdateVo;
import com.moon.catchup.domain.template.TemplateVo;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import com.moon.catchup.service.export.BlockCapacityService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 템플릿 등록, 수정, 삭제와 목록·상세 조회를 처리한다. */
@Service
@RequiredArgsConstructor
public class TemplateServiceImpl implements TemplateService {
    private static final int GRID_COLUMN_COUNT = 12;

    private final TemplateRepository templateRepository;
    private final SourceRepository sourceRepository;

    /** {@inheritDoc} */
    @Override
    public BlockCapacityVo getBlockCapacity(Map<String, Object> block, Map<String, Object> commonStyle) {
        return BlockCapacityService.measure(block, commonStyle);
    }

    /**
     * {@inheritDoc}
     *
     * <p>목록과 전체 건수를 같은 읽기 트랜잭션에서 조회한다.
     */
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<TemplateSummaryVo> list(int pageNumber, int pageSize) {
        if (pageNumber < 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("page_number", "페이지 번호는 1 이상이어야 합니다."));
        }
        if (pageSize < 1 || pageSize > 100) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("page_size", "페이지 크기는 1~100이어야 합니다."));
        }

        PageRequest pageRequest = PageRequest.of(pageNumber - 1, pageSize,
                Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        if (pageRequest.getOffset() > Integer.MAX_VALUE) {
            return new PageImpl<>(List.of(), pageRequest, this.templateRepository.count());
        }
        return this.templateRepository.findAll(pageRequest).map(TemplateSummaryVo::from);
    }

    /**
     * {@inheritDoc}
     *
     * <p>저장된 문서 유형을 기준으로 JSONB 필드를 편집 구조 VO로 읽는다.
     */
    @Override
    @Transactional(readOnly = true)
    public TemplateVo getTemplate(long templateId) {
        TemplateEntity template = this.templateRepository.findById(templateId)
                .orElseThrow(() -> new ApiException(ErrorCode.TEMPLATE_NOT_FOUND));
        Map<String, Object> storedStructure = template.getStructure();
        TemplateStructureVo structure = switch (template.getDocumentType().getLayoutType()) {
            case GRID -> GridTemplateStructureVo.from(storedStructure);
            case PARAGRAPH -> ParagraphTemplateStructureVo.from(storedStructure);
        };
        return TemplateVo.from(template, structure, WritingSettings.resolve(this.sourceRepository,
                storedStructure, storedStructure.get("writingSettings"), null, false, null));
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public long updateTemplate(long templateId, TemplateUpdateRequest req) {
        TemplateStructureUpdateVo structure = switch (req) {
            case GridTemplateUpdateRequest request -> toGridStructureUpdateVo(
                    requireValue(request.getStructure(), "structure"));
            case ParagraphTemplateUpdateRequest request -> toParagraphStructureUpdateVo(
                    requireValue(request.getStructure(), "structure"));
        };
        return this.updateTemplate(templateId, TemplateUpdateVo.of(req.getDocumentType(), req.getTitle(), structure),
                req.getWritingSettings());
    }

    /**
     * {@inheritDoc}
     *
     * <p>조회한 엔티티에 검증된 제목과 구조를 반영하고 한 트랜잭션에서 저장한다.
     */
    @Override
    @Transactional
    public long updateTemplate(long templateId, TemplateUpdateVo updateVo) {
        return this.updateTemplate(templateId, updateVo, null);
    }

    /**
     * 동일한 엔티티의 배치와 새 위치에 유효한 작성 조건을 함께 저장한다.
     * @param templateId 원본 ID
     * @param updateVo 새 배치
     * @param scopes 교체할 범위별 설정 또는 유지할 때 null
     * @return 수정한 ID
     */
    private long updateTemplate(long templateId, TemplateUpdateVo updateVo, Map<String, WritingScopeRequest> scopes) {
        TemplateEntity template = this.templateRepository.findById(templateId)
                .orElseThrow(() -> new ApiException(ErrorCode.TEMPLATE_NOT_FOUND));
        TemplateDocumentType documentType = updateVo.getDocumentType();
        if (template.getDocumentType() != documentType) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("documentType", "저장된 문서 유형과 일치해야 합니다."));
        }

        TemplateStructureUpdateVo structureUpdateVo = requireValue(updateVo.getStructure(), "structure");
        String title = validateTitle(updateVo.getTitle());
        TemplateStructureVo structure = switch (structureUpdateVo) {
            case GridTemplateStructureUpdateVo gridUpdateVo -> {
                validateTemplateLayout(documentType, TemplateLayoutType.GRID);
                GridTemplateStructureVo gridStructure = toGridStructure(gridUpdateVo);
                validateGridStructure(gridStructure);
                yield gridStructure;
            }
            case ParagraphTemplateStructureUpdateVo paragraphUpdateVo -> {
                validateTemplateLayout(documentType, TemplateLayoutType.PARAGRAPH);
                ParagraphTemplateStructureVo paragraphStructure = toParagraphStructure(paragraphUpdateVo);
                validateParagraphStructure(paragraphStructure);
                yield paragraphStructure;
            }
            default -> throw invalidTemplateLayout();
        };

        template.updateTemplate(title, structure);
        if (scopes != null || template.getStructure().containsKey("writingSettings")) {
            Map<String, Object> settings = WritingSettings.resolve(this.sourceRepository, template.getStructure(),
                    template.getStructure().get("writingSettings"), scopes, false, null);
            template.updateWritingSettings(WritingSettings.stored(settings));
        }
        return template.getId();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public void deleteTemplate(long templateId) {
        if (this.templateRepository.deleteTemplate(templateId) == 0) {
            throw new ApiException(ErrorCode.TEMPLATE_NOT_FOUND);
        }
    }

    /**
     * 그리드형 HTTP 요청의 페이지와 블록을 VO로 변환하고 등록한다.
     *
     * <p>요청 구조를 읽은 뒤 그리드 등록 규칙을 검증하고 같은 트랜잭션에서 저장한다.
     *
     * @param documentType 그리드형 문서 유형
     * @param req 제목과 그리드형 편집 구조를 담은 등록 요청
     * @return 저장된 템플릿 식별자
     * @throws ApiException 요청 구조를 읽을 수 없거나 그리드 등록 규칙을 위반한 경우
     */
    @Override
    @Transactional
    public long createGrid(TemplateDocumentType documentType, TemplateCreateRequest req) {
        if (!(req instanceof GridTemplateCreateRequest request)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("structure", "그리드형 페이지를 사용해 주세요."));
        }
        GridTemplateStructureVo gridTemplateStructureVo = toGridStructure(request.getStructure());
        String title = validateTemplateTypeAndTitle(documentType, req.getTitle(), TemplateLayoutType.GRID);
        validateGridStructure(gridTemplateStructureVo);
        return this.save(TemplateVo.of(documentType, title, gridTemplateStructureVo), req);
    }

    /**
     * 문단형 HTTP 요청의 소제목과 문단 자리를 VO로 변환하고 등록한다.
     *
     * <p>요청 구조를 읽은 뒤 문단형 등록 규칙을 검증하고 같은 트랜잭션에서 저장한다.
     *
     * @param documentType 문단형 문서 유형
     * @param req 제목과 문단형 편집 구조를 담은 등록 요청
     * @return 저장된 템플릿 식별자
     * @throws ApiException 요청 구조를 읽을 수 없거나 문단형 등록 규칙을 위반한 경우
     */
    @Override
    @Transactional
    public long createParagraph(TemplateDocumentType documentType, TemplateCreateRequest req) {
        if (!(req instanceof ParagraphTemplateCreateRequest request)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("structure", "문단형 페이지를 사용해 주세요."));
        }
        ParagraphTemplateStructureVo paragraphTemplateStructureVo = toParagraphStructure(request.getStructure());
        String title = validateTemplateTypeAndTitle(documentType, req.getTitle(), TemplateLayoutType.PARAGRAPH);
        validateParagraphStructure(paragraphTemplateStructureVo);
        return this.save(TemplateVo.of(documentType, title, paragraphTemplateStructureVo), req);
    }

    /**
     * 그리드형 템플릿의 구조를 검증하고 JSONB로 저장한다.
     *
     * <p>문서 유형과 제목을 확인한 뒤 페이지별 블록의 12열 배치 범위와 겹침을 검사한다.
     * 블록 식별자는 템플릿 전체에서 중복될 수 없다.
     *
     * @param documentType 그리드형 문서 유형
     * @param title 템플릿 제목. 앞뒤 공백을 제거해 저장한다.
     * @param structure 페이지와 블록의 그리드 구조
     * @return 저장된 템플릿 식별자
     * @throws ApiException 문서 유형, 제목 또는 그리드 구조가 등록 규칙을 위반한 경우
     */
    @Override
    @Transactional
    public long createGrid(TemplateDocumentType documentType, String title, GridTemplateStructureVo structure) {
        String normalizedTitle = validateTemplateTypeAndTitle(documentType, title, TemplateLayoutType.GRID);
        validateGridStructure(structure);
        return this.save(TemplateVo.of(documentType, normalizedTitle, structure));
    }

    /**
     * 그리드형 템플릿의 전체 편집 구조를 검증한다.
     *
     * @param structure 검증할 전체 편집 구조
     * @throws ApiException 페이지가 없거나 편집 구조가 유효하지 않은 경우
     */
    private static void validateGridStructure(GridTemplateStructureVo structure) {
        if (structure == null || structure.getPages().isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("pages", "페이지를 한 개 이상 추가해 주세요."));
        }

        Set<Integer> blockIds = new HashSet<>();
        for (GridTemplatePageVo page : structure.getPages()) {
            validateGridPage(page, blockIds);
        }
    }

    /**
     * 문단형 템플릿의 구조를 검증하고 JSONB로 저장한다.
     *
     * <p>문서 유형과 제목을 확인한 뒤 소제목 식별자의 중복과 문항별 문단 순서를 검사한다.
     * 각 문항에는 문단이 한 개 이상 있어야 하고 번호는 1부터 연속해야 한다.
     *
     * @param documentType 문단형 문서 유형
     * @param title 템플릿 제목. 앞뒤 공백을 제거해 저장한다.
     * @param structure 문항별 페이지와 문단 자리 구조
     * @return 저장된 템플릿 식별자
     * @throws ApiException 문서 유형, 제목 또는 문단형 구조가 등록 규칙을 위반한 경우
     */
    @Override
    @Transactional
    public long createParagraph(TemplateDocumentType documentType, String title, ParagraphTemplateStructureVo structure) {
        String normalizedTitle = validateTemplateTypeAndTitle(documentType, title, TemplateLayoutType.PARAGRAPH);
        validateParagraphStructure(structure);
        return this.save(TemplateVo.of(documentType, normalizedTitle, structure));
    }

    /**
     * 문단형 템플릿의 전체 편집 구조를 검증한다.
     *
     * @param structure 검증할 전체 편집 구조
     * @throws ApiException 페이지가 없거나 편집 구조가 유효하지 않은 경우
     */
    private static void validateParagraphStructure(ParagraphTemplateStructureVo structure) {
        if (structure == null || structure.getPages().isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("pages", "문항 페이지를 한 개 이상 추가해 주세요."));
        }

        Set<Integer> headingIds = new HashSet<>();
        for (ParagraphTemplatePageVo page : structure.getPages()) {
            if (page.getHeadingId() < 1 || !headingIds.add(page.getHeadingId())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("headingId", "소제목 식별자는 중복되지 않는 양의 정수여야 합니다."));
            }
            validateParagraphOrder(page.getParagraphIds());
        }
    }

    /**
     * 그리드형 요청의 페이지와 블록을 입력 순서대로 수정 구조에 담는다.
     *
     * @param structure 교체할 전체 그리드 구조
     * @return 그리드형 수정 구조 값
     * @throws ApiException 필수 페이지나 블록 값이 누락된 경우
     */
    private static GridTemplateStructureUpdateVo toGridStructureUpdateVo(GridTemplateStructureUpdateRequest structure) {
        List<GridTemplatePageUpdateVo> pageList = new ArrayList<>();
        for (GridTemplateStructureUpdateRequest.Page page : requireValue(structure.getPages(), "pages")) {
            if (page == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
            List<GridTemplateBlockUpdateVo> blockList = requireValue(page.getBlocks(), "blocks").stream()
                    .map(TemplateServiceImpl::toGridBlockUpdateVo).toList();
            pageList.add(GridTemplatePageUpdateVo.of(page.getOrientation(), blockList, page.getDesign()));
        }
        return GridTemplateStructureUpdateVo.of(pageList);
    }

    /**
     * 요청의 블록 식별자, 유형, 선택 제목과 배치를 수정 값으로 변환한다.
     *
     * @param block 교체할 블록의 요청 값
     * @return 그리드형 블록 수정 값
     * @throws ApiException 필수 블록 값이나 배치 값이 누락된 경우
     */
    private static GridTemplateBlockUpdateVo toGridBlockUpdateVo(GridTemplateStructureUpdateRequest.Block block) {
        if (block == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
        GridTemplateStructureUpdateRequest.Placement placement = requireValue(block.getPlacement(), "placement");
        GridTemplateBlockPlacementUpdateVo blockPlacement = GridTemplateBlockPlacementUpdateVo.of(
                requireValue(placement.getRow(), "placement"), requireValue(placement.getColumn(), "placement"),
                requireValue(placement.getColumnSpan(), "placement"), requireValue(placement.getRowSpan(), "placement"));
        return GridTemplateBlockUpdateVo.of(
                requireValue(block.getId(), "blocks"), block.getType(), block.getTitle(), blockPlacement);
    }

    /**
     * 문단형 요청의 소제목 식별자와 문단 순서를 수정 구조에 담는다.
     *
     * @param structure 교체할 전체 문단형 구조
     * @return 문단형 수정 구조 값
     * @throws ApiException 필수 페이지나 문단 값이 누락된 경우
     */
    private static ParagraphTemplateStructureUpdateVo toParagraphStructureUpdateVo(
            ParagraphTemplateStructureUpdateRequest structure) {
        List<ParagraphTemplatePageUpdateVo> pageList = new ArrayList<>();
        for (ParagraphTemplateStructureUpdateRequest.Page page : requireValue(structure.getPages(), "pages")) {
            if (page == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
            pageList.add(ParagraphTemplatePageUpdateVo.of(requireValue(page.getHeadingId(), "headingId"),
                    requireValue(page.getParagraphIds(), "paragraphIds")));
        }
        return ParagraphTemplateStructureUpdateVo.of(pageList);
    }

    /**
     * 그리드형 수정 구조를 등록과 같은 규칙으로 검증하고 저장할 수 있는 구조로 변환한다.
     *
     * @param structure 수정할 전체 그리드 구조
     * @return 페이지와 블록 순서를 보존한 그리드형 구조
     * @throws ApiException 필수 구조값이 누락된 경우
     */
    private static GridTemplateStructureVo toGridStructure(GridTemplateStructureUpdateVo structure) {
        List<GridTemplatePageVo> pageList = new ArrayList<>();
        for (GridTemplatePageUpdateVo page : requireValue(structure.getPages(), "pages")) {
            if (page == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
            List<GridTemplateBlockVo> blockList = requireValue(page.getBlocks(), "blocks").stream()
                    .map(TemplateServiceImpl::toGridBlock).toList();
            pageList.add(GridTemplatePageVo.of(page.getOrientation(), blockList).withDesign(page.getDesign()));
        }
        return GridTemplateStructureVo.of(pageList);
    }

    /**
     * 수정할 블록의 식별자, 유형, 제목과 배치를 공통 구조의 블록으로 변환한다.
     *
     * @param block 수정할 블록
     * @return 블록과 배치를 담은 그리드형 블록
     * @throws ApiException 블록이나 배치가 누락된 경우
     */
    private static GridTemplateBlockVo toGridBlock(GridTemplateBlockUpdateVo block) {
        if (block == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
        GridTemplateBlockPlacementUpdateVo placement = requireValue(block.getPlacement(), "placement");
        GridTemplateBlockPlacementVo blockPlacement = GridTemplateBlockPlacementVo.of(
                placement.getRow(), placement.getColumn(), placement.getColumnSpan(), placement.getRowSpan());
        return GridTemplateBlockVo.of(block.getId(), block.getType(), block.getTitle(), blockPlacement);
    }

    /**
     * 문단형 수정 구조를 등록과 같은 규칙으로 검증하고 저장할 수 있는 구조로 변환한다.
     *
     * @param structure 수정할 전체 문단형 구조
     * @return 문항과 문단 순서를 보존한 문단형 구조
     * @throws ApiException 필수 구조값이 누락된 경우
     */
    private static ParagraphTemplateStructureVo toParagraphStructure(ParagraphTemplateStructureUpdateVo structure) {
        List<ParagraphTemplatePageVo> pageList = new ArrayList<>();
        for (ParagraphTemplatePageUpdateVo page : requireValue(structure.getPages(), "pages")) {
            if (page == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
            List<Integer> paragraphIdList = requireValue(page.getParagraphIds(), "paragraphIds");
            for (Integer paragraphId : paragraphIdList) {
                requireValue(paragraphId, "paragraphIds");
            }
            pageList.add(ParagraphTemplatePageVo.of(page.getHeadingId(), paragraphIdList));
        }
        return ParagraphTemplateStructureVo.of(pageList);
    }

    /**
     * 그리드형 요청의 페이지와 블록을 요청 순서대로 VO로 변환한다.
     *
     * @param structure 그리드형 편집 구조
     * @return 그리드형 템플릿 구조
     */
    private static GridTemplateStructureVo toGridStructure(GridTemplateStructureRequest structure) {
        List<GridTemplatePageVo> pageList = new ArrayList<>();
        for (GridTemplateStructureRequest.Page page : requireValue(structure.getPages(), "pages")) {
            if (page == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
            List<GridTemplateBlockVo> blockList = requireValue(page.getBlocks(), "blocks").stream()
                    .map(TemplateServiceImpl::toGridBlock).toList();
            pageList.add(GridTemplatePageVo.of(page.getOrientation(), blockList).withDesign(page.getDesign()));
        }
        return GridTemplateStructureVo.of(pageList);
    }

    /**
     * 그리드 블록의 입력값과 배치를 VO로 변환한다.
     *
     * @param block 그리드 블록 요청
     * @return 그리드 블록 VO
     */
    private static GridTemplateBlockVo toGridBlock(GridTemplateStructureRequest.Block block) {
        if (block == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
        int id = requireValue(block.getId(), "blocks");
        GridTemplateStructureRequest.Placement placement = requireValue(block.getPlacement(), "placement");
        GridTemplateBlockPlacementVo blockPlacement = GridTemplateBlockPlacementVo.of(
                requireValue(placement.getRow(), "placement"), requireValue(placement.getColumn(), "placement"),
                requireValue(placement.getColumnSpan(), "placement"), requireValue(placement.getRowSpan(), "placement"));
        return GridTemplateBlockVo.of(id, block.getType(), block.getTitle(), blockPlacement);
    }

    /**
     * 문단형 요청의 소제목과 문단 식별자를 요청 순서대로 VO로 변환한다.
     *
     * @param structure 문단형 편집 구조
     * @return 문단형 템플릿 구조
     */
    private static ParagraphTemplateStructureVo toParagraphStructure(ParagraphTemplateStructureRequest structure) {
        List<ParagraphTemplatePageVo> pageList = new ArrayList<>();
        for (ParagraphTemplateStructureRequest.Page page : requireValue(structure.getPages(), "pages")) {
            if (page == null) throw new ApiException(ErrorCode.INVALID_REQUEST);
            int headingId = requireValue(page.getHeadingId(), "headingId");
            List<Integer> paragraphIdList = requireValue(page.getParagraphIds(), "paragraphIds");
            for (Integer paragraphId : paragraphIdList) {
                requireValue(paragraphId, "paragraphIds");
            }
            pageList.add(ParagraphTemplatePageVo.of(headingId, paragraphIdList));
        }
        return ParagraphTemplateStructureVo.of(pageList);
    }

    /**
     * 템플릿 입력의 필수 구조값을 확인한다.
     *
     * @param <T> 구조값 타입
     * @param value 확인할 값
     * @param field 오류 응답에 사용할 필드명
     * @return 입력된 값
     * @throws ApiException 입력이 누락된 경우
     */
    private static <T> T requireValue(T value, String field) {
        if (value == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of(field, "필수 입력 항목입니다."));
        }
        return value;
    }

    /**
     * 문서 유형, 배치 방식, 제목을 순서대로 검증하고 제목을 정리한다.
     *
     * @param documentType 입력에 지정한 문서 유형
     * @param title 입력에 지정한 템플릿 제목
     * @param layoutType 편집 구조의 배치 방식
     * @return 앞뒤 공백을 제거한 제목
     * @throws ApiException 문서 유형이나 제목이 누락됐거나 배치 방식이 문서 유형과 맞지 않는 경우
     */
    private static String validateTemplateTypeAndTitle(TemplateDocumentType documentType, String title,
                                                        TemplateLayoutType layoutType) {
        validateTemplateLayout(documentType, layoutType);
        return validateTitle(title);
    }

    /**
     * 등록과 수정에 전달된 문서 유형이 편집 구조의 배치 방식과 맞는지 검사한다.
     *
     * @param documentType 입력에 지정한 문서 유형
     * @param layoutType 편집 구조의 배치 방식
     * @throws ApiException 문서 유형이 누락됐거나 배치 방식과 맞지 않는 경우
     */
    private static void validateTemplateLayout(TemplateDocumentType documentType, TemplateLayoutType layoutType) {
        if (documentType == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("documentType", "문서 유형을 선택해 주세요."));
        }
        if (documentType.getLayoutType() != layoutType) {
            throw invalidTemplateLayout();
        }
    }

    /**
     * 문서 유형과 맞지 않거나 지원하지 않는 구조에 대한 검증 오류를 만든다.
     *
     * @return 편집 구조의 검증 오류
     */
    private static ApiException invalidTemplateLayout() {
        return new ApiException(ErrorCode.VALIDATION_FAILED,
                Map.of("structure", "문서 유형에 맞는 템플릿 구조를 사용해 주세요."));
    }

    /**
     * 제목을 검증하고 앞뒤 공백을 제거한다.
     *
     * @param title 입력에 지정한 템플릿 제목
     * @return 앞뒤 공백을 제거한 제목
     * @throws ApiException 제목이 누락됐거나 공백뿐인 경우
     */
    private static String validateTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("title", "템플릿 제목을 입력해 주세요."));
        }
        return title.strip();
    }

    /**
     * 페이지의 블록 수, 식별자, 유형과 배치를 검증한다.
     *
     * @param page 검증할 그리드 페이지
     * @param blockIds 템플릿 전체에 걸쳐 확인한 블록 식별자 집합. 현재 페이지의 식별자도 추가한다.
     * @throws ApiException 블록이 없거나 식별자, 유형 또는 배치가 등록 규칙을 위반한 경우
     */
    private static void validateGridPage(GridTemplatePageVo page, Set<Integer> blockIds) {
        if (page.getBlocks().isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("blocks", "페이지에 블록을 한 개 이상 추가해 주세요."));
        }

        List<GridTemplateBlockPlacementVo> placementList = new ArrayList<>();
        for (GridTemplateBlockVo block : page.getBlocks()) {
            if (block.getId() < 1 || !blockIds.add(block.getId())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("blocks", "블록 식별자는 중복되지 않는 양의 정수여야 합니다."));
            }
            if (block.getType() == null) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("blocks", "블록 유형을 선택해 주세요."));
            }
            GridTemplateBlockPlacementVo placement = block.getPlacement();
            validateGridPlacement(placement, placementList);
            placementList.add(placement);
        }
    }

    /**
     * 블록의 행·열 범위와 같은 페이지에서의 겹침을 검증한다.
     *
     * @param placement 확인할 블록 배치
     * @param placementList 같은 페이지에서 이미 확인한 블록 배치 목록
     * @throws ApiException 배치가 허용 범위를 벗어나거나 다른 블록과 겹치는 경우
     */
    private static void validateGridPlacement(GridTemplateBlockPlacementVo placement,
                                              List<GridTemplateBlockPlacementVo> placementList) {
        if (placement == null || placement.getRow() < 1 || placement.getColumn() < 1
                || placement.getColumn() > GRID_COLUMN_COUNT || placement.getColumnSpan() < 1
                || placement.getColumnSpan() > GRID_COLUMN_COUNT - placement.getColumn() + 1
                || placement.getRowSpan() < 1 || placement.getRowSpan() > Integer.MAX_VALUE - placement.getRow() + 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("placement", "블록이 배치 범위를 벗어났습니다."));
        }

        for (GridTemplateBlockPlacementVo existing : placementList) {
            if (rangesOverlap(placement.getRow(), placement.getRowSpan(), existing.getRow(), existing.getRowSpan())
                    && rangesOverlap(placement.getColumn(), placement.getColumnSpan(),
                            existing.getColumn(), existing.getColumnSpan())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("blocks", "블록이 겹칩니다."));
            }
        }
    }

    /**
     * 시작 위치를 포함하고 끝 위치를 제외하는 두 구간이 겹치는지 확인한다.
     *
     * @param start 첫 구간의 시작 위치
     * @param span 첫 구간의 길이
     * @param otherStart 두 번째 구간의 시작 위치
     * @param otherSpan 두 번째 구간의 길이
     * @return 두 구간이 한 칸 이상 겹치면 true
     */
    private static boolean rangesOverlap(int start, int span, int otherStart, int otherSpan) {
        return start < (long) otherStart + otherSpan && otherStart < (long) start + span;
    }

    /**
     * 문항당 문단이 한 개 이상이며 번호가 목록 순서대로 1부터 이어지는지 검증한다.
     *
     * @param paragraphIdList 한 문항의 문단 식별자 목록
     * @throws ApiException 문단이 없거나 번호가 1부터 연속하지 않는 경우
     */
    private static void validateParagraphOrder(List<Integer> paragraphIdList) {
        if (paragraphIdList.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("paragraphIds", "문항마다 문단을 한 개 이상 추가해 주세요."));
        }
        for (int index = 0; index < paragraphIdList.size(); index++) {
            if (paragraphIdList.get(index) != index + 1) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("paragraphIds", "문단 번호는 문항마다 1부터 순서대로 매겨 주세요."));
            }
        }
    }

    /**
     * 검증한 템플릿을 현재 트랜잭션에서 저장한다.
     *
     * @param template 등록 입력을 담은 템플릿
     * @return 저장된 템플릿 식별자
     */
    private long save(TemplateVo template) {
        return this.save(template, null);
    }

    /** 템플릿 최초 저장 전에 연결을 검증한다.
     * @param template 검증된 템플릿
     * @param req 선택 설정을 포함한 등록 요청
     * @return 저장한 ID */
    private long save(TemplateVo template, TemplateCreateRequest req) {
        TemplateEntity entity = template.convertToTemplateEntity();
        if (req != null && req.getWritingSettings() != null) {
            entity.updateWritingSettings(WritingSettings.stored(WritingSettings.resolve(this.sourceRepository, entity.getStructure(),
                    null, req.getWritingSettings(), false, null)));
        }
        return this.templateRepository.save(entity).getId();
    }
}
