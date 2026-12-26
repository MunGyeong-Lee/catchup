package com.moon.catchup.domain.document;

import java.util.UUID;

import com.moon.catchup.domain.OwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/** 문서별 이미지의 S3 메타데이터를 저장한다. */
@Entity
@Table(name = "document_assets")
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DocumentAssetEntity extends OwnedEntity {
    @Id
    @Column(name = "asset_id")
    private UUID id;

    @Column(name = "document_id", nullable = false)
    private Long documentId;

    @Column(name = "object_key", nullable = false)
    private String objectKey;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Column(name = "content_type", nullable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;
}
