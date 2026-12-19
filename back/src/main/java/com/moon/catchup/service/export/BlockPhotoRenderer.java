package com.moon.catchup.service.export;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;

import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.template.BlockPhotoVo;
import com.moon.catchup.domain.template.GridPageDesign;
import com.moon.catchup.domain.template.GridTemplateBlockPlacementVo;
import org.springframework.http.HttpHeaders;

/**
 * 화면과 같은 순서로 이미지 변환을 적용해 PDF와 DOCX에서 공유할 투명 PNG를 만든다.
 *
 * <p>회전된 크기로 맞춤과 정렬을 계산한 뒤 블록 축을 기준으로 반전하고 잘라낸다.
 * 편집용 원본과 가이드의 첨부 이미지는 변경하지 않는다.
 */
public final class BlockPhotoRenderer {
    private static final double PIXELS_PER_MM = 300 / 25.4;

    /** 정적 이미지 변환 메서드만 제공한다. */
    private BlockPhotoRenderer() {
    }

    /**
     * 교체 이미지가 있으면 그 원본을 사용하고 없으면 가이드 이미지를 사용한다.
     * @param photo 이미지 편집 속성
     * @param original 기존 가이드의 이미지 바이트. 없으면 null
     * @param alt 이미지 대체 설명
     * @param widthMm 블록의 내용 너비(mm)
     * @param heightMm 블록의 내용 높이(mm)
     * @param placement 기존 그리드 배치
     * @param blockId 페이지 내 블록 식별자
     * @return 변환된 PNG 요소. 사용자가 제거했거나 이미지가 없으면 null
     * @throws ApiException 이미지 또는 변환 설정을 읽을 수 없는 경우
     */
    public static ImageVo render(Map<?, ?> photo, byte[] original, String alt, double widthMm, double heightMm,
                                 GridTemplateBlockPlacementVo placement, int blockId) {
        BlockPhotoVo settings = BlockPhotoVo.from(photo);
        if (settings.isRemoved() || settings.getSrc() == null && original == null) {
            return null;
        }
        byte[] bytes = settings.getSrc() == null ? original : GridPageDesign.readImageBytes(settings.getSrc());
        int width = Math.max(1, (int) Math.round(widthMm * PIXELS_PER_MM));
        int height = Math.max(1, (int) Math.round(heightMm * PIXELS_PER_MM));
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
            if (source == null) {
                throw new IOException("Unsupported block image");
            }
            BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = canvas.createGraphics();
            try {
                draw(graphics, settings, source, orientation(bytes), width, height);
            } finally {
                graphics.dispose();
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(canvas, "png", output);
            return ImageVo.of(output.toByteArray(), alt, width, height, placement, blockId);
        } catch (IOException failure) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, Map.of("design", "이미지를 읽을 수 없습니다."),
                    HttpHeaders.EMPTY, failure);
        }
    }

    /**
     * 회전된 사진 크기로 맞춤을 계산하고 이동과 모서리 마스크를 적용한다.
     * @param graphics 출력 캔버스
     * @param photo 검증된 설정
     * @param source 원본 사진
     * @param orientation JPEG 촬영 방향에 따른 중심 기준 회전과 반전
     * @param width 블록 너비(px)
     * @param height 블록 높이(px)
     */
    private static void draw(Graphics2D graphics, BlockPhotoVo photo, BufferedImage source,
                             AffineTransform orientation, int width, int height) {
        boolean portraitTurn = orientation.getScaleX() == 0;
        int originalWidth = portraitTurn ? source.getHeight() : source.getWidth();
        int originalHeight = portraitTurn ? source.getWidth() : source.getHeight();
        boolean swapped = photo.getRotation() % 180 != 0;
        double rotatedWidth = swapped ? originalHeight : originalWidth;
        double rotatedHeight = swapped ? originalWidth : originalHeight;
        double side = Math.min(width, height);
        double frameWidth = photo.isCircle() ? side : width;
        double frameHeight = photo.isCircle() ? side : height;
        double scale = "COVER".equals(photo.getFit())
                ? Math.max(frameWidth / rotatedWidth, frameHeight / rotatedHeight)
                : Math.min(frameWidth / rotatedWidth, frameHeight / rotatedHeight);
        boolean stretch = "STRETCH".equals(photo.getFit());
        double drawWidth = (stretch ? frameWidth : rotatedWidth * scale) * photo.getZoom();
        double drawHeight = (stretch ? frameHeight : rotatedHeight * scale) * photo.getZoom();
        double centerX = width / 2.0 + shift(frameWidth - drawWidth, photo.getAlignment() % 3, width * photo.getOffsetX());
        double centerY = height / 2.0 + shift(frameHeight - drawHeight, photo.getAlignment() / 3, height * photo.getOffsetY());
        AffineTransform transform = AffineTransform.getTranslateInstance(centerX, centerY);
        transform.scale(photo.isFlipX() ? -1 : 1, photo.isFlipY() ? -1 : 1);
        transform.quadrantRotate(photo.getRotation() / 90);
        transform.scale((swapped ? drawHeight : drawWidth) / originalWidth,
                (swapped ? drawWidth : drawHeight) / originalHeight);
        transform.concatenate(orientation);
        transform.translate(-source.getWidth() / 2.0, -source.getHeight() / 2.0);
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        graphics.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (float) photo.getOpacity()));
        graphics.drawImage(source, transform, null);
        if (!photo.isCircle() && photo.getRadius() == 0) {
            return;
        }
        Area visible;
        if (photo.isCircle()) {
            visible = new Area(new Ellipse2D.Double((width - side) / 2, (height - side) / 2, side, side));
        } else {
            double arc = photo.getRadius() / 50 * Math.min(side, Math.min(drawWidth, drawHeight));
            visible = new Area(new RoundRectangle2D.Double(0, 0, width, height, arc, arc));
            visible.intersect(new Area(new RoundRectangle2D.Double(centerX - drawWidth / 2,
                    centerY - drawHeight / 2, drawWidth, drawHeight, arc, arc)));
        }
        Area outside = new Area(new Rectangle2D.Double(0, 0, width, height));
        outside.subtract(visible);
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setComposite(AlphaComposite.Clear);
        graphics.fill(outside);
    }

    /**
     * 정렬 기준점에서 이동하되 빈 공간 또는 잘리는 영역만큼만 허용한다.
     * @param space 블록 크기와 표시 크기의 차
     * @param alignment 시작 0, 중앙 1, 끝 2
     * @param offset 이동 거리(px)
     * @return 블록 중심에서 사진 중심까지의 거리(px)
     */
    private static double shift(double space, int alignment, double offset) {
        return Math.clamp(space * alignment / 2 + offset, Math.min(space, 0), Math.max(space, 0)) - space / 2;
    }

    /**
     * 브라우저처럼 JPEG의 EXIF 방향을 먼저 적용한다. 첫 스캔 전 APP1만 확인하고
     * 방향 정보가 없거나 손상된 경우 원본 픽셀 순서를 유지한다.
     * @param bytes 원본 파일
     * @return 이미지 중심 기준 촬영 방향 변환
     */
    private static AffineTransform orientation(byte[] bytes) {
        ByteBuffer input = ByteBuffer.wrap(bytes);
        if (input.remaining() >= 2 && input.getShort() == (short) 0xffd8) {
            while (input.remaining() >= 4 && input.get() == (byte) 0xff) {
                int marker = Byte.toUnsignedInt(input.get());
                int length = Short.toUnsignedInt(input.getShort()) - 2;
                if (marker == 0xda || length < 0 || length > input.remaining()) {
                    break;
                }
                if (marker == 0xe1 && length >= 14 && input.getInt(input.position()) == 0x45786966
                        && input.getShort(input.position() + 4) == 0) {
                    return exifTransform(input.slice(input.position() + 6, length - 6));
                }
                input.position(input.position() + length);
            }
        }
        return new AffineTransform();
    }

    /**
     * EXIF의 첫 TIFF 디렉터리 안에서 방향 태그(0x0112) 한 개만 읽는다.
     * @param tiff JPEG APP1 구간을 벗어나지 않는 TIFF 헤더와 디렉터리
     * @return 촬영 방향에 해당하는 90도 단위 회전 및 반전
     */
    private static AffineTransform exifTransform(ByteBuffer tiff) {
        AffineTransform result = new AffineTransform();
        short order = tiff.getShort();
        if (order == 0x4949) {
            tiff.order(ByteOrder.LITTLE_ENDIAN);
        } else if (order != 0x4d4d) {
            return result;
        }
        if (tiff.getShort() != 42) {
            return result;
        }
        int offset = tiff.getInt();
        if (offset < 8 || offset > tiff.limit() - 2) {
            return result;
        }
        int count = Short.toUnsignedInt(tiff.getShort(offset));
        for (int i = 0, entry = offset + 2; i < count && entry <= tiff.limit() - 12; i++, entry += 12) {
            if (tiff.getShort(entry) == 0x0112 && tiff.getShort(entry + 2) == 3 && tiff.getInt(entry + 4) == 1) {
                int value = tiff.getShort(entry + 8);
                if (value == 2 || value == 4 || value == 5 || value == 7) {
                    result.scale(-1, 1);
                }
                result.quadrantRotate(switch (value) {
                    case 3, 4 -> 2;
                    case 5, 6 -> 1;
                    case 7, 8 -> 3;
                    default -> 0;
                });
                break;
            }
        }
        return result;
    }
}
