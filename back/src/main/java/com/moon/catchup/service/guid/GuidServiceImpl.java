package com.moon.catchup.service.guid;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.IntStream;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.guid.dto.CoverLetterGuidCreateRequest;
import com.moon.catchup.controller.guid.dto.CoverLetterPageRequest;
import com.moon.catchup.controller.guid.dto.CoverLetterParagraphRequest;
import com.moon.catchup.controller.guid.dto.GridGuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GridGuidPageRequest;
import com.moon.catchup.controller.guid.dto.GuidBlockRequest;
import com.moon.catchup.controller.guid.dto.GuidCreateRequest;
import com.moon.catchup.controller.guid.dto.GuidMaterialsRequest;
import com.moon.catchup.controller.guid.dto.GuidWritingStyleRequest;
import com.moon.catchup.domain.guid.CoverLetterGuidContentVo;
import com.moon.catchup.domain.guid.CoverLetterPageVo;
import com.moon.catchup.domain.guid.CoverLetterParagraphVo;
import com.moon.catchup.domain.guid.GridGuidContentVo;
import com.moon.catchup.domain.guid.GridGuidPageVo;
import com.moon.catchup.domain.guid.GuidBlockVo;
import com.moon.catchup.domain.guid.GuidContentVo;
import com.moon.catchup.domain.guid.GuidEntity;
import com.moon.catchup.domain.guid.GuidMaterialsVo;
import com.moon.catchup.domain.guid.GuidSummaryVo;
import com.moon.catchup.domain.guid.GuidVo;
import com.moon.catchup.domain.guid.GuidWritingStyleVo;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.domain.source.SourceType;
import com.moon.catchup.domain.template.GridTemplateBlockVo;
import com.moon.catchup.domain.template.GridTemplatePageVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.ParagraphTemplatePageVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateEntity;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.source.SourceRepository;
import com.moon.catchup.repository.template.TemplateRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가이드 등록 요청을 검증해 저장하고 목록과 상세 내용을 조회한다.
 *
 * <p>페이지와 작성 위치의 식별자를 각각 검증하며, 템플릿 순서대로 복사본과 작성 설정을 한 트랜잭션에 저장한다.
 */
@Service
@RequiredArgsConstructor
public class GuidServiceImpl implements GuidService {
    private final GuidRepository guidRepository;
    private final TemplateRepository templateRepository;
    private final SourceRepository sourceRepository;

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public GuidVo get(long guidId) {
        GuidEntity guid = this.guidRepository.findById(guidId)
                .orElseThrow(() -> new ApiException(ErrorCode.GUID_NOT_FOUND));

        GuidContentVo content = switch (guid.getGuidType()) {
            case RESUME, CAREER_DESCRIPTION, PORTFOLIO -> GridGuidContentVo.from(guid.getContent());
            case COVER_LETTER -> CoverLetterGuidContentVo.from(guid.getContent());
        };
        return GuidVo.from(guid, content);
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
        TemplateEntity template = this.templateRepository.findById(req.getTemplateId())
                .orElseThrow(() -> new ApiException(ErrorCode.TEMPLATE_NOT_FOUND));
        if (!template.getDocumentType().name().equals(req.getGuidType().name())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED,
                    Map.of("guidType", "선택한 템플릿과 가이드 유형이 일치해야 합니다."));
        }

        GuidContentVo content = switch (req) {
            case GridGuidCreateRequest gridRequest -> this.createGridContent(
                    gridRequest, GridTemplateStructureVo.from(template.getStructure()));
            case CoverLetterGuidCreateRequest coverLetterRequest -> this.createCoverLetterContent(
                    coverLetterRequest, ParagraphTemplateStructureVo.from(template.getStructure()));
        };
        GuidVo guid = GuidVo.of(req.getGuidType(), template.getId(), req.getTitle().strip(), content);
        return this.guidRepository.save(guid.convertToGuidEntity()).getGuidId();
    }

    /**
     * 페이지와 그리드 블록을 템플릿 순서대로 연결한다.
     *
     * @param req 그리드형 등록 요청
     * @param templateStructure 복사할 템플릿 구조
     * @return 검증한 그리드형 콘텐츠
     */
    private GridGuidContentVo createGridContent(GridGuidCreateRequest req, GridTemplateStructureVo templateStructure) {
        List<GridTemplatePageVo> templatePageList = templateStructure.getPages();
        List<GridGuidPageRequest> pageRequestList = inTemplateOrder(req.getPageList(),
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
     * @param templatePage 페이지의 원본 템플릿 블록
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
     * @param req 자기소개서 등록 요청
     * @param templateStructure 복사할 템플릿 구조
     * @return 검증한 자기소개서 콘텐츠
     */
    private CoverLetterGuidContentVo createCoverLetterContent(CoverLetterGuidCreateRequest req,
                                                               ParagraphTemplateStructureVo templateStructure) {
        List<ParagraphTemplatePageVo> templatePageList = templateStructure.getPages();
        List<CoverLetterPageRequest> pageRequestList = inTemplateOrder(req.getPageList(),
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
     * @param templatePage 페이지의 원본 템플릿 문단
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
     * @throws ApiException 소재로 선택한 소스가 없는 경우
     */
    private GuidMaterialsVo createMaterials(GuidMaterialsRequest request) {
        if (request == null) {
            return null;
        }
        List<Long> sourceIdList = request.getSourceIds() == null ? List.of() : request.getSourceIds();
        sourceIdList.forEach(this::getSource);
        return GuidMaterialsVo.of(sourceIdList, request.getDirectInput());
    }

    /**
     * 선택한 문체 소스의 유형을 확인하고 직접 입력값과 결합한다.
     *
     * @param request 선택한 문체 소스와 직접 입력값
     * @return 문체 작성 설정 또는 요청에 문체 항목이 없으면 null
     * @throws ApiException 선택한 소스가 없거나 문체 및 어투 유형이 아닌 경우
     */
    private GuidWritingStyleVo createWritingStyle(GuidWritingStyleRequest request) {
        if (request == null) {
            return null;
        }
        Long sourceId = request.getSourceId();
        if (sourceId != null) {
            SourceEntity source = this.getSource(sourceId);
            if (source.getType() != SourceType.WRITING_STYLE) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED,
                        Map.of("sourceId", "문체 및 어투 유형의 소스를 선택해 주세요."));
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
