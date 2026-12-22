package com.moon.catchup.service.guid;

import java.util.List;
import java.util.UUID;

import com.moon.catchup.domain.guid.PortfolioOriginalVo;
import com.moon.catchup.domain.guid.PortfolioReferenceVo;

/** 저장된 이력서, 경력기술서, 포트폴리오의 디자인 레퍼런스와 생성 접수 시점의 첨부 버전을 관리한다. */
public interface PortfolioReferenceService {
    /**
     * 가이드에 등록한 첨부를 조회한다.
     * @param documentId 가이드 식별자
     * @return 등록 순서의 첨부 정보
     */
    public List<PortfolioReferenceVo> getReferences(long documentId);

    /**
     * 해당 가이드에 등록한 원본을 조회한다.
     * @param documentId 가이드 식별자
     * @param referenceId 현재 첨부 식별자
     * @return 원본 내용
     */
    public PortfolioOriginalVo getOriginal(long documentId, UUID referenceId);

    /**
     * 검증한 파일을 추가하거나 기존 첨부를 새 식별자로 교체한다.
     * @param documentId 가이드 식별자
     * @param referenceId 교체할 첨부 식별자. 신규 추가는 null
     * @param fileName 파일명
     * @param original 원본 데이터
     * @return 새 첨부 정보
     */
    public PortfolioReferenceVo saveReference(long documentId, UUID referenceId, String fileName, byte[] original);

    /**
     * 현재 가이드의 지정한 버전만 삭제한다.
     * @param documentId 가이드 식별자
     * @param referenceId 첨부 식별자
     */
    public void deleteReference(long documentId, UUID referenceId);

    /**
     * 생성 요청 시 첨부의 식별자만 읽는다.
     * @param documentId 가이드 식별자
     * @return 등록 순서의 불변 첨부 버전 목록
     */
    public List<UUID> getReferenceIds(long documentId);

    /**
     * 생성 시점 버전이 현재와 일치하는 경우에만 분석 이미지를 반환한다.
     * @param documentId 가이드 식별자
     * @param referenceIdList 접수 시 조회한 첨부 버전 목록
     * @return 파일 등록 순서 및 PDF 페이지 순서의 JPEG 데이터 URL
     */
    public List<String> getAnalysisImages(long documentId, List<UUID> referenceIdList);
}
