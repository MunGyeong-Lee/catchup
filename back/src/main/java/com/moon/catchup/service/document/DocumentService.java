package com.moon.catchup.service.document;

import java.util.Map;
import java.util.UUID;

import com.moon.catchup.domain.document.DocumentAssetVo;
import com.moon.catchup.domain.document.DocumentEditVo;
import com.moon.catchup.domain.document.DocumentImageVo;
import com.moon.catchup.domain.document.DocumentSummaryVo;
import com.moon.catchup.domain.document.DocumentType;
import com.moon.catchup.domain.document.DocumentVo;
import org.springframework.data.domain.Page;

/** 문서 수동 저장과 독립 복사 및 전용 이미지의 수명주기를 관리한다. */
public interface DocumentService {
    /** 소유 문서를 기본 수정 시각과 식별자 역순으로 조회한다.
     * @param pageNumber 페이지 번호
     * @param pageSize 페이지 크기
     * @param orderBy 정렬 조건
     * @return 문서 목록
     */
    public Page<DocumentSummaryVo> getList(int pageNumber, int pageSize, String orderBy);

    /** 동일한 스냅샷에서 본문과 소스를 조회한다.
     * @param documentId 문서 식별자
     * @return 문서 상세
     */
    public DocumentVo get(Long documentId);

    /** 제목과 유형만 있으면 빈 문서를 등록한다.
     * @param type 문서 유형
     * @param edit 편집 내용
     * @param images 임시 식별자별 로컬 이미지
     * @return 저장한 상세
     */
    public DocumentVo create(DocumentType type, DocumentEditVo edit, Map<UUID, DocumentImageVo> images);

    /** 기준 버전이 일치하는 문서의 본문과 연결을 교체한다.
     * @param documentId 문서 식별자
     * @param revision 기준 버전
     * @param edit 편집 내용
     * @param images 임시 식별자별 로컬 이미지
     * @return 수정한 상세
     */
    public DocumentVo update(Long documentId, Long revision, DocumentEditVo edit, Map<UUID, DocumentImageVo> images);

    /** 기준 버전을 검증한 뒤 미저장 본문과 참조 이미지를 독립 복사한다.
     * @param documentId 원본 식별자
     * @param revision 기준 버전
     * @param edit 편집 내용
     * @param images 임시 식별자별 로컬 이미지
     * @return 사본 상세
     */
    public DocumentVo copy(Long documentId, Long revision, DocumentEditVo edit, Map<UUID, DocumentImageVo> images);

    /** 기준 버전을 검증하고 소유 문서와 전용 이미지를 삭제한다.
     * @param documentId 문서 식별자
     * @param revision 기준 버전
     */
    public void delete(Long documentId, Long revision);

    /** 자유배치 문서에 이미지를 등록한다.
     * @param documentId 문서 식별자
     * @param image 업로드 이미지
     * @return 이미지 메타데이터
     */
    public DocumentAssetVo createAsset(Long documentId, DocumentImageVo image);

    /** 문서 소유권을 검사하고 이미지 원본을 읽는다.
     * @param documentId 문서 식별자
     * @param assetId 이미지 식별자
     * @return 이미지 원본
     */
    public DocumentImageVo getAsset(Long documentId, UUID assetId);

    /** 저장된 본문에서 사용하지 않는 이미지만 삭제한다.
     * @param documentId 문서 식별자
     * @param assetId 이미지 식별자
     */
    public void deleteAsset(Long documentId, UUID assetId);
}
