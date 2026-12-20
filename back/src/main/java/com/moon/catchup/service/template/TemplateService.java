package com.moon.catchup.service.template;

import java.util.Map;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.controller.template.dto.TemplateCreateRequest;
import com.moon.catchup.controller.template.dto.TemplateUpdateRequest;
import com.moon.catchup.domain.export.BlockCapacityVo;
import com.moon.catchup.domain.template.GridTemplateStructureVo;
import com.moon.catchup.domain.template.ParagraphTemplateStructureVo;
import com.moon.catchup.domain.template.TemplateDocumentType;
import com.moon.catchup.domain.template.TemplateSummaryVo;
import com.moon.catchup.domain.template.TemplateUpdateVo;
import com.moon.catchup.domain.template.TemplateVo;
import org.springframework.data.domain.Page;

/** 문서 유형에 맞는 템플릿의 등록, 조회, 수정과 삭제를 제공한다. */
public interface TemplateService {

    /**
     * 저장하지 않고 작성 영역별 권장량과 실제 초과 줄 수를 계산한다.
     * @param block 현재 배치와 콘텐츠
     * @param commonStyle 공통 서식
     * @return 분량 측정 결과
     * @throws ApiException 잘못된 서식이나 영역 설정
     */
    public BlockCapacityVo getBlockCapacity(Map<String, Object> block, Map<String, Object> commonStyle);

    /**
     * 템플릿 목록을 등록 시각과 식별자 내림차순으로 조회한다.
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지 크기 (1~100)
     * @return 목록 요약과 전체 건수를 담은 페이지. 범위를 벗어나면 목록은 비어 있다.
     * @throws ApiException 페이지 번호나 크기가 허용 범위를 벗어난 경우
     */
    public Page<TemplateSummaryVo> list(int pageNumber, int pageSize);

    /**
     * 식별자로 저장된 템플릿의 상세 정보를 조회한다.
     *
     * @param templateId 조회할 템플릿 식별자
     * @return 제목, 문서 유형, 등록 시각과 문서 유형에 맞는 편집 구조 VO를 담은 템플릿
     * @throws ApiException 해당 식별자의 템플릿이 없어 {@link ErrorCode#TEMPLATE_NOT_FOUND}를 반환하는 경우
     */
    public TemplateVo getTemplate(long templateId);

    /**
     * 문서 유형별 수정 요청을 읽고 기존 템플릿의 제목과 전체 편집 구조를 교체한다.
     *
     * @param templateId 수정할 템플릿 식별자
     * @param req 바인딩과 필수 입력 검증을 마친 수정 요청
     * @return 수정한 템플릿 식별자
     * @throws ApiException 요청 구조를 읽을 수 없거나 수정 규칙을 위반한 경우
     * @see #updateTemplate(long, TemplateUpdateVo)
     */
    public long updateTemplate(long templateId, TemplateUpdateRequest req);

    /**
     * 저장된 템플릿의 제목과 전체 편집 구조를 교체한다.
     *
     * <p>대상과 문서 유형 일치 여부를 확인한 뒤 등록과 같은 제목·구조 규칙을 적용한다.
     * 식별자, 문서 유형, 등록 시각을 보존하며 버전 확인 없이 새로 전달받은 전체 편집 구조를 적용한다.
     *
     * @param templateId 수정할 템플릿 식별자
     * @param updateVo 요청 문서 유형과 교체할 전체 제목·편집 구조
     * @return 수정한 템플릿 식별자
     * @throws ApiException 대상이 없으면 {@link ErrorCode#TEMPLATE_NOT_FOUND}, 문서 유형이
     * 다르거나 제목·구조가 검증 규칙을 위반하면 {@link ErrorCode#VALIDATION_FAILED}, 페이지나
     * 블록 목록에 null 요소가 있으면 {@link ErrorCode#INVALID_REQUEST}
     */
    public long updateTemplate(long templateId, TemplateUpdateVo updateVo);

    /**
     * 식별자로 저장된 템플릿을 삭제한다.
     *
     * @param templateId 삭제할 템플릿 식별자
     * @throws ApiException 삭제할 대상이 없거나 이미 삭제되어
     * {@link ErrorCode#TEMPLATE_NOT_FOUND}를 반환하는 경우
     */
    public void deleteTemplate(long templateId);

    /**
     * 요청의 편집 구조를 읽고 그리드형 템플릿을 등록한다.
     *
     * <p>페이지와 블록을 VO로 변환한 뒤 그리드 등록 규칙을 검증하고 저장한다.
     *
     * @param documentType 그리드형 문서 유형
     * @param req 제목과 그리드형 편집 구조를 담은 등록 요청
     * @return 등록한 템플릿 식별자
     * @throws ApiException 요청 구조의 형식이나 입력이 유효하지 않은 경우
     */
    public long createGrid(TemplateDocumentType documentType, TemplateCreateRequest req);

    /**
     * 요청의 편집 구조를 읽고 문단형 템플릿을 등록한다.
     *
     * <p>문항별 페이지를 VO로 변환한 뒤 문단형 등록 규칙을 검증하고 저장한다.
     *
     * @param documentType 문단형 문서 유형
     * @param req 제목과 문단형 편집 구조를 담은 등록 요청
     * @return 등록한 템플릿 식별자
     * @throws ApiException 요청 구조의 형식이나 입력이 유효하지 않은 경우
     */
    public long createParagraph(TemplateDocumentType documentType, TemplateCreateRequest req);

    /**
     * 그리드형 템플릿을 등록한다.
     *
     * <p>문서 유형과 제목을 확인한 다음 템플릿 전체의 블록 식별자와
     * 페이지별 12열 배치 범위 및 겹침을 검증한다. 검증한 구조는 JSONB로 저장한다.
     *
     * @param documentType 그리드형 문서 유형
     * @param title 템플릿 제목
     * @param structure 페이지와 블록의 그리드 구조
     * @return 등록한 템플릿 식별자
     * @throws ApiException 입력이 등록 규칙을 위반한 경우
     */
    public long createGrid(TemplateDocumentType documentType, String title, GridTemplateStructureVo structure);

    /**
     * 문단형 템플릿을 등록한다.
     *
     * <p>문서 유형과 제목을 확인한 다음 소제목 식별자와 문항별 문단 번호를 검증한다.
     * 문항마다 문단이 한 개 이상 필요하며 번호는 1부터 연속해야 한다. 검증한 구조는 JSONB로 저장한다.
     *
     * @param documentType 문단형 문서 유형
     * @param title 템플릿 제목
     * @param structure 문항별 페이지와 문단 자리 구조
     * @return 등록한 템플릿 식별자
     * @throws ApiException 입력이 등록 규칙을 위반한 경우
     */
    public long createParagraph(TemplateDocumentType documentType, String title, ParagraphTemplateStructureVo structure);
}
