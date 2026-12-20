package com.moon.catchup.service.guid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.Random;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import com.moon.catchup.common.http.ApiException;
import com.moon.catchup.domain.guid.PortfolioReferenceEntity;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;

/** 업로드 검증과 전송 예산을 실제 파일 바이트로 확인한다. */
public class PortfolioReferenceImagesTest {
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
        PortfolioReferenceEntity reference = PortfolioReferenceImages.prepare(1, "사진.PNG", original);
        String data = reference.getAnalysisImages()[0];
        assertThat(Base64.getDecoder().decode(data.substring(data.indexOf(',') + 1)).length)
                .isLessThanOrEqualTo(150 * 1024);
        original[0] = 0;
        assertThat(reference.getOriginal()).containsExactly(output.toByteArray());
    }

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
        assertThatThrownBy(() -> PortfolioReferenceImages.prepare(1, "huge.png", png))
                .isInstanceOfSatisfying(ApiException.class, failure ->
                        assertThat(failure.getFieldErrors().get("file")).contains("4천만"));
        assertThatThrownBy(() -> PortfolioReferenceImages.prepare(1, "../photo.png", png))
                .isInstanceOf(ApiException.class);
    }

    @Test
    public void rejectsEncryptedPdfEvenWhenItOpensWithoutAPassword() throws IOException {
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            document.protect(new StandardProtectionPolicy("owner", "", new AccessPermission()));
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            assertThatThrownBy(() -> PortfolioReferenceImages.prepare(1, "locked.pdf", output.toByteArray()))
                    .isInstanceOf(ApiException.class);
        }
    }
}
