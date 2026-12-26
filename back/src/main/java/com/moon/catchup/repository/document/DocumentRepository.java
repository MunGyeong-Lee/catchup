package com.moon.catchup.repository.document;

import java.util.List;
import java.util.Optional;

import com.moon.catchup.domain.document.DocumentEntity;
import com.moon.catchup.domain.document.DocumentTemplateEntity;
import com.moon.catchup.domain.source.SourceEntity;
import com.moon.catchup.repository.OwnedRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** 인증된 사용자의 문서만 조회한다. */
public interface DocumentRepository extends OwnedRepository<DocumentEntity> {
    /** 템플릿 삭제의 ON DELETE SET NULL과 같은 순서로 문서보다 먼저 소유 템플릿을 잠근다.
     * @param id 연결할 템플릿 식별자
     * @return 저장 확정까지 삭제할 수 없는 템플릿 또는 빈 값
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT item FROM DocumentTemplateEntity item WHERE item.id = :id AND " + OWNER_CONDITION)
    public Optional<DocumentTemplateEntity> lockOwnedTemplate(Long id);

    /** 소스의 유형 변경과 삭제를 막기 위해 요청 순서와 무관하게 식별자 순으로 공유 잠금을 얻는다.
     * @param ids 연결할 소스 식별자 목록
     * @return 저장 확정까지 보호하는 소유 소스 목록
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT item FROM SourceEntity item WHERE item.id IN :ids AND " + OWNER_CONDITION + " ORDER BY item.id")
    public List<SourceEntity> lockOwnedSources(List<Long> ids);

    /** 이미지 읽기·복사와 삭제가 겹치지 않도록 문서 행을 잠근다.
     * @param id 문서 식별자
     * @return 소유 문서 또는 빈 값
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT item FROM DocumentEntity item WHERE item.id = :id AND " + OWNER_CONDITION)
    public Optional<DocumentEntity> lockOwned(Long id);
}
