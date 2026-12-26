package com.moon.catchup.repository.document;

import java.util.List;

import com.moon.catchup.domain.document.DocumentSourceEntity;
import com.moon.catchup.domain.document.DocumentSourceId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** 소유권을 확인한 문서의 소스 연결을 관리한다. */
public interface DocumentSourceRepository extends JpaRepository<DocumentSourceEntity, DocumentSourceId> {
    /** @param documentId 소유 문서
     * @return 저장한 순서의 소스 연결
     */
    public List<DocumentSourceEntity> findByDocumentIdOrderBySortOrder(Long documentId);

    /** 순서 유일성 제약을 지키도록 새 연결 저장 전에 기존 연결만 일괄 삭제한다.
     * @param documentId 잠근 문서
     */
    @Modifying
    @Query("delete from DocumentSourceEntity link where link.documentId = :documentId")
    public void deleteLinks(Long documentId);
}
