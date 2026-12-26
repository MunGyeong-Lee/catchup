package com.moon.catchup.service.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.common.http.ErrorCode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

/** 업로드 검증과 전송 예산을 실제 파일 바이트로 확인한다. */
public class SourceReferenceImagesTest {
    /** 고잡음 PNG를 변환해도 입력 바이트를 보존하고 JPEG 한 장을 150KiB 이하로 제한한다. */
    @Test
    public void keepsNoisyOriginalAndCapsAnalysisBytes() throws IOException {
        BufferedImage image = new BufferedImage(768, 768, BufferedImage.TYPE_INT_RGB);
        int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        Random random = new Random(168);
        for (int index = 0; index < pixels.length; index++) {
            pixels[index] = random.nextInt();
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        byte[] original = output.toByteArray();
        List<String> imageList = SourceReferenceImages.convert("image/png", original);
        assertThat(imageList).hasSize(1);
        String data = imageList.getFirst();
        assertThat(data).startsWith("data:image/jpeg;base64,");
        assertThat(Base64.getDecoder().decode(data.substring(data.indexOf(',') + 1)).length)
                .isLessThanOrEqualTo(150 * 1024);
        assertThat(original).isEqualTo(output.toByteArray());
    }

    /** 첨부 이름의 경로를 제거하고 픽셀을 읽기 전에 4천만 화소 초과를 거절한다. */
    @Test
    public void rejectsOversizedDimensionsBeforeDecoding() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", output);
        byte[] png = output.toByteArray();
        ByteBuffer header = ByteBuffer.wrap(png);
        header.putInt(16, 10000);
        header.putInt(20, 4001);
        CRC32 crc = new CRC32();
        crc.update(png, 12, 17);
        header.putInt(29, (int) crc.getValue());
        assertThatThrownBy(() -> SourceReferenceImages.convert("image/png", png))
                .isInstanceOfSatisfying(ApiException.class, failure ->
                        assertThat(failure.getFieldErrors().get("file")).contains("4천만"));
        MockMultipartFile upload = new MockMultipartFile("file", "../photo.png", "image/png", output.toByteArray());
        SourceAttachmentValidator.File checked = new SourceAttachmentValidator().validate(List.of(upload)).getFirst();
        assertThat(checked.getName()).isEqualTo("photo.png");
    }

    /** 열기 암호가 비어 있어도 암호화된 PDF는 분석하지 않는다. */
    @Test
    public void rejectsEncryptedPdfEvenWhenItOpensWithoutAPassword() throws IOException {
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            document.protect(new StandardProtectionPolicy("owner", "", new AccessPermission()));
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            assertThatThrownBy(() -> SourceReferenceImages.convert("application/pdf", output.toByteArray()))
                    .isInstanceOfSatisfying(ApiException.class, failure -> {
                        assertThat(failure.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                        assertThat(failure.getFieldErrors().get("file")).contains("암호화");
                    });
        }
    }
}
