package com.moon.catchup.service.document;

import java.util.Map;

import com.moon.catchup.controller.document.dto.DocumentTemplateRequest;
import com.moon.catchup.domain.document.DocumentTemplateVo;
import com.moon.catchup.domain.document.DocumentType;
import org.springframework.data.domain.Page;

/** 본인 소유의 자유배치 템플릿만 관리한다. 다른 계정의 ID는 없는 항목으로 처리한다. */
public interface DocumentTemplateService {
    /** 수정 시각과 ID 역순으로 조회한다.
     * @param documentType 선택한 유형 또는 전체를 뜻하는 null
     * @param pageNumber 1부터 시작하는 페이지 번호
     * @param pageSize 페이지당 1~100개
     * @return 현재 페이지 */
    public Page<DocumentTemplateVo> getList(DocumentType documentType, int pageNumber, int pageSize);

    /** 템플릿을 조회한다.
     * @param templateId 템플릿 ID
     * @return 구조와 현재 버전 */
    public DocumentTemplateVo get(Long templateId);

    /** 소재와 작성 설정을 제외하고 등록한다.
     * @param req 버전 없는 등록 요청
     * @return 등록 결과 */
    public DocumentTemplateVo create(DocumentTemplateRequest req);

    /** 기존 유형을 유지하며 제목과 구조를 교체한다. 버전 충돌 시 409를 반환한다.
     * @param templateId 템플릿 ID
     * @param req 현재 버전을 포함한 요청
     * @return 수정 결과 */
    public DocumentTemplateVo update(Long templateId, DocumentTemplateRequest req);

    /** 버전 확인 후 삭제한다. 문서 본문은 유지하고 DB가 연결만 해제한다.
     * @param templateId 템플릿 ID
     * @param revision 현재 버전 */
    public void delete(Long templateId, Long revision);

    /** 대상 문서 유형이 일치할 때 새 페이지와 블록 UUID로 독립 복사한다.
     * @param templateId 템플릿 ID
     * @param documentType 대상 문서 유형
     * @return 문서 content로 저장할 구조 */
    public Map<String, Object> copyStructure(Long templateId, DocumentType documentType);
}
