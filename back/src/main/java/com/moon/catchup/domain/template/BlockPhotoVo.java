package com.moon.catchup.domain.template;

import java.util.Map;
import java.util.Set;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import lombok.Getter;

/**
 * 이미지 블록의 원본 선택과 비파괴 편집 설정을 보관한다.
 *
 * <p>정렬은 좌측 상단부터 행 우선으로 0~8, 이동은 블록 너비와 높이의 배수다.
 * 모서리 반경은 표시 영역 짧은 변의 백분율이다.
 */
@Getter
public final class BlockPhotoVo {
    private static final Set<String> FITS = Set.of("CONTAIN", "COVER", "STRETCH");
    private static final Set<String> FIELDS = Set.of("src", "removed", "fit", "alignment", "rotation", "zoom",
            "offsetX", "offsetY", "flipX", "flipY", "circle", "radius", "opacity");

    private final String src;
    private final boolean removed;
    private final String fit;
    private final int alignment;
    private final int rotation;
    private final double zoom;
    private final double offsetX;
    private final double offsetY;
    private final boolean flipX;
    private final boolean flipY;
    private final boolean circle;
    private final double radius;
    private final double opacity;

    /**
     * 원본과 검증한 이미지 변환 설정을 초기화한다.
     * @param photo 페이지 디자인의 이미지 속성
     */
    private BlockPhotoVo(Map<?, ?> photo) {
        this.src = (String) photo.get("src");
        this.removed = flag(photo, "removed");
        this.fit = photo.containsKey("fit") ? (String) photo.get("fit") : "CONTAIN";
        this.alignment = (int) number(photo, "alignment", 4, 0, 8);
        this.rotation = (int) number(photo, "rotation", 0, 0, 270);
        this.zoom = number(photo, "zoom", 1, 0.25, 5);
        this.offsetX = number(photo, "offsetX", 0, -1e9, 1e9);
        this.offsetY = number(photo, "offsetY", 0, -1e9, 1e9);
        this.flipX = flag(photo, "flipX");
        this.flipY = flag(photo, "flipY");
        this.circle = flag(photo, "circle");
        this.radius = number(photo, "radius", 0, 0, 50);
        this.opacity = number(photo, "opacity", 1, 0, 1);
    }

    /**
     * 이미지 변환 속성을 검사하고 생략된 속성에 중앙 맞춤 기준의 기본값을 적용한다.
     * 원본 데이터 검사는 {@link GridPageDesign#readImageBytes(String)}에서 수행한다.
     * @param photo 이미지 블록의 편집 속성
     * @return 원본 선택과 좌표 변환 정보
     * @throws ApiException 알 수 없는 속성, 잘못된 형식 또는 범위일 때
     */
    public static BlockPhotoVo from(Map<?, ?> photo) {
        if (photo == null || !FIELDS.containsAll(photo.keySet())
                || photo.containsKey("src") && (!(photo.get("src") instanceof String) || flag(photo, "removed"))
                || photo.containsKey("fit") && (!(photo.get("fit") instanceof String fit) || !FITS.contains(fit))
                || number(photo, "rotation", 0, 0, 270) % 90 != 0
                || number(photo, "alignment", 4, 0, 8) % 1 != 0) {
            throw invalid();
        }
        return new BlockPhotoVo(photo);
    }

    /**
     * 선택적 플래그를 읽어 누락된 값은 false로 처리한다.
     * @param photo 편집 속성
     * @param key 플래그 이름
     * @return 플래그 설정 여부
     */
    private static boolean flag(Map<?, ?> photo, String key) {
        if (!photo.containsKey(key)) {
            return false;
        }
        if (photo.get(key) instanceof Boolean value) {
            return value;
        }
        throw invalid();
    }

    /**
     * 범위 안의 유한한 숫자만 읽는다.
     * @param photo 편집 속성
     * @param key 숫자 속성 이름
     * @param fallback 생략 시 기본값
     * @param min 최솟값
     * @param max 최댓값
     * @return 검증한 값 또는 기본값
     */
    private static double number(Map<?, ?> photo, String key, double fallback, double min, double max) {
        if (!photo.containsKey(key)) {
            return fallback;
        }
        if (photo.get(key) instanceof Number value && value.doubleValue() >= min && value.doubleValue() <= max) {
            return value.doubleValue();
        }
        throw invalid();
    }

    /**
     * 이미지 설정 오류를 디자인 입력 필드에 연결한다.
     * @return 요청 검증 오류
     */
    private static ApiException invalid() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("design", "이미지 편집 설정을 확인해 주세요."));
    }
}
