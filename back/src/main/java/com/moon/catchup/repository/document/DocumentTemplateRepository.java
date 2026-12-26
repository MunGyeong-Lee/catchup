package com.moon.catchup.repository.document;

import java.util.Optional;
import java.util.UUID;

import com.moon.catchup.domain.document.DocumentTemplateEntity;
import com.moon.catchup.domain.document.DocumentType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** 소유자별 템플릿을 수정 시각과 식별자 역순으로 조회한다. */
public interface DocumentTemplateRepository extends JpaRepository<DocumentTemplateEntity, Long> {
    public Optional<DocumentTemplateEntity> findByIdAndOwnerId(Long id, UUID ownerId);

    public Page<DocumentTemplateEntity> findByOwnerId(UUID ownerId, Pageable pageable);

    public Page<DocumentTemplateEntity> findByOwnerIdAndDocumentType(UUID ownerId, DocumentType documentType,
            Pageable pageable);
}
