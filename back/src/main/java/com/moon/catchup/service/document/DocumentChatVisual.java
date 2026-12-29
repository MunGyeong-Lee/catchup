package com.moon.catchup.service.document;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** 선택 페이지와 시각 진단을 검증하고 JPEG 메타데이터를 제거한다. */
public final class DocumentChatVisual {
    private static final String PREFIX = "data:image/jpeg;base64,";
    private static final int MAX_BYTES = 512 * 1024;

    private DocumentChatVisual() {
    }

    /**
     * 실제 선택된 페이지와 블록을 확인하고 이미지와 텍스트를 분리한다.
     * @param prompt 요청마다 복사한 제공자 입력
     * @param imageList 현재 페이지를 마지막에 유지할 이미지 목록
     * @return 결과 검토 요청 여부
     * @throws ApiException 선택 불일치, 잘못된 형식 또는 크기 초과
     */
    public static boolean prepare(Map<String, Object> prompt, List<String> imageList) {
        if (!(prompt.get("context") instanceof Map<?, ?> context) || !context.containsKey("visual")) return false;
        if (!(context.get("visual") instanceof Map<?, ?> visual)
                || !visual.keySet().equals(Set.of("pageId", "phase", "pageImage", "diagnostics"))
                || !(visual.get("pageId") instanceof String pageId) || !isUuid(pageId)
                || !(visual.get("phase") instanceof String phase) || !Set.of("initial", "review").contains(phase)
                || !(visual.get("pageImage") instanceof String image)
                || !(visual.get("diagnostics") instanceof List<?> diagnostics) || diagnostics.size() > 20
                || diagnostics.stream().anyMatch(item -> !(item instanceof String text) || text.length() > 160)
                || !(context.get("sourceIds") instanceof List<?> ids) || ids.isEmpty()
                || "COVER_LETTER".equals(prompt.get("documentType"))
                || !(prompt.get("selection") instanceof Map<?, ?> selection)
                || !Set.of("pageId", "blockId").containsAll(selection.keySet())
                || !pageId.equals(selection.get("pageId"))
                || !(prompt.get("content") instanceof Map<?, ?> content)
                || !(content.get("pages") instanceof List<?> pages)
                || pages.stream().noneMatch(item -> item instanceof Map<?, ?> page && pageId.equals(page.get("pageId"))
                    && containsBlock(page, selection.get("blockId")))) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        imageList.add(cleanImage(image));
        Map<Object, Object> settings = new HashMap<>(context);
        settings.remove("visual");
        prompt.put("visual", Map.of("pageId", pageId, "phase", phase, "diagnostics", diagnostics));
        prompt.put("context", settings);
        return "review".equals(phase);
    }

    private static boolean containsBlock(Map<?, ?> page, Object blockId) {
        return blockId == null || blockId instanceof String id && isUuid(id)
                && page.get("blocks") instanceof List<?> blocks
                && blocks.stream().anyMatch(item -> item instanceof Map<?, ?> block && id.equals(block.get("blockId")));
    }

    private static boolean isUuid(String value) {
        try {
            return UUID.fromString(value).toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** JPEG 디코더로 크기를 먼저 검사하고 픽셀만 새 메모리 스트림에 기록한다. */
    private static String cleanImage(String image) {
        if (!image.startsWith(PREFIX) || image.length() > PREFIX.length() + 4 * ((MAX_BYTES + 2) / 3)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(image.substring(PREFIX.length()));
            if (bytes.length > MAX_BYTES || bytes.length < 4 || bytes[bytes.length - 2] != (byte) 0xff
                    || bytes[bytes.length - 1] != (byte) 0xd9) throw new IOException();
            try (MemoryCacheImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                ImageReader reader = ImageIO.getImageReadersByFormatName("JPEG").next();
                try {
                    reader.setInput(input, true, true);
                    if (reader.getWidth(0) > 1280 || reader.getHeight(0) > 1280) throw new IOException();
                    BufferedImage page = reader.read(0);
                    ByteArrayOutputStream output = new ByteArrayOutputStream();
                    try (MemoryCacheImageOutputStream buffer = new MemoryCacheImageOutputStream(output)) {
                        if (!ImageIO.write(page, "jpeg", buffer)) throw new IOException();
                    }
                    if (output.size() > MAX_BYTES) throw new IOException();
                    return PREFIX + Base64.getEncoder().encodeToString(output.toByteArray());
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | RuntimeException failure) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }
}
