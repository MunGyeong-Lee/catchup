package com.moon.catchup.service.export;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.export.DocumentExportInputVo.ImageVo;
import com.moon.catchup.domain.template.BlockPhotoVo;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 사진의 원본 보존과 출력 PNG의 실제 픽셀 위치를 검사한다. */
public class BlockPhotoRendererTest {
    @Test
    public void keepsGuideOriginalAndPrefersUploadedReplacement() throws IOException {
        byte[] original = image(4, 2);
        String src = "data:image/png;base64," + Base64.getEncoder().encodeToString(image(2, 4));
        BufferedImage guide = render(Map.of(), original);
        BufferedImage replacement = render(Map.of("src", src), original);
        assertThat(guide.getRGB(10, 50)).isEqualTo(Color.RED.getRGB());
        assertThat(guide.getRGB(50, 10)).isZero();
        assertThat(replacement.getRGB(10, 50)).isZero();
        assertThat(replacement.getRGB(35, 10)).isEqualTo(Color.RED.getRGB());
        assertThat(original).containsExactly(image(4, 2));
        assertThat(BlockPhotoRenderer.render(Map.of("removed", true), original, "", 10, 10, null, 1)).isNull();
        assertThat(BlockPhotoRenderer.render(Map.of(), null, "", 10, 10, null, 1)).isNull();
    }

    @Test
    public void cropsAndRotatesBeforeFlippingTheDisplayedAxes() throws IOException {
        byte[] original = image(4, 2);
        BufferedImage crop = render(Map.of("fit", "COVER", "offsetX", -0.5), original);
        assertThat(crop.getRGB(40, 50)).isEqualTo(Color.BLUE.getRGB());
        BufferedImage turn = render(Map.of("rotation", 90, "alignment", 2), original);
        assertThat(turn.getRGB(20, 10)).isZero();
        assertThat(turn.getRGB(75, 10)).isEqualTo(Color.RED.getRGB());
        BufferedImage flip = render(Map.of("rotation", 90, "flipY", true, "fit", "STRETCH"), original);
        assertThat(flip.getRGB(10, 10)).isEqualTo(Color.BLUE.getRGB());
        BufferedImage mirror = render(Map.of("zoom", 2, "flipX", true), original);
        assertThat(mirror.getRGB(10, 10)).isEqualTo(Color.BLUE.getRGB());
    }

    @Test
    public void masksOutsideCornersAndKeepsAlphaInTheCenter() throws IOException {
        byte[] original = image(4, 2);
        BufferedImage circle = render(Map.of("fit", "COVER", "circle", true, "opacity", 0.5), original);
        assertThat(circle.getRGB(45, 45) >>> 24).isEqualTo(128);
        assertThat(circle.getRGB(3, 3)).isZero();
        BufferedImage rounded = render(Map.of("radius", 50), original);
        assertThat(rounded.getRGB(1, 26)).isZero();
        assertThat(rounded.getRGB(1, 50)).isEqualTo(Color.RED.getRGB());
    }

    @Test
    public void honorsCameraOrientationBeforeManualEdits() throws IOException {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(image(80, 40)));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(source, "jpeg", output);
        byte[] jpeg = output.toByteArray();
        output.reset();
        output.write(jpeg, 0, 2);
        output.write(HexFormat.of().parseHex("ffe1002245786966000049492a0008000000010012010300010000000600000000000000"));
        output.write(jpeg, 2, jpeg.length - 2);
        byte[] photo = output.toByteArray();
        BufferedImage portrait = render(Map.of(), photo);
        assertThat(portrait.getRGB(10, 50)).isZero();
        assertThat(new Color(portrait.getRGB(50, 10)).getRed()).isGreaterThan(240);
        BufferedImage landscape = render(Map.of("rotation", 270), photo);
        assertThat(landscape.getRGB(50, 10)).isZero();
        assertThat(new Color(landscape.getRGB(10, 50)).getRed()).isGreaterThan(240);
    }

    @Test
    public void rejectsInvalidTransformsAndRemoteUrls() {
        for (Map<?, ?> invalid : List.of(Map.of("rotation", 45), Map.of("zoom", 6), Map.of("alignment", 0.1),
                Map.of("flipX", "true"), Map.of("fit", "fit"), Map.of("radius", 51), Map.of("offsetX", Double.NaN),
                Map.of("opacity", 1.5), Map.of("removed", true, "src", "invalid"), Map.of("filter", "url()"))) {
            assertThatThrownBy(() -> BlockPhotoVo.from(invalid)).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> BlockPhotoRenderer.render(Map.of("src", "https://example.org/1.png"),
                null, "", 10, 10, null, 1)).isInstanceOf(ApiException.class);
    }

    /**
     * 왼쪽은 빨강, 오른쪽은 파랑인 원본 PNG를 만든다.
     * @param width 너비
     * @param height 높이
     * @return 이미지 파일 바이트
     * @throws IOException PNG 작성에 실패한 경우
     */
    private static byte[] image(int width, int height) throws IOException {
        BufferedImage source = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                source.setRGB(x, y, x < width / 2 ? Color.RED.getRGB() : Color.BLUE.getRGB());
            }
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(source, "png", output);
        return output.toByteArray();
    }

    /**
     * 한 변이 100픽셀인 정사각형으로 출력한다.
     * @param photo 편집 설정
     * @param original 원본 이미지
     * @return 직접 판독한 출력 이미지
     * @throws IOException PNG 판독에 실패한 경우
     */
    private static BufferedImage render(Map<?, ?> photo, byte[] original) throws IOException {
        ImageVo result = BlockPhotoRenderer.render(photo, original, "대체 설명", 25.4 / 3, 25.4 / 3, null, 3);
        assertThat(result.getBlockId()).isEqualTo(3);
        assertThat(result.getAlt()).isEqualTo("대체 설명");
        assertThat(result.getWidth()).isEqualTo(100);
        return ImageIO.read(new ByteArrayInputStream(result.getBytes()));
    }
}
