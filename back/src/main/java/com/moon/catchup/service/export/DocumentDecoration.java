package com.moon.catchup.service.export;

import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.POINTS_PER_MILLIMETER;
import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.fields;
import static com.moon.catchup.domain.export.DocumentBlockBoundsVo.number;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

import com.moon.catchup.domain.export.DocumentBlockBoundsVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.ElementVo;
import com.moon.catchup.domain.export.DocumentExportInputVo.PageVo;
import com.moon.catchup.domain.template.GridPageDesign;
import com.moon.catchup.domain.template.TemplatePageOrientation;
import lombok.Getter;

/**
 * PDF와 Word에 공통으로 사용하는 배경, 그림자, 테두리 전용 투명 이미지다.
 *
 * <p>포인트 좌표로 작성하되 한 포인트당 두 픽셀을 사용한다. PDF는 앞 블록이 뒷 블록의
 * 본문을 덮을 수 있도록 블록마다 원본 크기만큼 그린다. Word는 편집 가능한 본문과 표를
 * 유지하고 장식만 한 장으로 합쳐 용지 뒤에 고정한다.
 */
@Getter
public final class DocumentDecoration {
    private static final int SCALE = 2;
    private static final List<String> SIDES = List.of("top", "right", "bottom", "left");

    private final float left;
    private final float top;
    private final BufferedImage image;

    /**
     * 필요한 범위만 담을 수 있는 투명 캔버스를 만든다.
     * @param left 용지 좌측 기준 위치
     * @param top 용지 상단 기준 위치
     * @param width 캔버스 너비
     * @param height 캔버스 높이
     */
    private DocumentDecoration(float left, float top, float width, float height) {
        this.left = left;
        this.top = top;
        this.image = new BufferedImage(Math.max(1, (int) Math.ceil(width * SCALE)),
                Math.max(1, (int) Math.ceil(height * SCALE)), BufferedImage.TYPE_INT_ARGB);
    }

    /**
     * 래스터 너비를 용지 단위로 환산한다.
     * @return 출력 너비(포인트)
     */
    public float getWidth() {
        return this.image.getWidth() / (float) SCALE;
    }

    /**
     * 래스터 높이를 용지 단위로 환산한다.
     * @return 출력 높이(포인트)
     */
    public float getHeight() {
        return this.image.getHeight() / (float) SCALE;
    }

    /**
     * 페이지 전체 배경을 만든다. 옵션에 따라 Word에 필요한 블록 장식도 합성한다.
     * @param page 출력 페이지
     * @param includeBlocks 블록 장식을 함께 그릴지 여부
     * @return 용지 전체 장식. 그릴 내용이 없으면 null
     * @throws IOException 배경 이미지를 읽지 못한 경우
     */
    public static DocumentDecoration page(PageVo page, boolean includeBlocks) throws IOException {
        Map<?, ?> background = fields(page.getDesign(), "background");
        boolean hasBackground = background.get("image") instanceof String
                || (background.get("color") instanceof String color && !"#ffffff".equalsIgnoreCase(color));
        if (!hasBackground && (!includeBlocks || page.getDesign().isEmpty())) {
            return null;
        }
        TemplatePageOrientation orientation = page.getOrientation() == null
                ? TemplatePageOrientation.PORTRAIT : page.getOrientation();
        float width = orientation.getWidth() * POINTS_PER_MILLIMETER;
        float height = orientation.getHeight() * POINTS_PER_MILLIMETER;
        DocumentDecoration result = new DocumentDecoration(0, 0, width, height);
        Graphics2D graphics = result.graphics();
        boolean painted = hasBackground;
        try {
            if (hasBackground) {
                drawBackground(graphics, background, width, height, 0);
            }
            if (includeBlocks) {
                for (ElementVo element : DocumentBlockBoundsVo.drawingOrder(page)) {
                    DocumentBlockBoundsVo bounds = DocumentBlockBoundsVo.of(page, element);
                    if (bounds != null && decorated(DocumentBlockBoundsVo.style(page, element))) {
                        drawBlock(graphics, bounds, DocumentBlockBoundsVo.style(page, element));
                        painted = true;
                    }
                }
            }
        } finally {
            graphics.dispose();
        }
        return painted ? result : null;
    }

    /**
     * 블록 외곽과 그림자만 포함하는 PDF 장식을 만든다.
     * @param style 블록 서식
     * @param bounds 외곽 좌표
     * @return 장식이 없는 블록이면 null
     * @throws IOException 배경 이미지를 읽지 못한 경우
     */
    public static DocumentDecoration block(Map<?, ?> style, DocumentBlockBoundsVo bounds) throws IOException {
        if (!decorated(style)) {
            return null;
        }
        Map<?, ?> shadow = fields(style, "shadow");
        float blur = number(shadow, "blur", 0) * POINTS_PER_MILLIMETER;
        float dx = number(shadow, "x", 0) * POINTS_PER_MILLIMETER;
        float dy = number(shadow, "y", 0) * POINTS_PER_MILLIMETER;
        float start = Math.min(0, dx - blur);
        float before = Math.min(0, dy - blur);
        DocumentDecoration result = new DocumentDecoration(bounds.getLeft() + start, bounds.getTop() + before,
                bounds.getWidth() + Math.max(0, dx + blur) - start,
                bounds.getHeight() + Math.max(0, dy + blur) - before);
        Graphics2D graphics = result.graphics();
        try {
            drawBlock(graphics, bounds, style);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    /**
     * 배경과 선, 그림자 중 하나라도 표시할 수 있는지 확인한다.
     * @param style 블록 서식
     * @return 장식을 그릴지 여부
     */
    private static boolean decorated(Map<?, ?> style) {
        return !fields(style, "background").isEmpty() || !fields(style, "borders").isEmpty()
                || !fields(style, "shadow").isEmpty();
    }

    /**
     * 왼쪽 위가 원점인 용지 좌표에 맞게 출력 캔버스를 설정한다.
     * @return 호출자가 해제할 그리기 도구
     */
    private Graphics2D graphics() {
        Graphics2D graphics = this.image.createGraphics();
        graphics.scale(SCALE, SCALE);
        graphics.translate(-this.left, -this.top);
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        return graphics;
    }

    /**
     * 블록 좌표에서 바깥 그림자, 배경, 방향별 선을 차례로 그린다.
     * @param surface 용지 그리기 도구
     * @param bounds 블록 외곽
     * @param style 블록 서식
     * @throws IOException 배경을 읽지 못한 경우
     */
    private static void drawBlock(Graphics2D surface, DocumentBlockBoundsVo bounds, Map<?, ?> style)
            throws IOException {
        Graphics2D graphics = (Graphics2D) surface.create();
        try {
            graphics.translate(bounds.getLeft(), bounds.getTop());
            float width = bounds.getWidth();
            float height = bounds.getHeight();
            float radius = Math.min(number(style, "radius", 0) * POINTS_PER_MILLIMETER, Math.min(width, height) / 2);
            drawShadow(graphics, fields(style, "shadow"), width, height, radius);
            drawBackground(graphics, fields(style, "background"), width, height, radius);
            Map<?, ?> borders = fields(style, "borders");
            for (int index = 0; index < SIDES.size(); index++) {
                Map<?, ?> border = fields(borders, SIDES.get(index));
                if (number(border, "width", 0) > 0 && !"NONE".equals(border.get("style"))
                        && !"transparent".equals(border.get("color"))) {
                    drawBorder(graphics, border, width, height, radius, index);
                }
            }
        } finally {
            graphics.dispose();
        }
    }

    /**
     * 단색과 사진을 둥근 경계 안에 그리고 배경 불투명도는 본문과 테두리에 전파하지 않는다.
     * @param surface 그리기 도구
     * @param background 배경색과 이미지, 맞춤 설정
     * @param width 배경 너비
     * @param height 배경 높이
     * @param radius 모서리 반지름
     * @throws IOException 지원하지 않는 이미지인 경우
     */
    private static void drawBackground(Graphics2D surface, Map<?, ?> background, float width, float height, float radius)
            throws IOException {
        if (background.isEmpty()) {
            return;
        }
        float opacity = number(background, "opacity", 1);
        if (opacity == 0) {
            return;
        }
        // 색과 이미지를 따로 반투명하게 만들면 겹친 부분만 더 진해진다.
        boolean blend = opacity < 1 && background.containsKey("color") && background.containsKey("image");
        DocumentDecoration layer = blend ? new DocumentDecoration(0, 0, width, height) : null;
        Graphics2D graphics = blend ? layer.graphics() : (Graphics2D) surface.create();
        try {
            Shape shape = new RoundRectangle2D.Float(0, 0, width, height, 2 * radius, 2 * radius);
            if (!blend) {
                graphics.setComposite(AlphaComposite.SrcOver.derive(opacity));
            }
            if (background.get("color") instanceof String color && !"transparent".equalsIgnoreCase(color)) {
                graphics.setColor(Color.decode(color));
                graphics.fill(shape);
            }
            if (background.get("image") instanceof String data && !data.isBlank()) {
                BufferedImage image = readImage(data);
                float sx = width / image.getWidth();
                float sy = height / image.getHeight();
                if (!"STRETCH".equals(background.get("fit"))) {
                    sx = "CONTAIN".equals(background.get("fit")) ? Math.min(sx, sy) : Math.max(sx, sy);
                    sy = sx;
                }
                graphics.clip(shape);
                graphics.translate((width - image.getWidth() * sx) / 2, (height - image.getHeight() * sy) / 2);
                graphics.scale(sx, sy);
                graphics.drawImage(image, 0, 0, null);
            }
        } finally {
            graphics.dispose();
        }
        if (blend) {
            Graphics2D composite = (Graphics2D) surface.create();
            try {
                composite.setComposite(AlphaComposite.SrcOver.derive(opacity));
                composite.drawImage(layer.getImage(), AffineTransform.getScaleInstance(1d / SCALE, 1d / SCALE), null);
            } finally {
                composite.dispose();
            }
        }
    }

    /**
     * 내장 PNG와 JPEG만 읽고 전체 픽셀을 할당하기 전에 크기를 확인한다.
     * @param data Base64 데이터 URL
     * @return 디코딩한 원본
     * @throws IOException 이미지 형식, 해상도 또는 인코딩이 잘못된 경우
     */
    private static BufferedImage readImage(String data) throws IOException {
        byte[] bytes = GridPageDesign.readImageBytes(data);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        if (image == null) {
            throw new IOException("Invalid background image");
        }
        return image;
    }

    /**
     * 블록 바깥쪽에만 그림자를 표시한다. 흐림 반경에 따라 여러 겹의 윤곽을 누적한다.
     * @param surface 그리기 도구
     * @param shadow 색상, 불투명도, 거리와 흐림 설정
     * @param width 블록 너비
     * @param height 블록 높이
     * @param radius 모서리 반지름
     */
    private static void drawShadow(Graphics2D surface, Map<?, ?> shadow, float width, float height, float radius) {
        if (shadow.isEmpty() || "transparent".equals(shadow.get("color"))) {
            return;
        }
        float x = number(shadow, "x", 0) * POINTS_PER_MILLIMETER;
        float y = number(shadow, "y", 0) * POINTS_PER_MILLIMETER;
        float blur = number(shadow, "blur", 0) * POINTS_PER_MILLIMETER;
        Color color = Color.decode(shadow.get("color") instanceof String value ? value : "#000000");
        float opacity = number(shadow, "opacity", 0.2f);
        Area inside = new Area(new RoundRectangle2D.Float(0, 0, width, height, 2 * radius, 2 * radius));
        int steps = blur > 0 ? 16 : 1;
        float alpha = 1 - (float) Math.pow(1 - opacity, 1f / steps);
        surface.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), Math.round(255 * alpha)));
        for (int layer = 0; layer < steps; layer++) {
            float spread = blur * (1 - (2f * layer + 1) / steps);
            float corner = Math.max(0, 2 * (radius + spread));
            Area outline = new Area(new RoundRectangle2D.Float(x - spread, y - spread,
                    width + 2 * spread, height + 2 * spread, corner, corner));
            outline.subtract(inside);
            surface.fill(outline);
        }
    }

    /**
     * 한 방향의 테두리와 양 모서리의 절반을 그린다.
     * @param surface 그리기 도구
     * @param border 선 색과 선 종류, 두께
     * @param width 블록 너비
     * @param height 블록 높이
     * @param radius 모서리 반지름
     * @param side 위쪽부터 시계 방향의 면 번호
     */
    private static void drawBorder(Graphics2D surface, Map<?, ?> border, float width, float height,
                                   float radius, int side) {
        Graphics2D graphics = (Graphics2D) surface.create();
        try {
            float[] xs = {0, width, width, 0};
            float[] ys = {0, 0, height, height};
            Path2D.Float region = new Path2D.Float();
            region.moveTo(xs[side], ys[side]);
            region.lineTo(xs[(side + 1) % 4], ys[(side + 1) % 4]);
            region.lineTo(width / 2, height / 2);
            region.closePath();
            graphics.clip(region);
            float thickness = number(border, "width", 0);
            String type = border.get("style") instanceof String value ? value : "SOLID";
            graphics.setColor(Color.decode(border.get("color") instanceof String color ? color : "#000000"));
            float[] dash = switch (type) {
                case "DOTTED" -> new float[]{thickness, thickness};
                case "DASHED" -> new float[]{4 * thickness, 2 * thickness};
                default -> null;
            };
            float stroke = "DOUBLE".equals(type) ? thickness / 3 : thickness;
            graphics.setStroke(new BasicStroke(stroke, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10, dash, 0));
            for (int line = 0; line < ("DOUBLE".equals(type) ? 2 : 1); line++) {
                float inset = (0.5f + 2 * line) * stroke;
                float arc = 2 * Math.max(0, radius - inset);
                graphics.draw(new RoundRectangle2D.Float(inset, inset, width - 2 * inset, height - 2 * inset, arc, arc));
            }
        } finally {
            graphics.dispose();
        }
    }
}
