package com.moon.catchup.service.guid;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.guid.GuidImageVo;
import com.moon.catchup.domain.source.SourceAttachmentEntity;
import com.moon.catchup.repository.guid.GuidRepository;
import com.moon.catchup.repository.guid.GuidVersionRepository;
import com.moon.catchup.storage.source.SourceAttachmentStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 첨부 원본을 검증해 가이드 소유 PNG로 저장하고 참조가 끊긴 사본을 정리한다. */
@Service
@RequiredArgsConstructor
@Slf4j
public class GuidImageStorage {
    private static final int MAX_BYTES = 20 * 1024 * 1024;
    private final SourceAttachmentStorage sourceAttachmentStorage;
    private final GuidRepository guidRepository;
    private final GuidVersionRepository guidVersionRepository;
    private final TransactionTemplate transactionTemplate;

    /**
     * 소스 첨부의 UUID 전용 경로와 구분되는 사본 키를 만든다.
     *
     * @param guidId 소유 가이드
     * @param imageId 재사용하지 않는 사본 식별자
     * @return 첨부 접두어 아래의 상대 키
     */
    public static String key(long guidId, UUID imageId) {
        return "guid-images/" + guidId + "/" + imageId + ".png";
    }

    /**
     * 기존 문서의 검증된 PNG를 새 경로에 저장하고 등록 롤백 시 제거한다.
     * @param originalId 원본 문서
     * @param copyId 신규 문서
     * @param image 현재 본문에 연결된 이미지
     */
    public void duplicate(long originalId, long copyId, GuidImageVo image) {
        byte[] bytes = this.read(originalId, image);
        String destination = key(copyId, image.getImageId());
        this.guidRepository.lockImageNamespace(copyId);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) return;
                try {
                    GuidImageStorage.this.sourceAttachmentStorage.delete(destination);
                } catch (RuntimeException exception) {
                    log.warn("Rolled back image cleanup will retry: guidId={}", copyId, exception);
                }
            }
        });
        try {
            this.sourceAttachmentStorage.put(destination, "image/png", bytes.length, new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException exception) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, exception);
        }
    }

    /**
     * 잠긴 첨부의 실제 형식과 픽셀 수를 검사하고 예약된 키에 PNG를 기록한다.
     *
     * @param guidId 소유 가이드
     * @param pageNumber 페이지 번호
     * @param blockId 이미지 자리
     * @param imageId 새 사본 식별자
     * @param alt 대체 설명
     * @param attachment 공유 잠금을 획득한 원본
     * @return 저장된 사본 정보
     * @throws ApiException 형식이나 한도 위반 또는 파일 처리 실패
     */
    public GuidImageVo copy(long guidId, int pageNumber, int blockId, UUID imageId, String alt,
                            SourceAttachmentEntity attachment) {
        if (attachment.getSize() > MAX_BYTES) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        byte[] original = this.readBytes(attachment.getObjectKey());
        if (original.length != attachment.getSize()) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        BufferedImage image = decode(original, attachment.getContentType());
        GuidImageVo metadata = GuidImageVo.of(pageNumber, blockId, imageId, alt, image.getWidth(), image.getHeight());
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (!ImageIO.write(image, "png", output)) {
                throw new IOException("PNG writer unavailable");
            }
            if (output.size() > MAX_BYTES) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED);
            }
            this.sourceAttachmentStorage.put(key(guidId, imageId), "image/png", output.size(),
                    new ByteArrayInputStream(output.toByteArray()));
            return metadata;
        } catch (ApiException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, exception);
        }
    }

    private static BufferedImage decode(byte[] bytes, String type) {
        try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException("Unknown image format");
            }
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!("image/png".equals(type) && "PNG".equalsIgnoreCase(format))
                        && !("image/jpeg".equals(type) && "JPEG".equalsIgnoreCase(format))) {
                    throw new IOException("Unexpected image format");
                }
                reader.setInput(input, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 16_000_000) {
                    throw new IOException("Image pixel limit exceeded");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException exception) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, exception);
        }
    }

    /**
     * 가이드 잠금 범위에서 사본을 끝까지 읽어 유효한 PNG인지 확인한다.
     *
     * @param guidId 소유 가이드
     * @param image 저장된 사본 정보
     * @return 스트림을 닫은 뒤에도 사용할 수 있는 바이트
     * @throws ApiException 사본 누락, 손상 또는 읽기 실패
     */
    public byte[] read(long guidId, GuidImageVo image) {
        byte[] bytes = this.readBytes(key(guidId, image.getImageId()));
        try {
            BufferedImage decoded = decode(bytes, "image/png");
            if (decoded.getWidth() != image.getWidth() || decoded.getHeight() != image.getHeight()) {
                throw new IOException("Unexpected image dimensions");
            }
            return bytes;
        } catch (IOException | ApiException exception) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, exception);
        }
    }

    private byte[] readBytes(String key) {
        try (InputStream input = this.sourceAttachmentStorage.read(key, null)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new IOException("Image byte limit exceeded");
            }
            return bytes;
        } catch (IOException | RuntimeException exception) {
            throw new ApiException(ErrorCode.INTERNAL_ERROR, exception);
        }
    }

    /**
     * 기본 매일 한국 시간 04시에 catchup.attachments.cleanup-cron 설정으로 실행한다.
     * 목록 조회 후 가이드 공유 잠금으로 업로드 확정을 기다리고 현재 문서와 모든 저장 버전에서 참조가 사라진 키만 삭제한다.
     * UUID를 재사용하지 않으므로 판정 후에는 잠금이 필요 없다. 실패한 키는 다음 실행에 재시도한다.
     */
    @Scheduled(cron = "${catchup.attachments.cleanup-cron:0 0 4 * * *}", zone = "Asia/Seoul")
    public void reconcile() {
        List<String> keyList;
        try {
            keyList = this.sourceAttachmentStorage.listGuidImageKeys();
        } catch (RuntimeException exception) {
            log.warn("Guide image listing failed", exception);
            return;
        }
        for (String objectKey : keyList) {
            try {
                long guidId = Long.parseLong(objectKey.split("/")[1]);
                Boolean referenced = this.transactionTemplate.execute(status -> {
                    this.guidRepository.lockImageNamespace(guidId);
                    return this.guidRepository.findForImageCleanupByGuidId(guidId)
                                .map(guid -> GuidImageVo.restoreList(guid.getContent()).stream()
                                        .anyMatch(image -> key(guidId, image.getImageId()).equals(objectKey))
                                        || this.guidVersionRepository.getImageIds(guidId).stream()
                                                .anyMatch(id -> key(guidId, id).equals(objectKey)))
                                .orElse(false);
                });
                if (Boolean.FALSE.equals(referenced)) {
                    this.sourceAttachmentStorage.delete(objectKey);
                }
            } catch (RuntimeException exception) {
                log.warn("Guide image cleanup will retry: key={}", objectKey, exception);
            }
        }
    }
}
