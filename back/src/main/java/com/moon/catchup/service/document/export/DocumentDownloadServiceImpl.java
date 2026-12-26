package com.moon.catchup.service.document.export;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.common.security.CurrentUser;
import com.moon.catchup.domain.document.DocumentAssetEntity;
import com.moon.catchup.domain.document.DocumentEntity;
import com.moon.catchup.domain.document.DocumentType;
import com.moon.catchup.domain.document.DownloadVo;
import com.moon.catchup.repository.document.DocumentAssetRepository;
import com.moon.catchup.repository.document.DocumentRepository;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import lombok.RequiredArgsConstructor;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 문서 행 잠금 안에서 소유권과 버전을 검사하고 이미지까지 PDF에 복사한다. */
@Service
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "true")
@RequiredArgsConstructor
public class DocumentDownloadServiceImpl implements DocumentDownloadService {
    private final DocumentRepository documentRepository;
    private final DocumentAssetRepository documentAssetRepository;
    private final SourceAttachmentStorage sourceAttachmentStorage;
    private final TransactionTemplate transactionTemplate;
    private final JsonMapper jsonMapper;
    private final Semaphore slots = new Semaphore(2);

    /** {@inheritDoc} PNG 변환과 파일 기록은 문서 잠금을 해제한 후 실행한다. */
    @Override
    public DownloadVo createDownload(long documentId, long revision, String format) {
        if (documentId < 1 || revision < 0 || !("PDF".equals(format) || "PNG".equals(format))) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        if (!this.slots.tryAcquire()) throw new ApiException(ErrorCode.DOCUMENT_EXPORT_BUSY);
        Path path = null;
        try {
            String title;
            String extension;
            try (PDDocument pdf = new PDDocument()) {
                DocumentPageRenderer renderer = new DocumentPageRenderer(pdf);
                title = this.transactionTemplate.execute(status -> this.draw(documentId, revision, format, renderer));
                path = Files.createTempFile("catchup-export-", ".tmp");
                if ("PDF".equals(format)) {
                    extension = "pdf";
                    pdf.save(path.toFile());
                } else {
                    extension = pdf.getNumberOfPages() == 1 ? "png" : "zip";
                    try (OutputStream output = Files.newOutputStream(path)) {
                        renderer.writeImages(output);
                    }
                }
            }
            return DownloadVo.of(title, extension, path);
        } catch (IOException | RuntimeException failure) {
            if (path != null) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            if (failure instanceof ApiException error) throw error;
            throw new ApiException(ErrorCode.INTERNAL_ERROR, failure);
        } finally {
            this.slots.release();
        }
    }

    private String draw(long id, long revision, String format, DocumentPageRenderer renderer) {
        UUID owner = CurrentUser.id();
        DocumentEntity document = this.documentRepository.lockOwned(id)
                .filter(item -> owner != null && owner.equals(item.getOwnerId()))
                .orElseThrow(() -> new ApiException(ErrorCode.DOCUMENT_NOT_FOUND));
        if (document.getRevision() != revision) throw new ApiException(ErrorCode.DOCUMENT_REVISION_CONFLICT);
        JsonNode content = this.jsonMapper.valueToTree(document.getContent());
        try {
            if (document.getDocumentType() == DocumentType.COVER_LETTER) {
                if (!"PDF".equals(format)) throw new ApiException(ErrorCode.INVALID_REQUEST);
                renderer.drawQuestions(content.path("questions"));
            } else {
                renderer.drawPages(content.path("pages"), assetId -> this.readImage(id, assetId));
            }
        } catch (IllegalArgumentException failure) {
            throw new ApiException(ErrorCode.INVALID_REQUEST, failure);
        } catch (IOException failure) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, failure);
        }
        return document.getTitle();
    }

    private BufferedImage readImage(long id, UUID assetId) {
        DocumentAssetEntity asset = this.documentAssetRepository.findByDocumentIdAndId(id, assetId)
                .orElseThrow(() -> new ApiException(ErrorCode.ATTACHMENT_NOT_FOUND));
        try (InputStream input = this.sourceAttachmentStorage.read(asset.getObjectKey(), null)) {
            BufferedImage image = ImageIO.read(input);
            if (image == null) throw new IOException("Unreadable document image");
            return image;
        } catch (IOException | RuntimeException failure) {
            throw new ApiException(ErrorCode.ATTACHMENT_STORAGE_UNAVAILABLE, failure);
        }
    }
}
