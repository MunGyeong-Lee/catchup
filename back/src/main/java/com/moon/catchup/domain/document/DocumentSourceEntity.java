package com.moon.catchup.domain.document;

import com.moon.catchup.domain.OwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/** 문서에 연결한 소스의 실제 유형과 순서를 저장한다. */
@Entity
@Table(name = "document_sources")
@IdClass(DocumentSourceId.class)
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DocumentSourceEntity extends OwnedEntity {
    @Id
    @Column(name = "document_id")
    private Long documentId;

    @Id
    @Column(name = "source_id")
    private Long sourceId;

    @Column(name = "source_type", nullable = false)
    private String sourceType;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;
}
