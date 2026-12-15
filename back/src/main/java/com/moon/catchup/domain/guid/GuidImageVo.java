package com.moon.catchup.domain.guid;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/** 저장한 이미지 값과 가이드 내 위치를 보관한다. */
@Getter
public final class GuidImageVo {
    private final Integer pageNumber;
    private final Integer blockId;
    private final UUID imageId;
    private final String alt;
    private final Integer width;
    private final Integer height;

    /**
     * 검증한 값을 초기화한다.
     *
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @param imageId 불변 PNG 사본 식별자
     * @param alt 대체 설명
     * @param width 가로 픽셀 수
     * @param height 세로 픽셀 수
     */
    private GuidImageVo(Integer pageNumber, Integer blockId, UUID imageId, String alt, Integer width, Integer height) {
        this.pageNumber = pageNumber;
        this.blockId = blockId;
        this.imageId = imageId;
        this.alt = alt;
        this.width = width;
        this.height = height;
    }

    /**
     * 위치와 내용을 검증하고 불변 값으로 만든다.
     *
     * @param pageNumber 페이지 번호
     * @param blockId 블록 식별자
     * @param imageId 불변 PNG 사본 식별자
     * @param alt 대체 설명
     * @param width 가로 픽셀 수
     * @param height 세로 픽셀 수
     * @return 검증된 값
     * @throws ApiException 위치 또는 내용이 유효하지 않은 경우
     */
    public static GuidImageVo of(Integer pageNumber, Integer blockId, UUID imageId, String alt, Integer width, Integer height) {
        if (pageNumber == null || pageNumber < 1 || blockId == null || blockId < 1
                || imageId == null || alt == null || alt.isBlank() || alt.length() > 500 || alt.indexOf(0) >= 0
                || width == null || height == null || width < 1 || height < 1 || (long) width * height > 16_000_000) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED);
        }
        return new GuidImageVo(pageNumber, blockId, imageId, alt, width, height);
    }

    /**
     * 기존 가이드에서 생략된 목록은 빈 목록으로 복원한다.
     *
     * @param content 가이드 JSONB
     * @return 저장 순서의 목록
     */
    public static List<GuidImageVo> restoreList(Map<?, ?> content) {
        if (!content.containsKey("images")) {
            return List.of();
        }
        return ((List<?>) content.get("images")).stream().map(item -> restore((Map<?, ?>) item)).toList();
    }

    private static GuidImageVo restore(Map<?, ?> fields) {
        return of((Integer) fields.get("pageNumber"), (Integer) fields.get("blockId"),
                UUID.fromString((String) fields.get("imageId")), (String) fields.get("alt"),
                (Integer) fields.get("width"), (Integer) fields.get("height"));
    }

    /**
     * 위치와 내용을 JSONB 필드로 변환한다.
     *
     * @return 저장 필드
     */
    public Map<String, Object> toStoredFields() {
        return Map.of("pageNumber", this.pageNumber,
                "blockId", this.blockId,
                "imageId", this.imageId.toString(),
                "alt", this.alt,
                "width", this.width,
                "height", this.height);
    }
}
