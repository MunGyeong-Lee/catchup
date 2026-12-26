package com.moon.catchup.service.document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.UUID;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.document.DocumentAssetEntity;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 문서별 불변 이미지 경로에 S3 객체를 쓰고 DB 확정 결과에 따라 정리한다. */
@Service
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "catchup.documents.enabled", havingValue = "true")
public class DocumentImages {
    private static final int MAX_BYTES = 20 * 1024 * 1024;
    private final SourceAttachmentStorage sourceAttachmentStorage;
    private final DocumentImageCleanup documentImageCleanup;

    /** PNG/JPEG 형식과 디코딩 가능 여부를 최대 1600만 픽셀까지 검사한다.
     * @param bytes 업로드 원본
     * @param type 요청 MIME 유형
     * @throws ApiException 이미지가 아니거나 크기를 초과한 경우
     */
    public void validate(byte[] bytes, String type) {
        try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (bytes.length > MAX_BYTES || !readers.hasNext()) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED);
            }
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName();
                reader.setInput(input, true, true);
                if (!(("image/png".equals(type) && "PNG".equalsIgnoreCase(format))
                        || ("image/jpeg".equals(type) && "JPEG".equalsIgnoreCase(format)))
                        || (long) reader.getWidth(0) * reader.getHeight(0) > 16_000_000) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED);
                }
                reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException exception) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, exception);
        }
    }

    /** 새 객체만 롤백 정리에 등록하고 S3에 저장한다.
     * @param documentId 대상 문서
     * @param assetId 새 이미지 식별자
     * @param fileName 원본 이름
     * @param type 검증한 MIME 유형
     * @param bytes 검증한 이미지
     * @return DB에 저장할 메타데이터
     */
    public DocumentAssetEntity write(Long documentId, UUID assetId, String fileName, String type, byte[] bytes) {
        String key = "document-images/" + documentId + "/" + assetId;
        this.documentImageCleanup.reserveUpload(key);
        this.scheduleDelete(key, TransactionSynchronization.STATUS_ROLLED_BACK);
        try {
            this.sourceAttachmentStorage.put(key, type, bytes.length, new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException exception) {
            log.warn("Document image storage failed stage=put errorType={}", exception.getClass().getSimpleName());
            throw new ApiException(ErrorCode.ATTACHMENT_STORAGE_UNAVAILABLE);
        }
        return DocumentAssetEntity.builder().id(assetId).documentId(documentId).fileName(fileName)
                .contentType(type).sizeBytes(bytes.length).objectKey(key).build();
    }

    /** 문서 잠금을 유지하면서 전체 객체를 읽는다.
     * @param asset 소유권을 확인한 이미지
     * @return 크기가 일치하는 원본
     */
    public byte[] read(DocumentAssetEntity asset) {
        try (InputStream input = this.sourceAttachmentStorage.read(asset.getObjectKey(), null)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES || bytes.length != asset.getSizeBytes()) {
                throw new IOException("Invalid document image size");
            }
            return bytes;
        } catch (IOException | RuntimeException exception) {
            log.warn("Document image storage failed stage=read errorType={}", exception.getClass().getSimpleName());
            throw new ApiException(ErrorCode.ATTACHMENT_STORAGE_UNAVAILABLE);
        }
    }

    /** 메타데이터 삭제가 확정된 뒤에만 객체를 지운다.
     * @param asset 삭제 대상 이미지
     */
    public void removeAfterCommit(DocumentAssetEntity asset) {
        String key = "document-images/" + asset.getDocumentId() + "/" + asset.getId();
        if (!key.equals(asset.getObjectKey())) return;
        this.documentImageCleanup.enqueueDelete(key);
        this.scheduleDelete(key, TransactionSynchronization.STATUS_COMMITTED);
    }

    private void scheduleDelete(String key, int expectedStatus) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == expectedStatus) {
                    DocumentImages.this.documentImageCleanup.retry(key);
                }
            }
        });
    }
}
